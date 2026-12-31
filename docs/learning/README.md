# Rill Developer Learning Guide

Rill is an Android BitTorrent client built with a Java Development Kit (JDK) 25 toolchain that wraps the native C++ `libtorrent` engine through `libtorrent4j`. This guide explains how to build, navigate, and modify the codebase using verified project files.

## Project Summary

Rill splits its codebase into a thin Android shell and a pure-Java BitTorrent core. The table below summarizes the key project facts from `app/build.gradle` and `app/src/main/AndroidManifest.xml`.

| Aspect | Value | Source |
| --- | --- | --- |
| Application ID | `dev.rill.client` | `app/build.gradle` |
| Minimum Android SDK | API 26 (Android 8.0) | `app/build.gradle` |
| Target and Compile SDK | Target API 36 (Android 16), Compile API 37 | `app/build.gradle` |
| Gradle and AGP | Gradle `9.3.0` and Android Gradle Plugin (AGP) `9.0.0` | `gradle-wrapper.properties`, `build.gradle` |
| Java Toolchain and Bytecode | JDK 25 toolchain, Java 21 bytecode | `app/build.gradle` |
| Native Engine Wrapper | `org.libtorrent4j:libtorrent4j:2.1.0-39` (`useLegacyPackaging = false`) | `app/build.gradle` |
| AndroidX and UI Libraries | `core`, `appcompat`, `activity`, `recyclerview`, `material` | `app/build.gradle` |
| Production Java Classes | 18 files in `dev.rill.client` | `app/src/main/java/dev/rill/client/` |
| UI Approach | Programmatic Material 3 views with zero XML layouts | `app/src/main/java/dev/rill/client/Ui.java` |

## Reading Order

Follow the files below in order to move from local setup to architecture, core mechanics, and design trade-offs.

| File | Topic | Best For |
| --- | --- | --- |
| [00-setup.md](./00-setup.md) | Build, test, and environment setup | Running static checks, tests, and APK builds |
| [01-architecture-and-flow.md](./01-architecture-and-flow.md) | Layers, components, and magnet trace | Mapping files and following runtime flow |
| [02-technical-concepts.md](./02-technical-concepts.md) | Core abstractions, security, and protocols | Understanding threading, JNI, security, and UI |
| [03-unique-ideas-and-principles.md](./03-unique-ideas-and-principles.md) | Design rationale and trade-offs | Making safe changes without breaking invariants |

## Diagram Index

Each diagram is a standalone Scalable Vector Graphics (SVG) file stored in `docs/learning/diagrams/`.

| Diagram | Primary Guide | What It Shows |
| --- | --- | --- |
| [architecture.svg](./diagrams/architecture.svg) | [01-architecture-and-flow.md](./01-architecture-and-flow.md) | Three-tier boundary across shell, core, and JNI |
| [end-to-end-flow.svg](./diagrams/end-to-end-flow.svg) | [01-architecture-and-flow.md](./01-architecture-and-flow.md) | Twelve-step trace from magnet paste to completion |
| [concept-map.svg](./diagrams/concept-map.svg) | [02-technical-concepts.md](./02-technical-concepts.md) | Hub-and-spoke view of core mechanisms |

## Coverage & Gaps

Every claim in this guide comes from files directly inspected in the repository.

### Inspection Depth

| Scope | Files | Status |
| --- | --- | --- |
| Production Java source | All 18 files in `app/src/main/java/dev/rill/client/` | Inspected in depth |
| Unit and device tests | `QueueTest.java`, `FileSecurityTest.java`, `DeviceTransferTest.java` | Inspected in depth |
| Integration test harness | `integration/Loopback.java`, `tools/loopback.sh` | Inspected in depth |
| Build, lint, and CI manifests | `build.gradle`, `app/build.gradle`, `proguard-rules.pro`, `config/`, `.github/workflows/android.yml` | Inspected in depth |
| App manifest and XML config | `AndroidManifest.xml`, `paths.xml`, `extraction.xml`, `network_security_config.xml` | Inspected in depth |
| Theme and string resources | `values/strings.xml`, `values/styles.xml`, `values-night/styles.xml` | Sampled |
| Assets, icons, and docs media | `app/src/main/res/drawable/`, `app/src/main/assets/`, `docs/` | Skipped |
| Wrapper binary and build outputs | `gradle/wrapper/gradle-wrapper.jar`, `.gradle/`, `build/` | Skipped |

### Unconfirmed Gaps and Missing Ecosystem Files

- **Release signing**: `app/build.gradle` configures R8 minification, resource shrinking, and `app/proguard-rules.pro`, but defines no release signing configuration.
- **Machine-local SDK config**: `local.properties` is excluded by `.gitignore` and holds the developer-specific `sdk.dir` path.
- **Gradle version catalog**: `gradle/libs.versions.toml` is absent because dependency versions live inline in `build.gradle` and `app/build.gradle`.
- **Verification scope**: Static analysis, Android lint, JVM unit tests, and APK builds ran locally; Linux loopback and Android instrumentation tests run in CI.
