# Rill

[![Android CI](https://github.com/istaari/rill/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/istaari/rill/actions/workflows/android.yml)
![Android 8.0 or later](https://img.shields.io/badge/Android-8.0%2B-006A59?logo=android&logoColor=white)
![JDK 25 · Java 21](https://img.shields.io/badge/JDK%2025-Java%2021-2B577C?logo=openjdk&logoColor=white)

Rill is a BitTorrent client for Android built with a JDK 25 Gradle toolchain (targeting Java 21 bytecode for Android 8.0+), a Material 3 UI with Android 16 (API 36) edge-to-edge and predictive back support, and [libtorrent4j](https://github.com/aldenml/libtorrent4j) (`2.1.0-39`) to run the native [libtorrent](https://github.com/arvidn/libtorrent) engine through JNI with uncompressed native libraries (`useLegacyPackaging = false`).

**[Download APK](https://github.com/istaari/rill/actions/runs/49710152061/artifacts/16959820435)**

## Features

- **Torrenting**: Add magnet links (with clipboard paste) or `.torrent` files, pick individual files before or after starting, enable sequential downloading, pause/resume/bulk-control transfers, recheck data, reannounce for peers, and optionally keep seeding after completion.
- **Material 3 & Android 16**: Edge-to-edge layout across system bars, display cutouts, and IME; predictive back support for search and modal bottom sheets; live filter chips with counts (`All`, `Active`, `Paused`, `Done`); real-time download/upload sparklines; low-storage warnings; and light/dark themes.
- **Malware & Suspicious File Shield**: Pre-download detection of dangerous extensions, disguised double extensions (for example `.mp4.exe`), and Unicode BiDi/invisible character spoofing with automatic deselection and forced review, plus post-download magic-byte and disguised-APK scanning that blocks unsafe opens/exports unless explicitly overridden.
- **Performance & Background Reliability**: Tuned `libtorrent` socket buffers, connection limits, and AIO/hashing threads; opportunistic peer encryption; reactive `NetworkCallback` transitions; renewed `WakeLock` and low-latency `WifiLock` during active transfers; and single-transfer removal without tearing down sibling sessions.
- **Export & Share**: Open or share completed files through `FileProvider`, or copy them to any user-chosen folder via the Storage Access Framework.

## Screenshots

<p align="center">
  <img src="docs/screenshots/transfers.png" width="31%" alt="Material 3 transfer list with live speed sparklines, filter chips with counts, a suspicious-file warning badge, and Add torrent button.">
  &nbsp;
  <img src="docs/screenshots/choose-files.png" width="31%" alt="Dark-mode Material 3 file selection bottom sheet showing the Security Shield warning banner and an auto-deselected disguised executable.">
  &nbsp;
  <img src="docs/screenshots/transfer-details.png" width="31%" alt="Material 3 transfer details bottom sheet showing completion progress, transfer stats, file list, and Save files to folder action.">
</p>

## Getting started

### Add a torrent

Select **Add torrent**.

| Source | Steps |
| --- | --- |
| Magnet link | Paste or enter the magnet link. Enable **Choose files before downloading** to review the file list and security checks first, then select **Add magnet**. |
| Torrent file | Select **Open .torrent file**, choose the `.torrent` file, review or adjust the selected files, then select **Download**. |

You can also change file selection later from the transfer details sheet.

### Manage transfers

Tap a transfer card to open **Transfer details**, view progress, speeds, ETA, peer/seed/tracker counts, and manage individual files. Use **Pause** or **Resume** to control a single transfer, or open the top-bar menu for **Pause all**, **Resume downloads**, and **Open .torrent file**.

Open **Settings** to configure:

- **Wi-Fi only** — pause downloads and seeding on cellular data.
- **Keep seeding after completion** — continue uploading pieces once a transfer finishes.
- **Malware & suspicious file shield** — auto-block dangerous executables and disguised filenames.
- **Active downloads (1–10)** — maximum simultaneous active downloads.
- **Download limit (KiB/s, 0 = unlimited)** and **Upload limit (KiB/s, 0 = unlimited)** — global bandwidth caps.

When choosing files, you can also toggle **Download sequentially** to fetch pieces in order from start to end.

### Security shield

Rill inspects torrent metadata before downloading and completed payloads before opening or exporting:

- **Pre-download**: Automatically deselects dangerous executables, double-extension decoys, and filenames with hidden BiDi/zero-width characters, and opens the file-selection sheet for review.
- **Post-download**: Verifies file headers (PE, ELF, Mach-O, DEX, LNK, shell scripts, and disguised APKs) and blocks opening or exporting mismatched payloads unless you explicitly override the warning.

### Open or save completed files

Open a completed transfer to open or share an individual safe file. To keep a copy outside Rill's private storage:

1. Open the completed transfer.
2. Select **Save files to folder**.
3. Choose a destination folder.
4. Wait for the copy to finish.

## Privacy and storage

During a download or while seeding, other peers in the swarm can see your IP address. Rill also uploads pieces to other peers while it downloads.

Rill keeps transfer data in private app storage with `allowBackup="false"` and cleartext HTTP disabled outside local loopback. Save files to another folder before removing a transfer or uninstalling Rill if you want to keep a separate copy.

## Build and test

### Requirements

- **JDK 25** (Gradle `9.3.0` wrapper and AGP `9.0.0`; compiles to Java 21 bytecode for `minSdk 26`).
- **Android SDK Platform 36** (`compileSdk 36`, `targetSdk 36`).
- **Android SDK Build Tools 36.0.0**.
- **Android 8.0 (API 26) or later** to install and run the app.

Set `ANDROID_HOME` to your Android SDK directory or define `sdk.dir` in `local.properties`.

### Format, lint, and unit tests

Run formatting, static analysis, Android Lint, and JVM unit tests (no emulator required):

```sh
./gradlew spotlessCheck :app:checkstyleMain :app:checkstyleTest :app:spotbugsDebug :app:lintDebug :app:testDebugUnitTest
```

To auto-format Java sources with Google Java Format:

```sh
./gradlew spotlessApply
```

### Build APKs

```sh
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Gradle writes the debug APK to `app/build/outputs/apk/debug/app-debug.apk`.

### Run native transfer tests

To test a transfer between two local peers, use the command for your environment:

| Test environment | Command |
| --- | --- |
| Linux (x86-64) | `bash tools/loopback.sh` |
| Android device or emulator | `./gradlew :app:connectedDebugAndroidTest` |

## Architecture & developer guide

Rill uses [libtorrent4j](https://github.com/aldenml/libtorrent4j) to call [libtorrent](https://github.com/arvidn/libtorrent) through JNI. The diagram below is a conceptual overview of BitTorrent protocol responsibilities and peer communication; most of the protocol machinery shown is provided by the native `libtorrent` engine.

<p align="center">
  <img src="docs/assets/bittorrent-client-architecture.svg" alt="Conceptual BitTorrent client architecture showing metadata parsing, tracker and DHT peer discovery, peer connections, piece scheduling, verification, uploads, and the swarm." width="900">
</p>

For a codebase walkthrough, architecture diagrams, and design rationale, see the developer learning guide in [docs/learning/README.md](docs/learning/README.md).

## Contributing

Bug reports and feature requests are welcome through the [issue tracker](https://github.com/istaari/rill/issues).

For a pull request:

1. Fork the repository and create a branch for your change.
2. Keep the change focused and include tests when appropriate.
3. Run Spotless, Checkstyle, SpotBugs, Android Lint, and unit tests locally.
4. Open a pull request with a description of the change and the test results.

CI runs Spotless, Checkstyle, SpotBugs, Android Lint, JVM unit tests, the Linux loopback transfer test, and Android instrumentation tests.

## Third-party licenses

Third-party license texts are included in `app/src/main/assets/` and can also be viewed in the app under **Settings → Open source licenses**.
