# Haus Media

Stream your own movies, shows, music and audiobooks from Ubuntu to Android phones, Android TV and web browsers. One server keeps a shared playback history, so you can pause on one device and resume on another. The same APK runs on phones and TVs and includes LibVLC. No separate VLC installation is needed.

**Android 1.1.0 · Server 1.1.1** · Android 8+ · Go 1.26+ · Trusted home networks

[Quick start](#quick-start) · [Android setup](#android-setup) · [Ubuntu deployment](#ubuntu-deployment) · [Development](#development) · [Troubleshooting](#troubleshooting)

## Quick start

For Ubuntu x86-64 and ARM64, follow the [download and installation guide](https://keiferstone.github.io/Haus-Media/) or get the [latest server release](https://github.com/keiferstone/Haus-Media/releases/latest).

To build from source, start from the repository root with Go installed. On Ubuntu, replace `/srv/media` with a readable media directory or a mounted network share. Use `hostname -I` to find the server's LAN address. Replace the example address below with yours.

```sh
go version
go test ./server
mkdir -p dist
go build -o dist/haus ./server
install -d -m 700 "$HOME/.local/share/haus-media"
./dist/haus -listen 192.168.1.20:8098 \
  -state "$HOME/.local/share/haus-media/progress.json" /srv/media
```

### Set up the dashboard

1. Wait for the scan and open the server's LAN IP and port in a browser on the same trusted network, for example `http://192.168.1.20:8098`. For multiple servers, use their individual addresses.
2. **Set the administrator password immediately.** The first browser on the local subnet to finish setup controls this server. Use a unique password of at least 12 characters. Restrict access to trusted devices during setup. Administrator sessions last up to 30 days and end on sign-out or restart.
3. Open Haus Media on a phone or Android TV and choose the discovered server. In the dashboard, match the device name and address to the request, then select **Approve**. The app opens automatically. Pending requests expire after five minutes. Device names are self-reported.

**Approve device** is the default. The dashboard lists approved devices and their last recorded activity. **Revoke** blocks subsequent requests. A stream already in progress may finish. Forgetting the server on a device clears local access only.

**Allow all LAN devices** lets anyone on the directly connected private network browse and stream files, update shared progress and change metadata settings. The dashboard still requires an administrator password. Guest sessions expire after 24 hours of inactivity or a server restart. Guests can reconnect while **Allow all LAN devices** is enabled. Selecting **Require approval** immediately blocks new guest requests and preserves explicit approvals.

Use HTTP only on trusted networks. Passwords, device credentials and media travel unencrypted. Restrict TCP 8098 to the home network and never forward it publicly. Keep request URLs private. The app discovers servers with mDNS over UDP 5353. Allow multicast between your phone, TV and server. Use a DHCP reservation to keep the address stable. Press Ctrl+C before installing the user service.

### Play in a browser

On the same home network, choose **Library** from the top navigation, or bookmark `http://<server-ip>:8098/library/`. The server includes the web client. No separate installation or administrator sign-in is needed to watch.

1. Name the browser and select **Connect to library**.
2. Under **Approve device**, have the administrator check the name and address and approve the **Web ·** request. With **Allow all LAN devices**, the browser connects immediately.
3. Search or filter the library and select a title. **Continue watching** shows unfinished titles. Playback progress is shared with Android and Android TV.

The browser plays original files directly, without transcoding. Codec support varies by browser. For unsupported files, try the Android app with LibVLC.

The browser stores its device credential in an HTTP-only cookie for up to one year. **Forget this browser** clears local access. To withdraw an approval, use **Revoke** in the dashboard. Guest limits still apply.

### Organize the library

For a single media root, first-level folders become category filters. Files at the root use its directory name.

```text
/srv/media/
  Movies/Film.mp4
  Shows/Series/Season 01/S01E01.mkv
  Specials/Performance.mp4
  Documentaries/Feature.mp4
  Music/Artist/Album/01 Track.flac
  Audiobooks/Author/Book/01 Chapter.m4b
```

For separate drives or a share containing private folders, list only the directories you want to publish. Each named root becomes a category. Put all flags before the paths.

```sh
./dist/haus -listen 192.168.1.20:8098 \
  -state "$HOME/.local/share/haus-media/progress.json" \
  "/mnt/video/TV Shows" /mnt/video/Movies /mnt/audio/Music
```

The server scans recursively at startup and every two minutes. It skips hidden entries and symbolic links inside the tree. Each supported file appears as a separate title. Search includes filenames, folders, titles, artists, albums, genres and years. Moving or renaming a file changes its bookmark ID. The server leaves media files untouched.

The browser, Android and Android TV show each directory category as a filter alongside **All** and **Continue watching**. With one media root, create a top-level directory such as `Family` or `Concerts` and put media inside it. With multiple roots, each configured root supplies a filter. Filters appear after scanning and refreshing the library. Each filter includes all media types in that directory and its subdirectories. Shows with available series metadata open into seasons; music with artist and album metadata opens into albums. Titles without enough metadata remain individually accessible. Search returns individual titles, and Continue watching stays ordered by recent activity. Android downloads retain their available grouping metadata for offline browsing.

## Android setup

Choose **Explore sample library** on the welcome screen to browse six bundled silent videos without a server. Sample progress stays on this device. Choose **Exit sample** to find your server.

The Play package is `com.keiferstone.hausmedia`. Local debug builds append `.debug`. Both install separately from the original `haus.media` package. Authorize each installation separately to use shared server history. See [Google Play release instructions](play/README.md) for signing, store assets and review steps.

| Requirement | Version or setting |
| --- | --- |
| Device | Android 8.0 or later, API 26+ |
| Android client | Kotlin 2.2.21 and Jetpack Compose. Gradle resolves the compiler and dependencies |
| Java toolchain | JDK 17 recommended. Set `JAVA_HOME` to the JDK directory |
| Build tools | Gradle 9.6.0 (wrapper), AGP 9.4.1, Android SDK Platform 37.0, Build Tools 36.0.0 |
| SDK location | Set `ANDROID_HOME` or configure the SDK in Android Studio |
| First build | Access to Gradle distributions, Google Maven, Maven Central and the Gradle Plugin Portal |

Open `android/` in Android Studio, select the Gradle wrapper and a Gradle JDK of 17 or newer, then sync the `:app` module. Plugin and library versions live in `android/gradle/libs.versions.toml`. From the repository root, use the commands below. In PowerShell use `.\android\gradlew.bat` in place of `./android/gradlew`.

```sh
./android/gradlew -p android assembleDebug
adb devices -l
adb -s DEVICE_SERIAL install -r android/app/build/outputs/apk/debug/app-debug.apk
```

Replace `DEVICE_SERIAL` with the authorized device ID. Repeat for the TV. ADB comes with Android SDK Platform Tools. You can also transfer and open the APK manually. Disable debugging when finished.

On Windows, the PowerShell helpers build, verify, copy the APK to `dist/Haus.apk`, install it and open the app. The installer expects the default user SDK location.

```powershell
./build.ps1
./deploy/install-android.ps1 -Device 'DEVICE_SERIAL'
```

Fresh builds use Android's debug signing key. To reuse the custom debug key, restore `.build/debug.jks` and its matching password in `.build/debug-password.local` before building. Keep both private and backed up. Use a separate release key for distribution.

### Android build size

Release builds use R8 to optimize and obfuscate code and remove unused code and resources. To decode crash reports, use `android/app/build/outputs/mapping/release/mapping.txt` from the matching build. The Android App Bundle also includes this mapping. Keep the LibVLC JNI rules in `android/app/proguard-rules.pro` when updating the player. Debug builds skip shrinking and obfuscation. The universal debug APK contains native libraries for all supported CPU architectures. Google Play delivers the matching native libraries from the release bundle. Sample media stays available offline.

### Android client and tests

The phone and TV share the same activity, navigation graph, Kotlin view model and library client. Compose Material 3 provides touch controls. TV Material uses D-pad focus, larger screen margins and a separate theme with the same palette. The only embedded Android View is LibVLC’s video surface. Playback progress writes and title reads share an ordered coroutine dispatcher.

Playback resumes by default. Long-press a title (or hold the TV remote's select button) to open its options and choose **Start from beginning**. The player also has a **Title options** menu.

Choose **Download** in a title’s options for offline playback. Downloads run in the background over Wi-Fi or mobile data and can resume after a restart. Interrupted transfers resume when the server provides an `ETag`. Otherwise they start over.

The **Downloaded** filter and offline fallback show only downloads for the current server connection. Playback progress syncs when that library refreshes. If both the device and the server changed the position, the app asks which to keep.

Forgetting a server cancels unfinished downloads. Finished files stay playable from **Downloaded media** on the welcome screen. Reconnecting creates a new connection, even at the same IP address. Downloads from forgotten connections and files saved without a server identifier stay local. Download those titles again in the new connection to sync progress with it.

Run the unit tests, build both debug APKs and check the release locally.

```sh
./android/gradlew -p android testDebugUnitTest assembleDebug assembleDebugAndroidTest bundleRelease lintRelease
```

Use a disposable emulator with a clean debug app for the Compose tests. They use sample bookmarks and exercise the Cast picker. Replace DEVICE_SERIAL with that emulator’s serial. Use a landscape display at least 460 dp wide for the TV focus check.

```sh
adb -s DEVICE_SERIAL install -r android/app/build/outputs/apk/debug/app-debug.apk
adb -s DEVICE_SERIAL install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s DEVICE_SERIAL shell am instrument -w com.keiferstone.hausmedia.debug.test/androidx.test.runner.AndroidJUnitRunner
```

### Connect and test resume

1. Choose the same server on both devices and approve each in the dashboard.
2. Start a seekable MP4 on the phone, play for about 30 seconds, then pause.
3. On the TV, select **Refresh → Recent**. Open the same title and check the position.
4. Skip forward 30 seconds, rewind 10 seconds and pause. Close the old phone player and reopen the title to check the reverse handoff.

**Recent** shows unfinished titles with saved progress. The player checks the latest bookmark before opening a title. It saves every five seconds during playback and on pause, seek or active exit. Completion clears the position. A stale player cannot overwrite a newer bookmark. Reopen the title after a conflict.

### Google Cast

Tap the upper-right Cast icon on the phone and select a receiver on the same Wi-Fi. Choose a title or switch during playback. To return, tap the icon and choose **Play on this phone**. The phone relays the stream through LibVLC. During casting you can switch apps or lock the phone. A foreground service provides media controls. Keep the phone on Wi-Fi. Back, removing the task or force-stopping the app ends the relay. Local playback still stops when you leave the app. Receiver support varies by format.

## Metadata and thumbnails

Install FFmpeg on Ubuntu before the first scan. This includes FFprobe. Both commands must be on the service's PATH.

```sh
sudo apt-get install --no-install-recommends ffmpeg
ffmpeg -version
ffprobe -version
```

Go to **Settings → Library metadata** on either device. Settings affect every connected client. The server processes files in the background and caches results beside the state file in `progress.json.metadata/`. On mobile, pull down from the top of the results grid to refresh. On TV, select **Refresh**. The first pass can take several minutes or longer on a large collection. Playback and existing bookmarks remain available.

The server builds the library from local files only. Filenames supply fallback titles. No external API key or metadata service is needed.

- **Read embedded tags and NFO files** gives each field in a matching NFO priority over shared folder metadata, then embedded tags from FFprobe. Filename and folder suggestions fill gaps, with the original filename as the final title fallback.
- **Use local and embedded artwork** looks for images beside the media, including `Film.jpg`, `Film-poster.jpg`, `poster.jpg`, `cover.png` and `folder.jpg`, then checks for embedded covers.
- **Generate video thumbnails** uses FFmpeg when a video lacks artwork. Unplayed videos use the frame at 1:00, or the beginning for shorter clips. Once you play a video, its thumbnail follows the last saved playback position. Finishing a video clears the resume point but keeps the last nonzero position for the preview. If that frame is unavailable, the server shows the default thumbnail. Local covers take priority.

Choose **Save** to apply changes. Use **Refresh metadata and artwork** after installing FFmpeg. This rebuilds the server cache without changing media files or playback progress. Existing offline downloads can retain their saved metadata.

### Library Manager

Sign in to the server dashboard and choose **Library Manager** (`/metadata/`). Only dashboard administrators can use the manager, even when all LAN devices can browse the library.

1. Filter by issue or media type, or search for a title, artist or folder. The manager flags missing fields and artwork, conflicting tags and sidecars that need attention. For an existing NFO, it can suggest corrections when its values disagree with an unambiguous metadata source or filename/folder evidence. When a shared NFO or embedded tag confirms a field in a per-file NFO, Haus keeps that field out of bulk suggestions. Other conflicts remain visible for manual review. Suggestions are never applied without preview and confirmation. **Scan library** checks local files again without forcing a full FFmpeg rebuild.
2. Choose **Edit** to see where each field came from. Enter replacements or choose individual suggestions inferred from names such as `Atlas.2022.1080p.mp4`, `Ridge.S01E03.Summit.mkv` and `Music/June/Tracks/01 - Dawn.flac`.
3. Choose **Select all** to select every eligible file matching the current search and filters across all pages. Blocked files are excluded. You can deselect individual files on any page. Changing the search, filters or starting a scan clears the selection. Choose **Review selected** to preview the changes in pages of 25. One confirmation saves all proposed changes across those pages in batches. Keep the tab open until saving finishes. A multi-file export includes the full reviewed selection in one ZIP. Check the proposed changes and confidence labels before saving. Scanning and reviewing never write to your media folders.
4. Export a single NFO or a ZIP of numbered folders. Put each NFO next to its corresponding media file, then scan again. If direct saving is enabled, **Save** writes the reviewed files and updates the index. Each file has its own result, so a failed edit does not undo successful ones.

**Direct saves are off by default.** To enable them, turn on **Read embedded tags and NFO files**, give the service account write access to the desired directories and start Haus with `-write-nfo` before the media paths. For example, run `./haus -write-nfo /srv/media`. For the Ubuntu user service, add the flag before the first media path in `ExecStart`, then run `systemctl --user daemon-reload` and `systemctl --user restart haus-media`. Keep backups of existing NFO files. If the filesystem lacks hard-link support, use export to create new files.

Haus uses same-name XML sidecars such as `Atlas.nfo` for `Atlas.mp4`. Movies use `<movie>`, TV episodes use `<episodedetails>` and audio uses `<song>`. Other players may have limited support for per-track NFO files. Shared `movie.nfo`, `album.nfo` and `tvshow.nfo` files are read only. Within a library root, Haus also looks for `tvshow.nfo` above season or specials folders and `album.nfo` above numbered disc folders. It skips folders such as `Disc 1`, `Disk_02` and `CD3` when inferring artist and album. Track numbers such as `01/12` and `1` compare as equal.

Edits preserve unrelated XML and leave media files, embedded tags and bookmarks untouched. Haus blocks ambiguous targets, symlinks, malformed or unsupported sidecars and files larger than 1 MiB. Repeated or complex fields require manual editing. If files change after analysis, scan again and review the fresh values.

## Ubuntu deployment

Build on Ubuntu using the quick start or cross-compile on a development machine. These commands use a POSIX shell.

```sh
mkdir -p dist
GOOS=linux GOARCH=amd64 go build -o dist/haus-amd64 ./server
GOOS=linux GOARCH=arm64 go build -o dist/haus-arm64 ./server
```

Run `uname -m` on Ubuntu. Choose `haus-amd64` for x86_64 or `haus-arm64` for aarch64. Transfer the selected binary to Ubuntu as `dist/haus` alongside the `deploy/` directory. Use an unprivileged account with read access to the chosen media roots.

### Run as a user service

Stop the foreground instance. The following instructions are for a new installation. If a unit already exists, inspect it with `systemctl --user cat haus-media` before changing it.

```sh
install -d -m 700 "$HOME/.local/share/haus-media"
mkdir -p "$HOME/.config/systemd/user"
install -m 700 dist/haus "$HOME/.local/share/haus-media/haus"
install -m 600 deploy/haus-media.service.example "$HOME/.config/systemd/user/haus-media.service"
```

Edit `~/.config/systemd/user/haus-media.service`. Replace the example IP and media paths in `ExecStart`. Quote each path containing spaces. Reload systemd and start the service.

```sh
systemctl --user daemon-reload
systemctl --user enable --now haus-media
systemctl --user status haus-media
journalctl --user -u haus-media -n 30
```

Open the dashboard as described above. To start at boot and stay running after logout, enable user lingering with `loginctl enable-linger "$USER"` if appropriate. This may require administrator approval.

### Updates and backups

Maintainers can [verify and publish Ubuntu releases through GitHub Actions](play/README.md#release-the-ubuntu-server).

Stop the service with `systemctl --user stop haus-media`. Back up `progress.json`, its metadata directory and `progress.json.access.json` privately. Replace the binary and run `systemctl --user start haus-media`. Keep the state path and mounts unchanged.

**Server 1.1.0 to 1.1.1** keeps your approved devices, password and access mode. Keep the Android 1.1.0 apps. After restarting, reload the dashboard and sign in again.

**Upgrading from server 0.5.1 to 1.1.x** requires updating the server and all clients together. Existing shared credentials stop working. Create a dashboard password and approve each installation. Progress and local metadata remain in place. Older clients cannot connect. For a forgotten administrator password, stop the service, move the access file to a private backup location, restart on an isolated network and set up access again. This clears all device approvals.

## Development

The server remains one Go `main` package: keep `main.go` for startup, group implementation files by feature, and keep each embedded UI's assets together. Assemble library API routes in `server/routes.go`; keep access checks in the outer handler.

| Path | Purpose |
| --- | --- |
| `server/main.go`, `server/library.go` | Server startup, media discovery and catalog state |
| `server/playback.go`, `server/routes.go` | Bookmark persistence, streaming and library API routes |
| `server/access.go`, `server/dashboard.go`, `server/web.go`, `server/discovery.go` | LAN access, administrator dashboard, browser library and mDNS |
| `server/dashboard/`, `server/navigation/`, `server/manager/`, `server/web/` | Embedded UI assets, grouped by page or feature |
| `server/metadata.go`, `server/metadata_http.go`, `server/frames.go` | Metadata processing, settings routes, thumbnails and cache |
| `server/analysis.go`, `server/manager_review.go`, `server/manager_http.go`, `server/manager_page.go`, `server/nfo.go` | Library Manager analysis, HTTP actions, page and NFO editing |
| `server/manager_test.go`, `server/main_test.go`, `server/metadata_test.go` | File discovery, authorization, seeking, restart and handoff tests |
| `android/app/src/main/kotlin/haus/media/` | Shared data and playback, Compose screens, phone and TV themes, Cast service and discovery |
| `android/app/src/test/`, `android/app/src/androidTest/` | JVM tests and emulator UI tests |
| `android/app/src/main/res/` | Launcher artwork and Material icon vectors |
| `deploy/` | Example service and Android installation helper |

Run `go test -count=1 ./server` and `go vet ./server` before committing server changes. For Android changes, build the APK and repeat the phone-to-TV test above. Check touch targets, remote focus, the search field and Cast discovery.

The server advertises `_hausmedia._tcp.local.` using mDNS. Android posts a model name and a random per-installation credential to `/connect` and polls for approval. The routes below use `/device/{credential}/`. Treat complete URLs as secrets.

| Request | Result |
| --- | --- |
| `GET library` | Current catalog with bookmarks |
| `GET library/{id}` | One item and the latest saved position |
| `GET media/{id}` | Direct stream with HTTP range support |
| `PUT progress/{id}` | Send JSON with `Position` and `Duration` in milliseconds and the current `Version`. HTTP 409 means another client saved first |

Builds, signing files, local deployment notes, environment files and playback history stay outside Git. Review `git diff --cached` before committing. A custom `-state` path should live outside the checkout.

## Troubleshooting

| Symptom | Check |
| --- | --- |
| Server missing | Check UDP 5353 multicast, the server’s private IPv4 binding, Wi-Fi isolation and the server version. Use **Search again** after restoring multicast |
| Cannot connect | Confirm the LAN IP, port, device approval, firewall and client isolation settings |
| Missing titles | Check mounts and read permissions, wait for a scan and refresh the library. An unsuccessful rescan leaves the previous catalog in place |
| No resume entry | Use a seekable file with a known duration. Check the state directory is writable |
| Playback fails | Try H.264/AAC in MP4 or an MP3. Device capabilities vary and the server does no transcoding |
| No Cast receivers | Check multicast and Wi-Fi isolation. Keep the phone on the receiver's network |
| APK update fails | Compare signing keys and confirm the installed version is no newer than the build |

## Third-party software

The app embeds LibVLC 3.7.8 and uses Google Material Design Icons. See the [bundled notices and licenses](android/app/src/main/assets/licenses/).
