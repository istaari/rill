# Rill

Rill is a minimalist Android torrent client written in Java. [libtorrent4j](https://github.com/aldenml/libtorrent4j) 2.1.0-39 calls [arvidn/libtorrent](https://github.com/arvidn/libtorrent) through JNI. Matching prebuilt libraries cover arm64-v8a, armeabi-v7a, x86 and x86_64.

## Use Rill

1. Tap **Add torrent**. Paste a magnet link or press **Open .torrent file**. Android can also send magnet links and torrent documents directly to Rill.
2. Select the files you want. For a magnet, enable **Choose files before downloading** to wait for metadata without requesting the payload. When the row says **Choose files**, open it to continue.
3. Use the row button to pause or resume. Tap a row for file progress, speeds, time remaining, peer and tracker counts, and seeding controls. **More** offers a piece recheck, peer refresh and hash copy.
4. When complete, tap a file to open or share it. Use **Save files to folder** to make a separate copy using the system picker. Wait for the copy to finish.
5. **Remove** asks for confirmation before deleting private data and progress. Exported copies remain in their destination. **Save first** starts an export and leaves the transfer intact.

Use files you have permission to share, such as an official Linux distribution. Peers can see your network address. Rill uploads pieces during downloads. Magnet metadata and downloads depend on reachable peers. A stalled swarm can remain at **Finding peers**.

## Defaults and limits

- Android 8.0 or newer. Compile and target SDK 36. The interface follows the system light or dark theme.
- Up to three downloads by default. Choose 1–10 in Settings. Oldest waiting downloads start first. Speed limits are global KiB/s values. Zero means unlimited.
- Post-completion seeding is optional. Enable it in Settings or tap **Seed** on a finished transfer. **Pause all** stops downloads and seeds. **Resume downloads** skips completed transfers, errors and pending file choices.
- The optional Wi-Fi restriction checks the default Android network on each update. Network changes can take a polling interval to register. The app provides no VPN or anonymity service.
- Native files are isolated inside private app storage. No broad storage permission is required. Exporting needs additional destination space. Save a copy before uninstalling, clearing data or changing signing keys. A cancelled copy may leave previously copied files at the destination.
- Android can limit foreground data-sync service runtime. Reopening Rill restores unfinished active jobs after a system stop. Manually paused jobs stay paused. Notification permission is optional.
- Metadata is limited to 12 MiB and 20,000 entries including padding. Rill rejects unsafe paths and symbolic links. File sharing becomes available once the selection has finished.

## Build and run

Open this directory in Android Studio with JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. For a command-line build set ANDROID_HOME to your SDK and run the following.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Use gradlew.bat on Windows. The wrapper pins Gradle 8.13 with its distribution checksum. Android Gradle Plugin 8.10.1 resolves dependencies from Maven Central and Google. No local NDK is needed.

Debug builds use the machine's development signing key. Use Android Studio's **Generate Signed Bundle / APK** flow with a private long-lived release key for distribution. Do not check signing credentials into version control. Minification is disabled. If you enable R8, preserve the libtorrent4j SWIG classes and repeat the native tests.

## GitHub Actions

[Android CI](https://github.com/istaari/rill/actions/workflows/android.yml) runs Android lint, unit tests, and native transfer tests on Linux and an Android 15 emulator for branch pushes, pull requests, and tag pushes. If checks fail, open the run to download any available reports.

Push any new Git tag to build a debug APK after the checks pass. For example, to tag the current commit as `v1.0.1`, run

```sh
git tag v1.0.1
git push origin v1.0.1
```

Open the tag’s workflow run and download **Rill-v1.0.1-debug.apk** under **Artifacts**. The tag sets the filename. The app version comes from `app/build.gradle`. Each runner uses a temporary debug signing key, so installing over a previous build may require uninstalling it first. Export your downloads before uninstalling.

## Tests

| Command | Coverage |
| --- | --- |
| `./gradlew testDebugUnitTest` | Queue persistence, corrupt records, path checks, duplicate matching, file selection and formatting |
| `bash tools/loopback.sh` | Native integration on Linux x86_64. Requires JDK 17, curl, unzip and sha256sum |
| `./gradlew connectedDebugAndroidTest` | Same integration exercise on a connected Android device or emulator |
| `./gradlew lintDebug` | Android static checks |

The integration test creates a small hybrid torrent with deterministic content. Two native sessions communicate over loopback with external discovery disabled. It checks magnet metadata, selected files, byte equality, duplicates, pausing, queue restoration, seeding, rechecking, damaged resume data fallback and removal. The Linux script downloads checksum-pinned Java and Linux artifacts.

## Code map

| Component | Responsibility |
| --- | --- |
| MainActivity, Ui, Panels | Java views, system picker, previews, details and preferences |
| Rill, TransferService | Serial worker, network policy, notifications and background lifecycle |
| Engine, NativeSession | Queue policy, native handles, alerts, transfer limits and fast resume |
| Store, Transfer, Exporter | Atomic records, isolated payloads, snapshots and document provider copies |
| integration/Loopback.java | Shared desktop and Android JNI tests |

Sources are in `app/src/main/java/dev/rill/client/`. Queue records and native resume files are written atomically. Rill requests checkpoints every 30 seconds and when pausing. A damaged resume cache falls back to the original input. Magnets may need to reacquire metadata.

Third-party notices are available in **Settings → Open source licenses** and under `app/src/main/assets/`. They include libtorrent4j (MIT), libtorrent (BSD), Boost (Boost Software License 1.0) and OpenSSL (Apache 2.0). AndroidX, Kotlin runtime dependencies and the Gradle wrapper use Apache 2.0.
