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

## Added in phase 2

- **More clouds:** OneDrive, Dropbox, Box and pCloud (sign in on each cloud's own page, several accounts each),
  and S3 storage (Amazon S3, Cloudflare R2, Backblaze B2, Wasabi, MinIO).
- **Free space safely:** finds phone files that already have a copy in a cloud or server (checked by checksum
  where the place reports one) and moves the phone copies to the recycle bin.
- **Photos across places:** the Photos tab opens the photos kept in any connected cloud or server.
- **Google Photos:** pick photos in Google's own picker and copy them to another Google account or to any place.
  Google stopped letting apps read a whole library on 31 March 2025, so moving a whole library is explained
  through Google's partner sharing.
- **Similar photos:** bursts and near-copies, grouped by a picture fingerprint; the sharpest of each set is kept.
- **Flows:** rules that run about once an hour: copy, move or rename new files, keep a folder in sync one way,
  and delete the original some days after a checked copy. Wi-Fi only and charging only options.
- **Vault:** files encrypted with AES-256 (in 64 KB pieces, so cut or changed files are refused), with a key made
  from your PIN, kept in GydFile's private folder.
- **Apps:** space per app (after you allow usage access), apps not used for 90 days, save an app's installer
  (split apps as one .apks file), and Android's own clear-cache and uninstall pages.
- **Photo editor:** turn, mirror, crop, brightness, contrast and saturation, saved as a new photo; can leave out
  where the photo was taken.

## Added in phase 3

- **Engineer pack:** a PCB viewer for Gerber (RS-274X) and Excellon drill files, from a zip or a folder, with
  layer toggles, top and bottom views, board size and a drill table; a BOM view that groups parts and flags
  quantities that don't match the designators; colours for code (C, C++, Arduino, Kotlin, Java, Python,
  JavaScript, TypeScript, Go, Rust, shell, SQL, Verilog, VHDL, JSON, YAML, XML).
- **Share on Wi-Fi:** any browser on the same network opens a phone folder from a link or QR code (with a key in
  the link), and can add files if you allow it.
- **Phone as an FTP server:** for computers, TVs and file managers, with a generated password.
- **Share links:** a link (and QR code) to a cloud file. S3 links end after 1 hour, 1 day or 7 days; Dropbox and
  OneDrive end too where the plan allows; Google Drive links last until you stop sharing.
- **Server copy:** copies inside your own SSH server are done by the server, and its Tools page downloads a web
  address straight to the server or runs rclone copies between clouds set up there.
- **Root mode:** on a rooted phone, opens Android/data, Android/obb, /data/data and the whole phone.

## Added in phase 4

- **Duplicates across places:** the same file on the phone and in clouds or servers, or twice in one cloud,
  matched by checksum where the place gives one; you rank the places and the copy in the first is kept.
- **MEGA:** sign in with email and password; files are encrypted and decrypted on the phone the MEGA way.
  Two-step sign-in isn't supported yet.
- **Shizuku:** opens Android/data and Android/obb without root, through the Shizuku app.
- **Share links for Box and pCloud**, ending after a set time where the plan allows.
- **Sort screenshots and documents:** finds screenshots, camera photos of screens and pictures of documents
  in DCIM and Pictures, and moves the ones you tick into Pictures/Screenshots, Pictures/Photos of screens and
  Pictures/Documents (undo from Activity). Pictures are checked on the phone with Google ML Kit's image labels and
  text reader, which Google Play services downloads once; the pictures aren't uploaded.

## Added in phase 5

- **Picture previews**: photos and videos show a small preview in every file list instead of an icon.
- **Remembered lists**: the phone's file list, Insights, duplicates and cloud photo lists are kept between visits; only what changed since is read again (Android's media change counter).
- **Quiet background check**: every few hours, when the battery isn't low, GydFile scans storage, finds duplicates, fingerprints photos for "Similar photos" and sorts screenshots, on one low-priority thread with rests. Checksums and verdicts are remembered per file, so later runs only read new or changed files. It can be turned off at the bottom of Insights.
- **PDF editor** (Edit on any PDF): add text, place a drawn signature, white-out, highlight, fill forms (and lock the answers), turn, move and delete pages, add pages from another PDF, undo every step. Saved as a new copy.
- **Sign with a certificate**, the way Adobe Acrobat does (adbe.pkcs7.detached, with a visible stamp): bring in a .p12 / .pfx certificate or make your own. Your own certificate signs properly, but Adobe Reader shows "identity unknown" until the reader trusts its public part (Share public part). Certificates on a USB token can't be used from a phone.
- **Office editor** (Edit on .docx, .xlsx, .pptx): change the words in Word paragraphs (add and delete lines), Excel cells (formulas shown; a typed value replaces one), and PowerPoint text. Fonts, styles, tables and pictures stay as they are. New Word and Excel files from the Files menu.
- **Photo editor**: crop with set shapes (square, 4:5, 16:9 and more) and straighten; 13 sliders (exposure, brightness, contrast, highlights, shadows, saturation, vibrance, warmth, tint, fade, vignette, sharpen, grain); 15 filters with strength; one-tap auto fix; pen and marker; blur or pixelate to hide faces and number plates; text and stickers you can drag; subject cut-out on the phone (see-through PNG, white or colour background, blurred background, colour pop); borders and square framing; undo, redo and hold-to-compare; save size, JPEG/PNG/WebP and quality, with the location left out by default.

## Install on a phone

GitHub builds the app on every change. The newest build of the main branch is at
`https://github.com/mdotkurmi/GydFile/releases/latest/download/GydFile.apk`, and a pull request's test build
is the **preview-N** pre-release on the Releases page (N is the pull request's number). Open it on the phone, download `GydFile.apk` and open it.

## Google Drive set-up

Google only lets an app sign in to Drive after the app is registered:

1. In Google Cloud console, make a project and turn on the **Google Drive API**.
2. Set up the OAuth consent screen (external, testing) and add your Google accounts as test users.
3. Make an OAuth client of type **Android** with package `com.gydlab.gydfile` and the SHA-1 of the key the app
   is signed with.

Until then the other connections work, and Google Drive shows a message when you try to add it.

## Cloud sign-in set-up (OneDrive, Dropbox, Box, pCloud)

Each cloud only lets an app sign in once the app is registered on its developer site. Do it once per cloud:

| Cloud | Where | Notes |
|---|---|---|
| OneDrive | entra.microsoft.com, App registrations | Platform "Mobile and desktop applications", redirect `gydfile://oauth`, personal and work accounts. Copy the Application (client) ID. |
| Dropbox | dropbox.com/developers/apps | Scoped access, Full Dropbox, permissions files.content.read and write. Copy the App key. |
| Box | app.box.com/developers/console | Custom app, user authentication (OAuth 2.0). Copy the Client ID and secret. |
| pCloud | docs.pcloud.com, My applications | Copy the Client ID and secret. |

Add `gydfile://oauth` as the redirect address. If a cloud won't take that address, leave the redirect blank in
GydFile's set-up box: the cloud then shows a code that you paste back. The IDs can be typed in the app
(Clouds and servers, Set up) or stored as repository secrets `GYDFILE_ONEDRIVE_ID`, `GYDFILE_DROPBOX_KEY`,
`GYDFILE_BOX_ID`, `GYDFILE_BOX_SECRET`, `GYDFILE_PCLOUD_ID` and `GYDFILE_PCLOUD_SECRET`, so every build carries them.

Google Photos uses the same Google Cloud project as Drive: also turn on the **Google Photos Picker API** and the
**Photos Library API**.

## Code

- `core/`: the file engine in plain Kotlin (locations, copy engine, journal, recycle bin, analyser, duplicate
  finder, space advisor, Download sorter, archives, Office reader), with tests: `gradle :core:test`.
- `app/`: the Android app in Kotlin and Jetpack Compose.
