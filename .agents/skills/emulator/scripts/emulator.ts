#!/usr/bin/env node
import { spawn } from "node:child_process";
import { randomUUID } from "node:crypto";
import { existsSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { Exit, fail, main, repoRoot, run, type RunOptions, shellQuote, sleep, which } from "../../../../scripts/lib/cli.ts";

const BASELINE = "voice";
const DEVICE = "Pixel 9";
const API_LEVEL = "36";
// format: simlock's longest lease. `start` again renews it.
const TTL = "4h";
export const PACKAGE = "de.ph1b.audiobook";
export const ACTIVITY = `${PACKAGE}/voice.app.MainActivity`;
const DESTINATION_PREFIX = "voice.navigation.Destination.";
const INSTALL_HINT = "Install it with: npm install -g simlock agent-device";

interface Lease {
  id: string;
  serial: string;
}

function requireTools() {
  for (const tool of ["simlock", "agent-device"]) {
    if (!which(tool)) {
      fail(`${tool} is missing. ${INSTALL_HINT}`);
    }
  }
}

class SimlockError extends Exit {
  readonly code: string;
  readonly detail: string;

  constructor(code: string, message: string) {
    super(`simlock failed: ${code}: ${message}`);
    this.code = code;
    this.detail = `${code}: ${message}`;
  }
}

function simlock(...args: string[]): string {
  const result = run("simlock", args);
  if (result.status !== 0) {
    // format: Every failure writes one JSON line on stderr.
    for (const line of result.stderr.trim().split("\n").reverse()) {
      try {
        const error = JSON.parse(line).error;
        if (error) {
          throw new SimlockError(error.code ?? "UNKNOWN", error.message ?? "");
        }
      } catch (error) {
        if (error instanceof SimlockError) {
          throw error;
        }
      }
    }
    throw new SimlockError("UNKNOWN", result.stderr.trim() || `simlock ${args.join(" ")} failed`);
  }
  return result.stdout;
}

function simlockJson(...args: string[]) {
  return JSON.parse(simlock(...args, "--json"));
}

function adbServerPort(): string {
  try {
    return String(JSON.parse(simlock("config", "get", "drivers.android.adbServerPort")));
  } catch {
    return "5038";
  }
}

function ownLease(): Lease | undefined {
  const id = process.env.VOICE_EMULATOR_LEASE_ID;
  if (!id) {
    return;
  }
  const principal = simlockJson("whoami").principal;
  const leases: { id: string; ownerId: string; deviceId: string }[] = simlockJson("status").leases;
  const lease = leases.find((entry) => entry.id === id && entry.ownerId === principal);
  if (!lease) {
    return;
  }
  // platform: status leaves out the serials, list has them
  const devices: { id: string; address: string }[] = JSON.parse(simlock("list"));
  const serial = devices.find((device) => device.id === lease.deviceId)?.address;
  if (!serial || serial !== process.env.ANDROID_SERIAL) {
    fail("The emulator does not match the lease. Use the complete export line from start.");
  }
  return { id, serial };
}

function sessionName(lease: Lease): string {
  // guard: One agent-device session per lease, so a later lease on the same serial starts clean.
  return `voice-${lease.id.replace(/^lse_/, "").slice(0, 8)}`;
}

function deviceEnv(lease: Lease): Record<string, string> {
  return {
    ANDROID_SERIAL: lease.serial,
    VOICE_EMULATOR_LEASE_ID: lease.id,
    ANDROID_ADB_SERVER_PORT: adbServerPort(),
    AGENT_DEVICE_ANDROID_DEVICE_ALLOWLIST: lease.serial,
    AGENT_DEVICE_SESSION: sessionName(lease),
    AGENT_DEVICE_SCREENSHOT_SCALE: "0.5",
  };
}

function leaseFromGrant(grant: { lease: { id: string }; device: { address: string } }): Lease {
  return { id: grant.lease.id, serial: grant.device.address };
}

function leaseArgs(ttl: string): string[] {
  return ["lease", "--platform", "android", "--device", DEVICE, "--os", API_LEVEL, "--detach", "--ttl", ttl, "--agent-id", randomUUID()];
}

function leaseDevice(): Lease {
  const args = [...leaseArgs(TTL), "--baseline", BASELINE];
  return leaseFromGrant(JSON.parse(simlock(...args)));
}

export function serial(): string {
  const value = process.env.ANDROID_SERIAL;
  if (!value) {
    fail("Run the export line that emulator.ts start printed first. It sets ANDROID_SERIAL and simlock's adb port.");
  }
  return value;
}

export function adb(args: string[], options: RunOptions = {}) {
  return run("adb", ["-s", serial(), ...args], { check: true, ...options });
}

export function agent(args: string[], options: RunOptions = {}) {
  return run("agent-device", args, { check: true, ...options });
}

function label(text: string): string {
  return `label="${text}"`;
}

function wait(text: string, timeout = 30) {
  if (agent(["wait", label(text), String(timeout * 1000)], { check: false }).status !== 0) {
    fail(`"${text}" didn't show up. Look with agent-device screenshot.`);
  }
}

function tap(text: string) {
  wait(text);
  console.log(`tap ${text}`);
  agent(["press", label(text), "--settle"]);
}

function setUpLibrary() {
  for (const text of ["Let's go", "Next", "Choose a folder", "testfiles"]) {
    tap(text);
  }
  // The folders above testfiles have an Audiobooks folder as well.
  wait("SingleAudiobook");
  tap("Audiobooks");
  wait("Dream in a Boat");
  for (const text of ["Use this folder", "Allow", "Add 6 books", "Start listening", "Dream in a Boat", "Play"]) {
    tap(text);
  }
  sleep(2000);
  tap("Pause");
  agent(["back", "--system", "--settle"]);
}

function installLibrary(root: string) {
  // platform: Right after boot, the shared storage refuses new files for a while.
  const deadline = Date.now() + 60_000;
  while (adb(["shell", "touch /sdcard/.voice-probe && rm /sdcard/.voice-probe"], { check: false }).status !== 0) {
    if (Date.now() > deadline) {
      fail("The emulator's shared storage didn't become writable.");
    }
    sleep(1000);
  }
  adb(["push", join(root, "build", "testfiles"), "/sdcard/testfiles"]);
  adb(["install", "-r", join(root, "app/build/outputs/apk/free/debug/app-free-debug.apk")]);
}

function leaseInBackground() {
  const lease = spawn("simlock", leaseArgs("1h"));
  let stdout = "";
  let stderr = "";
  lease.stdout.on("data", (data) => (stdout += data));
  lease.stderr.on("data", (data) => (stderr += data));
  const result = new Promise<{ status: number | null; stdout: string; stderr: string }>((resolve) =>
    lease.on("close", (status) => resolve({ status, stdout, stderr })),
  );
  return { result, kill: () => lease.kill() };
}

async function prepare() {
  const root = repoRoot();
  if (ownLease()) {
    fail("You hold an emulator. prepare needs a lease of its own: run emulator.ts stop first.");
  }
  console.log("Leasing a plain emulator and building the app and test library meanwhile");
  const leasing = leaseInBackground();
  const build: [string, string[]][] = [
    [process.execPath, ["scripts/populate_test_files.ts", "--skip-adb"]],
    [join(root, "gradlew"), [":app:assembleFreeDebug", "-q"]],
  ];
  for (const [command, args] of build) {
    const result = run(command, args, { cwd: root });
    if (result.status !== 0) {
      leasing.kill();
      fail(`${result.stdout}${result.stderr}\n${shellQuote([command, ...args])} failed.`);
    }
  }
  const { status, stdout, stderr } = await leasing.result;
  if (status !== 0) {
    fail(`simlock couldn't lease an emulator: ${stderr.trim() ? stderr.trim().split("\n").at(-1) : "no output"}`);
  }
  const lease = leaseFromGrant(JSON.parse(stdout));
  Object.assign(process.env, deviceEnv(lease));
  process.env.AGENT_DEVICE_SESSION = `voice-prepare-${sessionName(lease).replace(/^voice-/, "")}`;
  let saved = false;
  const release = () => {
    try {
      simlock("release", lease.id);
    } catch {}
  };
  const interrupted = () => {
    release();
    process.exit(130);
  };
  process.once("SIGINT", interrupted);
  try {
    installLibrary(root);
    agent(["open", PACKAGE, "--platform", "android"]);
    setUpLibrary();
    agent(["close"]);
    let commit = run("git", ["log", "-1", "--format=%h %s"], { cwd: root }).stdout.trim();
    if (run("git", ["status", "--porcelain"], { cwd: root }).stdout.trim()) {
      commit += " with local changes";
    }
    console.log(simlock("baseline", "save", BASELINE, "--lease", lease.id, "--note", `app from ${commit}`.slice(0, 200)).trim());
    saved = true;
  } catch (error) {
    if (error instanceof SimlockError && error.code === "FORBIDDEN") {
      fail("Saving a baseline needs simlock's admin role. Ask the user to run emulator.ts prepare.");
    }
    throw error;
  } finally {
    process.off("SIGINT", interrupted);
    if (!saved) {
      agent(["close"], { check: false });
      release();
    }
  }
}

function printEnv(lease: Lease) {
  const exports = Object.entries(deviceEnv(lease))
    .map(([key, value]) => `${key}=${value}`)
    .join(" ");
  console.log(`export ${exports}`);
}

async function start() {
  requireTools();
  let lease = ownLease();
  if (lease) {
    simlock("lease", "renew", lease.id, "--ttl", TTL);
    console.log(`Reusing your emulator, renewed for ${TTL}.`);
    printEnv(lease);
    return;
  }
  try {
    lease = leaseDevice();
  } catch (error) {
    if (!(error instanceof SimlockError)) {
      throw error;
    }
    if (!["UNKNOWN_BASELINE", "BASELINE_STALE"].includes(error.code)) {
      fail(`simlock couldn't lease an emulator: ${error.detail}`);
    }
    console.log(`The ${BASELINE} baseline is missing or stale, preparing it first. That takes about 3 minutes.`);
    await prepare();
    lease = leaseDevice();
  }
  try {
    Object.assign(process.env, deviceEnv(lease));
    agent(["open", PACKAGE, "--platform", "android"]);
  } catch (error) {
    simlock("release", lease.id);
    throw error;
  }
  printEnv(lease);
}

function stop() {
  const lease = ownLease();
  if (!lease) {
    console.log("No active lease for this export. Use the export line from start.");
    return;
  }
  Object.assign(process.env, deviceEnv(lease));
  agent(["close"], { check: false });
  simlock("release", lease.id);
  console.log(`Released ${lease.serial}.`);
}

function destinationJson(entry: string) {
  const destination = entry.startsWith("{") ? JSON.parse(entry) : { type: entry };
  if (!destination.type.includes(".")) {
    destination.type = DESTINATION_PREFIX + destination.type;
  }
  return destination;
}

export function open(destinations: string[]) {
  const backStack = JSON.stringify(destinations.map(destinationJson));
  adb(["logcat", "-b", "crash", "-c"]);
  adb(["shell", shellQuote(["am", "start", "-W", "-S", "-n", ACTIVITY, "--es", "debugBackStack", backStack])]);
  sleep(1000);
  const crash = adb(["logcat", "-b", "crash", "-d"]).stdout;
  if (crash.trim()) {
    const reason = crash.split("\n").find((line) => line.includes("Exception") && !line.includes("FATAL")) ?? crash;
    fail(`The app crashed on start: ${reason.split("AndroidRuntime: ").slice(1).join("AndroidRuntime: ") || reason}`);
  }
  console.log(`Opened ${backStack}`);
}

function books(all: boolean) {
  const directory = mkdtempSync(join(tmpdir(), "voice-books-"));
  let rows: { id: string; name: string; author: string | null; isActive: number }[];
  try {
    for (const suffix of ["", "-wal", "-shm"]) {
      const name = `autoBookDB${suffix}`;
      const result = adb(["exec-out", "run-as", PACKAGE, "cat", `databases/${name}`], { check: false });
      if (result.status === 0 && result.bytes.length > 0) {
        writeFileSync(join(directory, name), result.bytes);
      }
    }
    const path = join(directory, "autoBookDB");
    if (!existsSync(path)) {
      fail("No database yet. Is the debug app installed and was it started once?");
    }
    const database = new DatabaseSync(path);
    const columns = database.prepare("PRAGMA table_info(content2)").all().map((column) => column.name);
    // compat: databases from before the listener's name was stored apart have no customName
    const name = columns.includes("customName") ? "coalesce(customName, name)" : "name";
    rows = database.prepare(`SELECT id, ${name} AS name, author, isActive FROM content2 ORDER BY lastPlayedAt DESC`).all() as typeof rows;
    database.close();
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
  for (const row of rows) {
    if (row.isActive || all) {
      console.log(`${row.name} | ${row.author || "-"} | ${row.id}`);
    }
  }
}

if (import.meta.main) {
  await main("Leases every agent its own emulator from simlock, a copy of the voice baseline with the app and a real test library.", {
      start: { help: "lease or reuse your emulator and print the export line for it", run: start },
      stop: { help: "give your emulator back", run: stop },
      prepare: {
        help: `(re)build the ${BASELINE} baseline from your worktree's app`,
        run: () => {
          requireTools();
          return prepare();
        },
      },
      open: {
        help: "restart the debug app on a back stack: open BookOverview Settings",
        usage: `<destination>...\n\nDestination names, or JSON for one with arguments: '{"type":"Playback","bookId":"…"}'`,
        positionals: [1, Infinity],
        run: ({ positionals }) => open(positionals),
      },
      books: {
        help: "list the library with book ids, last played first",
        usage: "[--all]\n\n--all  also books whose files are gone",
        options: { all: { type: "boolean" } },
        run: ({ values }) => books(values.all === true),
      },
  });
}
