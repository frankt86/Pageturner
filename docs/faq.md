# FAQ

### Where do I download Pageturner?

Download [pageturner.apk](https://frankt86.github.io/Pageturner/pageturner.apk) on your phone, or get it from the
[GitHub Releases page](https://github.com/frankt86/Pageturner/releases/latest). [Install](install.md) gives the steps,
and tells you how to get updates with Obtainium.

### Can I keep Voice and the test app next to Pageturner?

Yes. The stable app (`io.github.frankt86.pageturner`), the test app and Voice are three different apps. Each one keeps
its own library, settings and places in your books.

### Does Pageturner support Android Auto?

Yes. Android Auto shows only apps from a trusted source. Pageturner comes from GitHub, so follow
[the steps of Google to allow unknown sources](https://developer.android.com/training/cars/testing#unknown-sources) in
Android Auto.

Android Auto shows your audiobooks and your ebooks. Pageturner reads the ebooks aloud, see
[Reading aloud](ebooks.md#reading-aloud).

### Why doesn't Pageturner play my audio format?

Pageturner plays the media formats that Android supports. See the
[list of supported formats](https://developer.android.com/media/media3/exoplayer/supported-formats). If a supported
file doesn't show up, the file is probably damaged, or your Android version can't play it.

Audiobooks from stores that lock them to their own app with DRM, like Audible, can't play in Pageturner. Books without
DRM work.

### Which ebook formats can Pageturner open?

EPUB, PDF and Kindle books (MOBI, AZW3, AZW and PRC) without DRM. See [Ebooks and the Reader](ebooks.md).

### Why isn't feature xyz in the app?

A feature comes in when it makes listening or reading better for many people. Each one must be kept working for years,
and each setting makes the app a bit harder to use. For what the reader can't do, see
[Ebooks and the Reader](ebooks.md#not-yet).

If you miss something, [open an issue](https://github.com/frankt86/Pageturner/issues/new) and describe what you want to
do.

### Which Android version do I need?

Pageturner runs on Android 9 or newer.

### Why does playback stop when the screen is off?

Some phone makers stop apps in the background to save battery, even while they play audio or read a book aloud.
Android's battery optimization is only one of these limits.

1. Turn off battery optimization for Pageturner. In Android's settings, open Pageturner under Apps and set its battery
   use to "Unrestricted".
2. Look for the settings of your phone maker. On Honor and Huawei, open App launch and set Pageturner to "Manage
   manually". Then turn on "Run in background".

[Don't kill my app!](https://dontkillmyapp.com) has the steps for each phone maker.

### How do I resume playback after the sleep timer stops?

Before the sleep timer ends, the sound fades out for a few seconds. Then Pageturner pauses playback. To keep listening,
you have two options:

- **Shake to keep listening**: shake your device while the sound fades out, or within 30 seconds of the pause. The sleep
  timer starts again.
- **Press play**: press play within 30 seconds of the pause, in the app, in the notification or on your headphones.
  The sleep timer starts again. If you press play later, Pageturner plays on without a sleep timer.

!!! warning

    On some devices (for example the Samsung S20 FE), shake to keep listening doesn't always work.

### How do I continue a book on another device?

Pageturner keeps your place, your bookmarks, the titles, authors, series and parts you gave your
books, and the books you hid from your library in a hidden `.voice` folder. For ebooks it also keeps your highlights,
your notes and the audiobook you paired with them. Each folder you added has one. Sync these folders between your devices with a tool of your own, like [Syncthing](https://syncthing.net). When you
open Pageturner on the other device, it continues where you stopped. When an open ebook moves to your place from another
device, tap **Undo** in the message to go back.

Each device keeps its own playback speed for each audiobook, and its own speed for reading aloud.

- Add the same folder on every device, in the same way. For example, add it as "Every folder is a book" on both. Where
  the folder is on each device is not important.
- The folder must be on the device. Folders from cloud apps like Google Drive don't sync.
- The files of a book must be the same on every device, with the same names.
- Books you added as a single file don't sync. Add the folder they are in.
- Your sync tool must copy hidden folders.
- A book that plays, or that Pageturner reads aloud, stays where it is.
- Covers you picked don't sync.
- Books from Komga can also keep your place in sync with Komga, see
  [Ebook catalogs](opds.md#syncing-your-progress-with-komga).

Do you share a folder with your family, and want to keep your places, names, hidden books and bookmarks apart? Then let
your sync tool ignore `.voice`. In Syncthing, add `.voice` to the ignore patterns of the folder.

### What does the Android backup keep?

If the Google backup of your phone is on, it keeps your places, bookmarks, highlights, shelves, settings and the covers
you picked. It leaves out files that can be large, as Android skips the backup of an app over 25 MB:

- Your audiobooks and ebooks. After a restore, add your folders again. Free ebooks download again on their own.
- Books converted from Kindle, and covers read from your books. Pageturner makes them again.
- Fonts you added. Add them again.

A move from phone to phone with a cable or Wi-Fi takes these files along on Android 12 or newer.

### Where do I report a bug?

[Open an issue](https://github.com/frankt86/Pageturner/issues/new) on GitHub.
