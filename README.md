# GydFile

An all-in-one Android file manager from GydLab: phone storage, SD cards, servers and clouds in one place,
with copies that are checked, an undo timeline, storage insights and a Download sorter.

The design and the full feature plan were agreed before this code was written.

## What works in this first phase

- **Browse:** phone storage, SD cards and USB drives, two folders side by side, sort, hidden files, new folder,
  rename, details with SHA-256.
- **Connections:** SMB (Windows shares and NAS), SFTP (password or key, the server's key is remembered),
  FTP and FTPS, WebDAV (Nextcloud, ownCloud, Synology), Google Drive with several Google accounts.
- **Copy and move between any two places**, in the background with a notification, pause, resume and stop.
  Each copy is read back and compared by checksum before a moved original is removed.
- **Recycle bin and undo:** deleting moves to a hidden bin in the same place for 30 days. Copies, moves,
  renames, deletes, new folders, archives and download sorting can be undone from Activity.
- **Insights:** storage map, biggest folders, large, old and junk files, app installers, empty folders,
  and a forecast of when the phone fills up.
- **Duplicates:** found by size, then a quick checksum, then a full checksum. The copy in its original folder
  is kept, not the one in WhatsApp, Telegram or Download.
- **Make room:** suggests what to move to a NAS, SD card or cloud with space, and what to delete.
- **Download sorter:** Download is split into Private, Work and Public. New downloads are asked about in a
  notification, and GydFile learns the answers (by the app that saved the file, its type and its name).
- **File icons:** an icon for about 125 file types, the software each file belongs to, and a No app flag
  when nothing on the phone opens it, with ways to deal with it.
- **Viewers:** photos and videos (swipe and zoom), audio, PDF, Word, Excel, CSV, PowerPoint text,
  text and code, and hex for anything else.
- **Zip manager:** look inside ZIP, 7z, RAR, TAR, GZ, BZ2 and XZ, extract all or some, passwords;
  make ZIP (with an AES-256 password) or TAR.GZ.

Next phases add the other clouds (OneDrive, Dropbox, Box, pCloud, MEGA, S3), the photo timeline across clouds
and Google accounts, Flows, the app data manager, the photo editor and the engineer pack.

## Install on a phone

GitHub builds the app on every change. The newest build of the main branch is at
`https://github.com/mdotkurmi/GydFile/releases/latest/download/GydFile.apk`, and a pull request's test build
is the **preview** pre-release on the Releases page. Open it on the phone, download `GydFile.apk` and open it.

## Google Drive set-up

Google only lets an app sign in to Drive after the app is registered:

1. In Google Cloud console, make a project and turn on the **Google Drive API**.
2. Set up the OAuth consent screen (external, testing) and add your Google accounts as test users.
3. Make an OAuth client of type **Android** with package `com.gydlab.gydfile` and the SHA-1 of the key the app
   is signed with.

Until then the other connections work, and Google Drive shows a message when you try to add it.

## Code

- `core/`: the file engine in plain Kotlin (locations, copy engine, journal, recycle bin, analyser, duplicate
  finder, space advisor, Download sorter, archives, Office reader), with tests: `gradle :core:test`.
- `app/`: the Android app in Kotlin and Jetpack Compose.
