# Setup, Build, and Test

This guide gives copy-pasteable commands to build Rill and run its formatting, static analysis, unit, and native tests. All commands match `app/build.gradle`, `tools/loopback.sh`, and `.github/workflows/android.yml`.

## Prerequisites

Install the tools below before running any Gradle or test command. Gradle `9.3.0` downloads automatically through the `./gradlew` wrapper script defined in `gradle/wrapper/gradle-wrapper.properties`.

| Tool | Required Version | Purpose |
| --- | --- | --- |
| Java Development Kit (JDK) | 25 (Temurin 25 in CI) | Run Gradle and compile Java 21 bytecode |
| Android Software Development Kit (SDK) Platform | API 37 (`platforms;android-37`) | Compile against Android SDK 37 |
| Android SDK Build Tools | `36.0.0` (`build-tools;36.0.0`) | Package and verify Android Package (APK) |
| Android Debug Bridge (`adb`) | Any recent SDK Platform Tools | Optional: install and launch on device |
| Linux `x86_64` shell tools | `curl`, `sha256sum`, `unzip` | Optional: host loopback test only |

## Install and Run

Follow these steps to configure the SDK, run checks, and build the debug APK.

1. Set `JAVA_HOME` to JDK 25 and configure `ANDROID_HOME` or `local.properties`.

```sh
export JAVA_HOME="/path/to/jdk-25"
export ANDROID_HOME="/path/to/android-sdk"
```

2. Install Android SDK Platform 37 and Build Tools `36.0.0` using `sdkmanager`.

```sh
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "platforms;android-37" "build-tools;36.0.0"
```

3. Run formatting, static analysis, Android lint, Java Virtual Machine (JVM) unit tests, and build the debug APK.

```sh
./gradlew spotlessCheck :app:checkstyleMain :app:checkstyleTest :app:spotbugsDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

4. Locate the generated debug APK at `app/build/outputs/apk/debug/app-debug.apk`.

5. Optionally build the shrunk release APK.

```sh
./gradlew :app:assembleRelease
```

6. Optionally install and launch the debug APK on an Android 8.0 or newer device.

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.rill.client/.MainActivity
```

## Verify and Test

Rill uses automated code quality checks, JVM unit tests, and native peer-to-peer transfer suites.

| Check | Scope | Command |
| --- | --- | --- |
| Auto-format Java sources | Google Java Format via Spotless | `./gradlew spotlessApply` |
| Static analysis and lint | Spotless, Checkstyle, SpotBugs, Android Lint | `./gradlew --continue spotlessCheck :app:checkstyleMain :app:checkstyleTest :app:spotbugsDebug :app:lintDebug` |
| JVM unit tests | `QueueTest.java` and `FileSecurityTest.java` | `./gradlew :app:testDebugUnitTest` |
| Linux native loopback test | `integration/Loopback.java` on `x86_64` | `bash tools/loopback.sh` |
| Android device test | `DeviceTransferTest.java` on API 26+ | `./gradlew :app:connectedDebugAndroidTest` |
| APK signature verification | Debug APK signature check | `"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify app/build/outputs/apk/debug/app-debug.apk` |

The `tools/loopback.sh` script exits early on non-Linux or non-`x86_64` machines. On Linux `x86_64`, it downloads `libtorrent4j` `2.1.0-39`, checks SHA-256 sums, compiles pure-Java core files with `--release 21`, and runs `Loopback`.

## Environment Variables

Rill itself reads no custom runtime environment variables. User settings persist in Android `SharedPreferences` under the `"settings"` name inside `Rill.java`.

### Essential Environment Variables

| Variable | Required For | Notes |
| --- | --- | --- |
| `ANDROID_HOME` | Gradle Android builds when `local.properties` is absent | Points Gradle and `sdkmanager` to the Android SDK |
| `JAVA_HOME` | `./gradlew` and `tools/loopback.sh` | Must point to JDK 25 |

### Advanced and Test Environment Variables

| Variable | Used By | Notes |
| --- | --- | --- |
| `GRADLE_USER_HOME` | `gradle/wrapper/gradle-wrapper.properties` | Stores downloaded Gradle `9.3.0` distribution and caches |
| `LD_PRELOAD` | `tools/loopback.sh` | Prepends HotSpot `libjsig.so` for native signal chaining |
| `GH_TOKEN` | `.github/workflows/android.yml` | GitHub Actions token for tagged release uploads |
| `APK_PATH` | `.github/workflows/android.yml` | Output path passed to `gh release create` |
| `TAG` | `.github/workflows/android.yml` | Git tag name for release publication |
