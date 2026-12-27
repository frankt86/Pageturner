# Playback and sync

Check the [accepted limits](accepted-limits.md) when a finding looks like a playback or sync bug.

The listener opens book B while book A plays. The widget offers A and the headset controls A.
If the listener pauses A before opening B, the widget can offer B while the headset still controls A.

| Question | Where to look |
| --- | --- |
| Which book does the screen show? | The navigation destination names the book. |
| Which book does Voice offer to resume? | [`CurrentBookStore`](https://github.com/frankt86/Pageturner/blob/main/core/data/api/src/main/kotlin/voice/core/data/store/CurrentBookStore.kt) keeps the selection on this device. |
| Which book does the headset control? | [`ActivePlayback`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/session/ActivePlayback.kt) exposes the player that the service owns. |
| Where does playback resume after a restart? | [`BookRepositoryImpl`](https://github.com/frankt86/Pageturner/blob/main/core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt) reads the last saved position. |
| Which positions does sync compare? | Folder sync compares the saved positions from each device. |

## Commands

Pass the book ID and the action to [`PlayerController`](https://github.com/frankt86/Pageturner/blob/main/core/playback/api/src/main/kotlin/voice/core/playback/PlayerController.kt).
Let playback handle the switch.

- Opening an active book can select it when the player has no request to play. This requires no connection.
- Play, settings and jumps from bookmarks or history name their target.
  Voice checks the book and any target file before switching. A switch pauses the previous book.
- The shortcut and ordinary widget controls require the same selection after a wait.
  A widget that names a book can switch to it.
- Pause, timer volume and resume after a shake act on the loaded book.
- Removal and moves change the selection only if it still points to that book.
  After a scan, folder sync can fill an empty selection with the last book the listener played.

`CurrentBookStore` checks availability whenever it selects a new book.
It checks any required selection and playback conditions in the same write.
A headset can select the loaded book again only while that book stays active.

### How commands reach the player

[`PlayerControllerImpl`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/PlayerControllerImpl.kt)
and the [widget](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/receiver/WidgetButtonReceiver.kt)
share a short [MediaController connection](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/MediaControllerConnection.kt).
The connection starts the service if necessary. Voice then calls the attached player directly on Main.
Voice releases the connection five seconds after the last command. Playback continues.
Commands that only need the loaded player can use it without connecting.

[`PlaybackOrder`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/PlaybackOrder.kt)
orders commands and writes by book. The app owns the writes across service restarts.
The player can still have a scheduled rewind or wait for the latest book before restarting playback.
Replacing the playlist cancels both, even for the same book.

| When this happens | What happens to earlier work |
| --- | --- |
| Jump to a bookmark or skip | Cancel a pending automatic rewind. Count each skip. |
| Mark a book | Cancel pending position commands from the app and widget for that book. Discard old readings only after a successful save. |
| Change speed or gain | Keep a pending position import. |
| Switch books | Cancel pending commands for other books that need a connection. A command for the selection cannot switch back. |

Commands that need a connection run in order for the same book.
Check the selection, service and target again after waiting. A lost connection can require another tap.

Headsets, cars and notifications send standard commands through the media session.
Offer Next and Previous only when Media3 allows seeking in the current file.
Ignore earlier presses. Keep both commands available in the first and last chapters when seeking works.
[`LibrarySessionCallback`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/session/LibrarySessionCallback.kt)
handles requests for books, chapter marks, search results and resumption.
[`VoicePlayer`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt)
resolves the external source when the command arrives. The app and widget supply their source directly.
Pass the source to history and statistics together. A second command can change the latest history entry.

### Loads and jumps

Voice starts loading all stores in parallel at startup. Play can start before the intervals load.
A skip reads the interval when the command arrives. A first read can block until the setting loads.
If the read fails, Voice uses the default and retries on the next access.
After a successful read, commands use the value in memory. Each successful save updates it immediately.
A skip cannot move the player after a later bookmark jump.

Wait for any active import, register the load and wait for earlier writes to this book.
Save the default speed if necessary. Read the active book again and build the playlist once with its settings.
Use [`PlaybackFacts`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/PlaybackFacts.kt)
to decide whether the player needs preparation. App and widget skips can wait for the command to become available.

Voice stores a book ID, a file ID (`ChapterId`) and milliseconds in that file.
[`PlaybackItems`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/session/PlaybackItems.kt)
and [`ChapterMarkPlayer`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/player/ChapterMarkPlayer.kt)
translate between file positions and chapter marks in Media3.
A car can request a mark by file and mark index. If the mark disappeared, Voice uses the saved position.

| Command | Result |
| --- | --- |
| Skip or jump within a book | Keep playing or stay paused. Count no extra Play. |
| Next or Previous on a headset or in a car | Skip by the configured time. Forward stops at the next chapter. Back can cross chapters. |
| Next in the app on the last chapter | Move to the end and stop. |
| Jump after an error, at the end or into another book | Clear any old request to play. Stay paused. |
| Change settings on the loaded book | Apply the settings without loading the book again. |
| Play after an error | Retry at the live position if the item still matches. |
| Play after the book ends | [Check the latest playlist](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/LoadForCommand.kt). Restart a finished book even if its length changed. Continue from the old end if the scan appended files. |
| Pause during a call | Stay paused when audio focus returns. |

### Book status and position

[`ReadingProgress`](https://github.com/frankt86/Pageturner/blob/main/core/data/api/src/main/kotlin/voice/core/data/ReadingProgress.kt) has three states.
Only `InProgress` carries a listening position. `NotStarted` resolves to the beginning and `Finished` to the end.
Room keeps its existing file and offset columns. For a finished book, it writes the last file and a zero offset.
Use `Book.currentChapter` and `Book.positionInChapter` to read the position with the latest durations.
Play sets the status to current. Pause keeps it. A rewind to zero keeps the book current.
The player reports completion at the end of the last file. Pausing in the last seconds keeps the book current.

The library passes the book ID and category to `markBook`.
Read the active record under the repository lock. Use the live position during playback.

| Category | Position after a manual change | Next Play |
| --- | --- | --- |
| `NOT_STARTED` | Start of the first file | Start at zero. |
| `CURRENT` | Keep a current position. Start at zero after a finish or reset. | Resume there. |
| `FINISHED` | Discard the position and show the end. | Start at zero. |

Before finishing a series, Voice warns how many current books will lose their positions.
A jump to a bookmark or chapter makes the book current at the chosen position.
The [upgrade to version 74](https://github.com/frankt86/Pageturner/blob/main/core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration73.kt)
keeps existing categories and the exact positions of current books. It applies the old five-second rule once.
If file lengths are missing, a started book stays current.

A mark updates the playback timestamp and uses the local default speed if necessary.
It waits for earlier writes and takes priority over pending Play and seek commands from the app and widget.
Voice can ignore another such command until the mark finishes. Settings and other books can proceed.

A failed save leaves the player, history and queued readings intact. After success, discard readings from the old position.
If the player still holds the marked book, pause and reload at the saved position. Only a reset can record a jump.
Marks keep the selection and start no service. Marking another book leaves playback alone.

An ebook read aloud follows the same rules. `EbookPlayback.pauseForMark` stops the voice before the mark is saved,
so it can't write its own place over it. A finished ebook starts over on the next Play.

## Reading and saving progress

[`LivePlayback`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/LivePlayback.kt)
reads Media3 on Main. A snapshot or subscription never opens a connection.
Use [`Book.overlay`](https://github.com/frankt86/Pageturner/blob/main/core/playback/api/src/main/kotlin/voice/core/playback/LivePlaybackState.kt)
for the live position and speed only when the book matches and the file still exists.
Otherwise use the saved book. Observers can stay active across service restarts.

| [Signal](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/LivePlaybackStateSnapshot.kt) | Use |
| --- | --- |
| `wantsPlayback` | Protect the position during buffering or a call. Exclude an idle, failed or ended player. |
| `isPlaying` | Count listening time and refresh a visible position every 250 ms. |
| `showsPauseButton` | Keep Pause available during interruptions such as TalkBack speech. |

[`PositionUpdater`](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt)
takes a reading on playback changes, jumps and every 30 seconds during playback.
It queues the write before the callback returns.
Speed, gain and silence settings use the same queue. Change only the relevant fields on the latest record.

When the service stops, it detaches the player, queues a final reading and stops measuring time.
It releases the player without waiting for storage. A new service waits for pending writes before loading the book.
If Android ends the process first, Voice can lose the last command or the time since the last save.

## Progress from another device

Folder sync submits proposals through [`RemoteProgress`](https://github.com/frankt86/Pageturner/blob/main/core/playback/api/src/main/kotlin/voice/core/playback/RemoteProgress.kt).
Include the original book, the proposed reading progress and its timestamp. Resolve a finish against the local files.
Folder sync converts a file number.

1. [Check](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/RemoteProgressRules.kt) the files, original position, status and timestamp.
   A load, playback request, pending local seek or position write can block the import.
   A seek to the same position counts. A setting alone does not block the import.
2. For a [loaded book](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/LoadedBookProgress.kt),
   check the player and target on Main. The last chapter mark can end one millisecond before the file ends.
   For [unloaded books](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/RemoteProgressImpl.kt),
   group writes by folder. Start no service and record no jump.
3. Check each proposal again under the repository lock. Save before moving the player.
   Cancellation before the final check stops a loaded import. After that check, finish the save and check playback again.
4. Seek only if the same player still waits at the original position and the playlist allows the jump.
   Record one `OtherDevice` seek when the player reaches the target.
   If a local command intervenes, preserve the local position even if that requires another write.

For example, A pauses at 0:00. A tablet proposes 1:20. The listener skips forward 20 seconds during the save.
The skip starts at the visible 0:00. Voice saves 0:20 and adds no jump to 1:20.
If the listener starts B instead, A can keep the import without moving B.

`RemoteProgress.apply` returns the set of book IDs that sync can confirm.
Voice includes a book if it saved the proposal or the position and status already matched.
A matching proposal causes no write, seek or history entry.
Voice excludes missing books, proposals that fail a check and writes that fail.
A failed batch does not affect a separate save for the loaded book.
A later local command can still change a saved position.

## Folder sync

[`FolderSync`](https://github.com/frankt86/Pageturner/blob/main/core/foldersync/src/main/kotlin/voice/core/foldersync/FolderSync.kt)
matches copies by ordered file names and sizes. Each device writes its own `.voice/sync-<device>.json`.
Skip folders without write access. Keep entries for missing books, including books on a disconnected SD card.
Compare positions within 1.5 seconds only for current books in the same file. Write the end for older readers.
Older devices ignore the status field. For older files, infer the category from the position with the previous rules.
Read back saved changes before exporting so a rejected import cannot appear as a local edit.

[`SyncedBooks`](https://github.com/frankt86/Pageturner/blob/main/core/foldersync/src/main/kotlin/voice/core/foldersync/SyncedBooks.kt)
compares timestamps separately for position, title, author, series, part, visibility and each bookmark.
Device clocks can disagree. A local title edit during sync still permits a new author.
Export custom values and explicit resets. Omit names that come from the files. Covers stay local.
Match bookmarks by ID across copies. A newer edit can undo a deletion.
Check the original bookmark before replacing or deleting it. Keep bookmarks that moved to other files.

Speed stays local to each book and device. Ignore speeds in older files and write zero for older readers.
A speed change alone preserves the sync file and playback timestamp.
Voice treats 1× without a playback timestamp as unset. The first folder import then uses the last local speed.

## History, statistics and the timer

History keeps the source, original position and any target. Undo uses the original position.
Offer Undo for chapter changes, bookmark jumps and seeks across files.
A seek within one file needs a change of at least 30 seconds. Skip buttons never offer Undo.
Voice keeps 250 recent events per book plus legacy timer bookmarks. History stays local.

[`ListeningTime`](https://github.com/frankt86/Pageturner/blob/main/core/playback/api/src/main/kotlin/voice/core/playback/ListeningTime.kt)
uses a monotonic clock while Media3 plays. Buffering, interruptions and seeks add no listening time.
Ten minutes at 2× count as ten minutes of listening and twenty minutes of audio.
The [sleep timer](https://github.com/frankt86/Pageturner/blob/main/core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/SleepTimerImpl.kt)
counts only listening time for a fixed duration. The chapter timer follows the chapter boundary.

| Resume the same book after a six-minute pause | Result |
| --- | --- |
| [Local statistics](https://github.com/frankt86/Pageturner/blob/main/core/playback/impl/src/main/kotlin/voice/core/playback/stats/ListeningSessionRecorder.kt) | Start a second session. Pauses of up to five minutes keep the first session open. |
| [History](https://github.com/frankt86/Pageturner/blob/main/features/bookmark/src/main/kotlin/voice/features/bookmark/history/HistoryTimeline.kt) | Show one card. A pause of 30 minutes starts a new card. |

## File changes

Use [`FileChangePlayback`](https://github.com/frankt86/Pageturner/blob/main/core/playback/api/src/main/kotlin/voice/core/playback/FileChangePlayback.kt)
when files move or change. Discover files outside the lock. Defer changes during playback, loads or pending seeks.
Retry after pause. Save the paused position before replacing files. A failed save keeps the old playlist.
After success, discard old readings, clear stale undo targets and reload or unload the affected player.
Apply headset commands accepted during the save to the replacement in order.
Each accepted skip keeps its interval. A later jump or playlist change cancels pending skips.

- The [scanner](https://github.com/frankt86/Pageturner/blob/main/core/scanner/src/main/kotlin/voice/core/scanner/ProgressCarryOver.kt)
  matches documents or ordered file names and sizes. Only one copy can claim a file.
  On a split, bookmarks and history follow their files. Sessions and counts follow the last playback position.
  A merge keeps the newest matching position. Custom metadata follows the same book.
  Appending files reopens a finished book at the start of the first new file.
  A duration change alone keeps the book finished.
- The [ebook scanner](https://github.com/frankt86/Pageturner/blob/main/core/scanner/src/main/kotlin/voice/core/scanner/EbookScanner.kt)
  matches documents or a file name and size too. The place, marks, edits and reading time follow the file.
  A book that is read aloud moves with a later scan. A pair with an audiobook follows the audiobook.
- [Audio series](https://github.com/frankt86/Pageturner/blob/main/core/freebooks/src/main/kotlin/voice/core/freebooks/AudioSeriesRefresh.kt)
  match moved episodes by GUID and retain downloads. Appending episodes can extend the playlist during playback.
  New episodes reopen a finished series at the first new episode.
  If the current episode disappears without a download, start the next episode.
  If none follows, use the end of the last remaining episode.

[`ScannedBookRepoImpl`](https://github.com/frankt86/Pageturner/blob/main/core/data/impl/src/main/kotlin/voice/core/data/repo/ScannedBookRepoImpl.kt)
and [`FileChangeRepoImpl`](https://github.com/frankt86/Pageturner/blob/main/core/data/impl/src/main/kotlin/voice/core/data/repo/FileChangeRepoImpl.kt)
check the original files and commit related changes together in Room. Publish cached values after the commit.
The selection follows separately in DataStore. If the process stops between writes, the next scan checks the selection.
It restores a unique match by file fingerprints and addition time or clears the stale selection.

## Tests

Run `./gradlew :core:playback:impl:testDebugUnitTest` for commands, live progress and Media3.
Run `./gradlew voiceUnitTest` for all sources, storage and screens.
Use `VoicePlayerFixture` to delay saves or replace a service in the `VoicePlayer*Test` classes.
Use `MediaScannerTest` to check repeated scans.
