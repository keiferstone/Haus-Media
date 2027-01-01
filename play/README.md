# Haus Media for Google Play

Android 1.1.0 • com.keiferstone.hausmedia • Android 8+ • Target API 36 • Phone and Android TV

## Build and protect the signing key

Use PowerShell 7, JDK 17 or 20, Android SDK 37.0, Build Tools 36.0.0 and the included Gradle wrapper. Set JAVA_HOME and ANDROID_HOME. Run `./play/build-release.ps1 -Bundletool path/to/bundletool.jar` from the project root. The signed output is dist/HausMedia-release.aab. Set PLAY_VERSION_CODE to an unused, increasing version code for each new upload. The local Gradle default is for development.

The Windows helper uses the current user's protected ~/.haus-media-signing/upload.dpapi and upload.p12 (alias upload, same key and store password). Back up the keystore encrypted and save its password separately in a password manager. The DPAPI file alone cannot restore access on a different Windows profile. Never publish either file. For another build host supply HAUS_UPLOAD_STORE and HAUS_UPLOAD_PASSWORD from its secret manager to Gradle. Use Play App Signing with a Google-generated distribution key. Before testing Play installs remove only the upload-signed com.keiferstone.hausmedia test app if the signing keys differ. Original haus.media stays separate.

## Submission checklist

1. Verify the [support site](https://keiferstone.github.io/Haus-Media/) and [privacy policy](https://keiferstone.github.io/Haus-Media/privacy.html) in a signed-out browser. Enter these URLs, support email appsbykeif@gmail.com and copy from listing.txt. Keep the release packet private.
2. Create a free app, no ads or purchases. Select Video Players & Editors. Upload the signed bundle to internal testing. Add the phone and TV screenshots, 512 icon, 1024 × 500 feature graphic and 1280 × 720 TV banner. Opt in to Android TV. Check device coverage and the pre-launch report.
3. For app access explain that no account is needed. Select Explore sample library, search Amber Valley, select it, pause after ten seconds, return to Recent and reopen it. Exit sample returns to server discovery. The silent clips have local progress. For shared progress, metadata and Cast testing use the public setup guide with a user-controlled LAN server and compatible receiver. Provide a separate review setup if requested. Never supply a personal server credential.
4. Complete audience, content rating, privacy and Data safety forms against the shipped version. Review network address, device model, device credential, media requests and progress sent to the user's server, user-initiated casting, and optional server-side metadata requests with third parties. HTTP is supported so avoid a blanket encryption-in-transit claim. Review the user-directed transfer exceptions in [Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469). No Haus account, analytics SDK or advertising.
5. Declare mediaPlayback under [foreground services](https://support.google.com/googleplay/android-developer/answer/13392821). The user chooses a receiver and starts playback. The phone relays media while backgrounded. Stopping the service interrupts playback. Record a review video using a clean test device, a receiver and rights-cleared content. Show Cast, playback, Home, notification controls and Stop. Hide keys and personal notifications. Provide an accessible video link.
6. Check third-party notices, corresponding source and redistribution obligations for LibVLC and dependencies. Review provider terms before enabling any optional service. Verify the site, policy and support mailbox. Exercise LAN approval and guest access, seeking, background Cast, shared resume and remote navigation on the Play-delivered build.
7. Run [closed testing if required](https://support.google.com/googleplay/android-developer/answer/14151465) and obtain production access before rollout. Check the current Play Console requirements and resolve review findings before release.

## Website and Ubuntu releases

The [Website workflow](https://github.com/keiferstone/Haus-Media/actions/workflows/pages.yml) checks pull requests and deploys site changes automatically after they reach `main`. Each successful deployment is recorded as a `website-<run ID>-<attempt>` GitHub release. To redeploy, run **Website → Run workflow** on **main**. In repository settings, keep GitHub Pages set to **GitHub Actions** and the existing **github-pages** environment restricted to the **main** branch.

- Edit the Ubuntu setup guide in `play/index.html` and the shared header, footer and styles in `play/layout.html`. The icon comes from `play/artwork/512.png`.
- Edit `android/app/src/main/assets/privacy.txt` for both Android and the public policy. Keep the title and effective date together. Separate paragraphs with blank lines and put each section heading immediately above its first paragraph. Website changes go live on deployment. Installed apps receive text changes with their next app update.
- Preview with `./play/build-website.ps1` in PowerShell 7. Open `dist/pages/index.html` and `dist/pages/privacy.html`. Only those pages and `icon.png` are deployed. Check the live URLs before submitting to Play.
- The download links follow the latest GitHub Release. To build the server package locally, run `./deploy/build-server.ps1` in PowerShell 7 with Go installed. The ZIP and checksum go to `dist/server`.

### Release the Ubuntu server

1. Merge the intended server changes into main. Update the compatibility notes in README.md and play/index.html when needed. Check the public setup guide and privacy policy for outdated dashboard labels.
2. Open [Actions → Ubuntu server](https://github.com/keiferstone/Haus-Media/actions/workflows/server-release.yml) and choose **Run workflow** on **main**. Leave **verify** selected for a dry run. Server changes in pull requests and pushes to main also trigger verification.
3. To publish, select **publish**, enter a new server version such as `1.1.2` without a prefix, and supply a release summary with upgrade instructions. The version must be higher than the latest release. Let the workflow create the tag.
4. Check the **server-production** deployment, run summary and [latest release](https://github.com/keiferstone/Haus-Media/releases/latest). Confirm the public setup guide still matches the release. Android and server versions can differ.

Verification runs Go module checks, vet, race-enabled tests, dashboard syntax checks and govulncheck on the source and both Linux binaries. It checks the ZIP inventory and both checksum manifests. The tested ZIP and checksum are available as a workflow artifact for seven days.

The server publish job records a **server-production** GitHub deployment. Before the first publication, create that environment in repository settings, restrict it to the **main** branch and configure any required reviewers. The workflow also restricts publication to a manual dispatch from `main`. It checks the tested ZIP digest and the current main commit, then publishes `server-vX.Y.Z` with `haus-ubuntu.zip` and `SHA256SUMS`. It downloads both public files through the same latest-release links used by the site and compares their bytes. This does not install the server on Ubuntu or publish an Android app.

If main moves, run the workflow again from the new tip. If publication or the public download check fails, inspect the tag, draft and published assets before retrying. A release may already be live. Website and Android releases explicitly do not become the latest release, which remains reserved for the server downloads.

Website deployment and release recording are separate jobs. If recording fails, the website may already be live; inspect the deployment, tag and release before rerunning the failed job. A rerun for the same deployment accepts its existing published release only when the tag points to the deployed commit.

See [Fastlane deployment setup](FASTLANE.md) for GitHub Actions, Google Cloud federation and manual production approval.
