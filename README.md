# Rill

[![Android CI](https://github.com/istaari/rill/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/istaari/rill/actions/workflows/android.yml)
![Android 8.0 or later](https://img.shields.io/badge/Android-8.0%2B-006A59?logo=android&logoColor=white)
![Java 17](https://img.shields.io/badge/Java-17-2B577C?logo=openjdk&logoColor=white)

Rill is a BitTorrent client for Android. You can select files, pause transfers and set speed limits.

**[Download the debug APK](https://github.com/istaari/rill/actions/runs/49710152061/artifacts/16959820435)** · [Build from source](#build-and-test) · [Report a problem](https://github.com/istaari/rill/issues/new)

Sign in to GitHub to download the APK. You can use this link until 15 March 2027.

<p align="center">
  <img src="docs/screenshots/transfers.png" width="31%" alt="Rill shows the speed and progress of three sample transfers.">
  &nbsp;
  <img src="docs/screenshots/choose-files.png" width="31%" alt="The file list in dark mode shows two selected recordings.">
  &nbsp;
  <img src="docs/screenshots/transfer-details.png" width="31%" alt="The transfer details show two completed files and one skipped file.">
</p>


## BitTorrent protocol architecture

The diagram below gives a high-level view of how a BitTorrent client handles torrent metadata, peer discovery, peer connections, piece scheduling, data verification, and seeding.

<p align="center">
  <img src="docs/assets/bittorrent-client-architecture.svg" alt="BitTorrent client protocol architecture, including metadata parsing, tracker and DHT peer discovery, peer wire communication, piece scheduling, verification, upload and the swarm." width="100%">
</p>

## Download files

During a download, Rill sends file data to other peers. They can see your IP address.

Select **Add torrent**.

| Source | Steps |
| --- | --- |
| Magnet link | Paste the link. To see the file list first, select **Choose files before downloading**. Select **Add magnet**. |
| Torrent file | Select **Open .torrent file**. Open the `.torrent` file. Select the files to download. Select **Download**. |

If Rill shows **Choose files**, select the file icon. Select the files. Select **Apply & start**.

## Keep a copy

Rill keeps your files in private storage. Make a copy before you remove the transfer or uninstall Rill.

1. Open the completed transfer.
2. Select **Save files to folder**.
3. Select a folder.
4. Wait until Rill completes the copy.

## Build and test

Rill uses [libtorrent4j](https://github.com/aldenml/libtorrent4j) to call [libtorrent](https://github.com/arvidn/libtorrent) through JNI.

Install JDK 17, Android SDK Platform 36 and Android SDK Build Tools 35.0.0. Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew lintDebug testDebugUnitTest assembleDebug
```

Gradle writes the APK to `app/build/outputs/apk/debug/app-debug.apk`.

To test a transfer between two local peers, use the command for your system.

| Test environment | Command |
| --- | --- |
| Linux (x86-64) | `bash tools/loopback.sh` |
| Android device or emulator | `./gradlew connectedDebugAndroidTest` |

## Contribute

Include a short description of your change and the test results in your pull request.

[Open issues](https://github.com/istaari/rill/issues) · [Java source](app/src/main/java/dev/rill/client/) · [Unit tests](app/src/test/java/dev/rill/client/) · [Third-party licenses](app/src/main/assets/)
