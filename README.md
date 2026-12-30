# Haus Media

Stream your own movies, shows, music and audiobooks from Ubuntu to Android phones and Android TV. One server keeps a shared playback history, so you can pause on one device and resume on another. The same APK runs on both devices and includes LibVLC. No separate VLC installation is needed.

**Version 0.4** · Android 8+ · Go 1.22+ · Trusted home networks

[Quick start](#quick-start) · [Android setup](#android-setup) · [Ubuntu deployment](#ubuntu-deployment) · [Development](#development) · [Troubleshooting](#troubleshooting)

## Quick start

Start from the repository root with Go installed. On Ubuntu, replace `/srv/media` with a readable media directory or a mounted network share. Use `hostname -I` to find the server's LAN address. Replace the example address below with yours.

```sh
go version
go test ./server
mkdir -p dist
go build -o dist/haus ./server
install -d -m 700 "$HOME/.local/share/haus-media"
./dist/haus -listen 192.168.1.20:8098 \
  -state "$HOME/.local/share/haus-media/progress.json" /srv/media
```

Wait for the initial scan. The terminal prints a file count and a **12-character pairing key**. Leave the process running while connecting the apps. Press Ctrl+C to stop it before deploying the service.

**Network privacy** — HTTP carries the pairing key in the URL and streams media in clear text. Anyone with the key and network access can read the library and update progress. Limit TCP 8098 to your trusted LAN, avoid port forwarding, and redact URLs and startup output from shared logs. The default `-listen :8098` binds all interfaces. Use `127.0.0.1:8098` for tests confined to one machine.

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

The server scans recursively at startup and every two minutes. It skips hidden entries and symbolic links inside the tree. Each supported file appears as a separate title. Search uses filenames and folders. Moving or renaming a file changes its bookmark ID. The server leaves media files untouched.

## Android setup

| Requirement | Version or setting |
| --- | --- |
| Device | Android 8.0 or later, API 26+ |
| Java | JDK 17 recommended. Set `JAVA_HOME` to the JDK directory |
| Build tools | Gradle 8.13, Android SDK Platform 37, Build Tools 35.0.0 |
| SDK location | Set `ANDROID_HOME` or configure the SDK in Android Studio |
| First build | Access to Google Maven, Maven Central and the Gradle Plugin Portal |

Open `android/` in Android Studio or install Gradle 8.13 and run the following from the repository root. This repository does not include a Gradle wrapper.

```sh
gradle -p android assembleDebug
adb devices -l
adb -s DEVICE_SERIAL install -r android/build/outputs/apk/debug/HausMedia-debug.apk
```

Replace `DEVICE_SERIAL` with the authorized device ID. Repeat for the TV. ADB comes with Android SDK Platform Tools. You can also transfer and open the APK manually. Disable debugging when finished.

On Windows, the PowerShell helpers build, verify, copy the APK to `dist/Haus.apk`, install it and open the app. The installer expects the default user SDK location.

```powershell
./build.ps1
./deploy/install-android.ps1 -Device 'DEVICE_SERIAL'
```

Fresh builds use Android's debug signing key. To update a previous Haus test installation signed with the custom key, restore `.build/debug.jks` and its matching password in `.build/debug-password.local` before building. Keep both private and backed up. Use a separate release key for distribution.

### Pair and test resume

1. Connect the phone and TV to the server's LAN. Enter the same address, such as `192.168.1.20:8098`, and pairing key on both.
2. Start a seekable MP4 on the phone, play for about 30 seconds, then pause.
3. On the TV, select **Refresh → Recent**. Open the same title and check the position.
4. Skip forward 30 seconds, rewind 10 seconds and pause. Close the old phone player and reopen the title to check the reverse handoff.

**Recent** shows unfinished titles with saved progress. The player checks the latest bookmark before opening a title. It saves every five seconds during playback and on pause, seek or active exit. Completion clears the position. A stale player cannot overwrite a newer bookmark. Reopen the title after a conflict.

### Google Cast

Tap the upper-right Cast icon on the phone and select a receiver on the same Wi-Fi. Choose a title or switch during playback. To return, tap the icon and choose **Play on this phone**. The phone relays the stream through LibVLC. Keep the app in the foreground. Back or leaving the app stops playback. Receiver support varies by format.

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

The unit suppresses standard output to keep the pairing key out of the journal. Read the key privately from `~/.local/share/haus-media/progress.json.key`. To start at boot and stay running after logout, enable user lingering with `loginctl enable-linger "$USER"` if appropriate. This may require administrator approval.

### Updates and backups

Stop the service with `systemctl --user stop haus-media`. Back up `progress.json` and `progress.json.key` privately, replace only the executable, then run `systemctl --user start haus-media`. Progress is created after the first successful save. Use the same state path and media mounts across restarts. To revoke a key, stop the service, move the key file aside, restart and reconnect each device.

## Development

| Path | Purpose |
| --- | --- |
| `server/main.go` | Scanner, HTTP streaming with byte ranges and versioned bookmarks |
| `server/main_test.go` | File discovery, authorization, seeking, restart and handoff tests |
| `android/src/main/java/haus/media/` | Library UI, player controls and Cast discovery |
| `android/src/main/res/` | Launcher artwork and Material icon vectors |
| `deploy/` | Example service and Android installation helper |

Run `go test -count=1 ./server` and `go vet ./server` before committing server changes. For Android changes, build the APK and repeat the phone-to-TV test above. Check touch targets, remote focus, the search field and Cast discovery.

The server uses only the Go standard library. All routes start with `/{key}/`. Treat full request URLs as secrets.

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
| Cannot connect | Confirm the LAN IP, port, current key, firewall and client isolation settings |
| Missing titles | Check mounts and read permissions, wait for a scan and select Refresh. An unsuccessful rescan leaves the previous catalog in place |
| No resume entry | Use a seekable file with a known duration. Check the state directory is writable |
| Playback fails | Try H.264/AAC in MP4 or an MP3. Device capabilities vary and the server does no transcoding |
| No Cast receivers | Check multicast and Wi-Fi isolation. Keep the phone on the receiver's network |
| APK update fails | Compare signing keys and confirm the installed version is no newer than the build |

## Third-party software

The app embeds LibVLC 3.7.8 and uses Google Material Design Icons. See the [bundled notices and licenses](android/src/main/assets/licenses/).
