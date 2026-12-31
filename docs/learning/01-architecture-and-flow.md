# Architecture and End-to-End Flow

Rill separates Android platform integration from a pure-Java BitTorrent core so the transfer engine runs unchanged on Android and Linux. This document maps the directory layout, core components, and a complete magnet download trace.

## Architecture Overview

Rill follows a three-layer design: an Android shell, a pure-Java core, and a native Java Native Interface (JNI) engine. The Android `Application` subclass `Rill` owns a single background worker thread that serializes every call into `Engine`. Because the pure-Java core imports zero Android classes, the same engine runs in `QueueTest`, `FileSecurityTest`, and `Loopback`.

See [02-technical-concepts.md](./02-technical-concepts.md) for detailed mechanics of the coordinator, security shield, state snapshots, and JNI memory rules.

## Top-Level Directory Tree

The repository contains one `:app` Gradle module, static analysis configurations, one shared native test file, and one Linux test script.

```text
.
├── .github/workflows/android.yml   # Continuous Integration (CI): lint, static analysis, unit, loopback, emulator, release
├── app/
│   ├── build.gradle                # AGP 9.0.0, JDK 25 toolchain (Java 21 bytecode), compileSdk 37, targetSdk 36
│   ├── proguard-rules.pro          # R8 keep rules for Rill entry points and libtorrent4j SWIG callbacks
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml # Permissions, MainActivity intents, TransferService, FileProvider, security config
│       │   ├── assets/*.txt        # Open-source license texts shown in Settings
│       │   ├── java/dev/rill/client/ # All 18 production Java classes
│       │   └── res/                # Vector drawables, Material 3 themes, strings, XML rules (no layout XMLs)
│       ├── test/java/dev/rill/client/ # Pure-JVM unit tests (QueueTest.java, FileSecurityTest.java)
│       └── androidTest/java/dev/rill/client/DeviceTransferTest.java # On-device Loopback runner
├── config/
│   ├── checkstyle/checkstyle.xml   # Checkstyle rules for main, test, and integration Java sources
│   └── spotbugs/exclude.xml        # SpotBugs exclusions for generated R classes and verified path checks
├── docs/                           # README screenshots, architecture diagram, and developer learning guide (docs/learning/)
├── gradle/wrapper/                 # Gradle 9.3.0 wrapper JAR and properties
├── integration/Loopback.java       # 96 MiB local peer-to-peer transfer and cache test suite
├── tools/loopback.sh               # Linux x86_64 runner for integration/Loopback.java
├── build.gradle                    # Root plugin declarations (AGP, Spotless, SpotBugs)
├── gradle.properties               # AndroidX, non-transitive R, and JVM heap flags
└── settings.gradle                 # Root project name and :app include
```

## System Architecture Diagram

![Rill System Architecture](./diagrams/architecture.svg)

## Component Table

The table below lists every production class in `app/src/main/java/dev/rill/client/` and the shared test harness.

| Component | Responsibility | Key Files |
| --- | --- | --- |
| `Rill` | Process coordinator, `NetworkCallback` monitor, `AtomicLong` revision, snapshot publisher | `Rill.java` |
| `MainActivity`, `Panels`, `Ui`, `TransferAdapter` | Programmatic Material 3 User Interface (UI), edge-to-edge, predictive back, diffed list | `MainActivity.java`, `Panels.java`, `Ui.java`, `TransferAdapter.java` |
| Modal Bottom Sheets | Modular Material 3 sheets for magnets, files, details, and settings | `AddTorrentSheet.java`, `FileSelectionSheet.java`, `TransferDetailSheet.java`, `SettingsSheet.java` |
| `TransferService` | Data-sync Foreground Service (FGS), notifications, renewed `WakeLock`, `WifiLock` | `TransferService.java` |
| `Exporter` | Copies completed files via Storage Access Framework (SAF) and maps MIME types | `Exporter.java` |
| `Engine` | Transfer queue, slot scheduler, poll loop, 30-second checkpoints, post-download scan | `Engine.java` |
| `FileSecurity` | Pure-Java pre-download path/BiDi/extension checks and post-download magic-byte scanner | `FileSecurity.java` |
| `SessionConfig` | Pure-Java mobile-tuned `libtorrent` `SettingsPack` builder | `SessionConfig.java` |
| `NativeSession` | Simplified Wrapper and Interface Generator (SWIG) JNI bridge and `removeAndAwait` | `NativeSession.java` |
| `DhtCache` | Persists Distributed Hash Table (DHT) contacts without node IDs | `DhtCache.java` |
| `Store` | Atomic `.job` files, path and symlink confinement, magic-byte gate in `ready()` | `Store.java` |
| `Transfer` | Transfer state, `Part` entries with `FileSecurity.Assessment`, detached snapshots | `Transfer.java` |
| `Loopback` & Tests | Shared 96 MiB native loopback suite and pure-JVM unit tests | `Loopback.java`, `QueueTest.java`, `FileSecurityTest.java`, `DeviceTransferTest.java` |

## End-to-End Trace: Magnet Link with File Selection

The snippet below shows how `AddTorrentSheet`, `Engine`, and `NativeSession` process a magnet link when file selection is enabled.

```java
Transfer draft = NativeSession.magnet(link); // Parse on Rill.io thread
draft.choose = true;                         // User checked "Choose files before downloading"
engine.add(draft, null);                     // Save .job and mark active on Rill.worker
engine.tick(null);                           // Attach with TorrentFlags.UPLOAD_MODE
// ... libtorrent emits alert -> Rill.wake() -> engine.tick(null) ...
engine.choose(t, selected, sequential, allowRisky); // Reattach with chosen BitSet priorities
```

![End-to-End Magnet Flow](./diagrams/end-to-end-flow.svg)

Follow these twelve steps to trace the transfer from magnet input to completion:

1. The user pastes a `magnet:?` URI in `AddTorrentSheet` and enables `Choose files before downloading`.
2. `Rill.preview` parses the URI via `NativeSession.magnet` on the I/O thread and checks duplicates on `worker`.
3. `AddTorrentSheet` dispatches a command that runs `Engine.add` to save the `.job` record via `Store.save`.
4. `Rill.launch` starts `TransferService` as a data-sync foreground service, which calls `Rill.connect`.
5. `Rill.cycle` checks `ConnectivityManager` and calls `Engine.tick` to attach the transfer in upload mode.
6. `libtorrent` discovers peers via trackers or DHT and downloads torrent metadata without requesting payload pieces.
7. `NativeSession.notifier` fires `Rill.wake()`, which schedules `Rill.cycle` after a 25-millisecond coalesce delay.
8. `Engine.poll` runs `NativeSession.catalog`, screens paths with `FileSecurity.assessPath`, auto-deselects blocked files, and pauses in `Choose files`.
9. `MainActivity.render` updates `TransferAdapter`, and the user reviews files in `FileSelectionSheet`.
10. `Engine.choose` detaches the handle, applies the `BitSet` priorities and `allowRiskyFiles` flag, and marks the transfer active.
11. The one-second `Rill.ticker` calls `Engine.tick(null)`, updating rates and saving `.resume` checkpoints every 30 seconds.
12. On completion, `Engine.poll` scans payloads with `FileSecurity.verifyMagicBytes`, flushes disk cache, and triggers `TransferService.completed`.
