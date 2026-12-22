# Rill

[![Android CI](https://github.com/istaari/rill/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/istaari/rill/actions/workflows/android.yml)
![Android 8.0 or later](https://img.shields.io/badge/Android-8.0%2B-006A59?logo=android&logoColor=white)
![Java 17](https://img.shields.io/badge/Java-17-2B577C?logo=openjdk&logoColor=white)

Rill is a BitTorrent client for Android. It uses Java 17 and [libtorrent4j](https://github.com/aldenml/libtorrent4j) to access the native [libtorrent](https://github.com/arvidn/libtorrent) engine through JNI.

**[Browse debug builds](https://github.com/istaari/rill/actions/workflows/android.yml)** · [Build from source](#build-and-test) · [Report a problem](https://github.com/istaari/rill/issues/new)

Debug APKs are uploaded by successful workflow runs triggered by version tags. Open the relevant tagged run and download its `Rill-…-debug.apk` artifact. GitHub may require you to sign in, and workflow artifacts can expire. To make your own copy, [build from source](#build-and-test).

## Features

- Add torrents using magnet links or `.torrent` files.
- Choose which files to download, and change the selection later.
- Pause or resume individual transfers, or pause and resume all transfers.
- Monitor progress, download and upload rates, estimated time remaining, peers, seeds, and trackers.
- Search transfers and filter the list by all, active, paused, or completed.
- Set global download and upload speed limits, in KiB/s.
- Limit the number of active downloads and optionally use Wi-Fi only.
- Choose sequential downloading for an individual torrent.
- Continue seeding after completion, or start seeding manually.
- Open or share completed files, or save a copy to another folder.

## Screenshots

<p align="center">
  <img src="docs/screenshots/transfers.png" width="31%" alt="Transfer list showing the speed and progress of three sample transfers.">
  &nbsp;
  <img src="docs/screenshots/choose-files.png" width="31%" alt="File selection screen in dark mode with two recordings selected.">
  &nbsp;
  <img src="docs/screenshots/transfer-details.png" width="31%" alt="Transfer details showing two completed files and one skipped file.">
</p>

## Getting started

### Add a torrent

Select **Add torrent**.

| Source | Steps |
| --- | --- |
| Magnet link | Paste the magnet link. Select **Choose files before downloading** to review the file list first, then select **Add magnet**. |
| Torrent file | Select **Open .torrent file**, choose the `.torrent` file, select the files you want, then select **Download**. |

You can also change file selection later from the transfer details.

### Manage transfers

Open a transfer to see its progress, speeds, remaining time, peer and seed counts, tracker count, and file list. Use **Pause** or **Resume** to control an individual transfer. The transfer actions menu also includes **Pause all** and **Resume downloads**.

Open **Settings** to configure:

- **Wi-Fi only** — restrict transfers to Wi-Fi.
- **Keep seeding after completion** — continue uploading after a download finishes.
- **Active downloads** — choose between 1 and 10 simultaneous downloads.
- **Download KiB/s** and **Upload KiB/s** — set global speed limits. Use `0` for unlimited speed.

When choosing files, you can also enable **Download sequentially** for that torrent.

### Open or save completed files

Open a completed transfer to open or share an individual file. To keep a copy outside Rill's private storage:

1. Open the completed transfer.
2. Select **Save files to folder**.
3. Choose a destination folder.
4. Wait for the copy to finish.

## Privacy and storage

During a download or while seeding, other peers in the swarm can see your IP address. Rill also uploads pieces to other peers while it downloads.

Rill keeps transfer data in its private app storage. Save files to another folder before removing a transfer or uninstalling Rill if you want to keep a separate copy.

## Build and test

### Requirements

- JDK 17.
- Android SDK Platform 36.
- Android SDK Build Tools 35.0.0.
- Android 8.0 (API 26) or later to install and run the app.

Set `ANDROID_HOME` to your Android SDK directory.

### Build the debug APK

Run:

```sh
./gradlew lintDebug testDebugUnitTest assembleDebug
```

Gradle writes the APK to:

```
app/build/outputs/apk/debug/app-debug.apk
```

### Run transfer tests

To test a transfer between two local peers, use the command for your environment.

| Test environment | Command |
| --- | --- |
| Linux (x86-64) | `bash tools/loopback.sh` |
| Android device or emulator | `./gradlew connectedDebugAndroidTest` |

## Architecture

Rill uses [libtorrent4j](https://github.com/aldenml/libtorrent4j) to call [libtorrent](https://github.com/arvidn/libtorrent) through JNI. The diagram below is a conceptual overview of BitTorrent protocol responsibilities and peer communication; it is not a class diagram of Rill. Most of the protocol machinery shown is provided by the native libtorrent engine.

<p align="center">
  <img src="docs/assets/bittorrent-client-architecture.svg" alt="Conceptual BitTorrent client architecture showing metadata parsing, tracker and DHT peer discovery, peer connections, piece scheduling, verification, uploads, and the swarm." width="900">
</p>

## Contributing

Bug reports and feature requests are welcome through the [issue tracker](https://github.com/istaari/rill/issues).

For a pull request:

1. Fork the repository and create a branch for your change.
2. Keep the change focused and include tests when appropriate.
3. Run the relevant checks locally.
4. Open a pull request with a description of the change and the test results.

The CI checks include Android lint and unit tests. The repository also includes a Linux peer-to-peer transfer test and Android instrumentation tests; see [Run transfer tests](#run-transfer-tests).

## Third-party licenses

Third-party license texts are included in `app/src/main/assets/` and can also be viewed in the app under **Settings → Open source licenses**.
