# Unique Ideas and Design Principles

Rill makes deliberate architectural choices that favor safety, testability, and minimal footprint over conventional Android patterns. This guide explains why those choices exist, their trade-offs, and how to preserve them.

## 1. Keep the Core Free of Android APIs

**Why**: The pure-Java core (`Engine`, `Transfer`, `Store`, `FileSecurity`, `SessionConfig`) and native wrappers import zero Android classes. This boundary lets `QueueTest` and `FileSecurityTest` run on a plain Java Virtual Machine (JVM) and lets `integration/Loopback.java` run identically on Linux `x86_64` and Android devices.

**Trade-off**: `Rill` must push `SharedPreferences` values and network block reasons into `Engine` on every tick. See [Single-Threaded Coordinator](./02-technical-concepts.md#single-threaded-coordinator) for the wiring.

```java
// Do: inject policy values into Engine from Rill
engine.seed = prefs.getBoolean(PREF_SEED, false);
engine.malwareShield = prefs.getBoolean(PREF_MALWARE_SHIELD, true);
engine.tick(blocked);

// Don't: import Context or SharedPreferences inside Engine or FileSecurity
```

## 2. Gate Magnet Payloads Behind `UPLOAD_MODE`

**Why**: Magnet links arrive without file metadata, so Rill cannot validate paths or run security checks before attaching. Attaching with `TorrentFlags.UPLOAD_MODE` lets `libtorrent` fetch metadata from peers while blocking all payload piece requests until `NativeSession.catalog` validates every path and screens extensions.

**Trade-off**: Metadata arrival takes one extra poll cycle to clear `UPLOAD_MODE` or pause for file selection. See [JNI Bridge, Session Tuning, and SWIG Memory Hygiene](./02-technical-concepts.md#jni-bridge-session-tuning-and-swig-memory-hygiene).

```java
// Do: hold payload requests until catalog() validates paths and security
if (!info) flags = flags.or_(UPLOAD_MODE);

// Don't: allow payload downloads before checking symlinks, traversal, and extensions
```

## 3. Reset the Native Session on Network Changes

**Why**: Mobile devices switch frequently between cellular and Wi-Fi interfaces, leaving native sockets bound to dead addresses. `Rill` pairs a `ConnectivityManager.NetworkCallback` with `Rill.cycle` to close `Engine` whenever `getActiveNetwork()` changes, while `SessionConfig` disables the native IP notifier, UPnP, NAT-PMP, and LSD.

**Trade-off**: Switching networks briefly drops peer connections while `NativeSession` restarts on the new interface. See [Foreground Service, Network Gate, and Export](./02-technical-concepts.md#foreground-service-network-gate-and-export).

```java
// Do: let Android report network changes and reset Engine
if (!Objects.equals(previous, net)) {
  previous = net;
  engine.close();
}

// Don't: enable libtorrent's native netlink IP notifier on Android
```

## 4. Cache DHT Contacts Without Node Identity

**Why**: Cold-starting the Distributed Hash Table (DHT) takes time on mobile networks. However, saving full session state locks in stale settings and a persistent node ID (`nids`). `DhtCache` strips `nids`, ignores saved settings, and refuses to overwrite a valid cache with an empty offline snapshot.

**Trade-off**: Each fresh session builds a new DHT routing table from cached contact endpoints. See [DHT Cache and Peer Discovery Controls](./02-technical-concepts.md#dht-cache-and-peer-discovery-controls).

```java
// Do: keep contacts but clear node IDs
dht_state state = saved.getDht_state();
state.getNids().clear();

// Don't: persist nids or restore old session settings
```

## 5. Build a Modular Material 3 UI Without XML Layouts or ViewModels

**Why**: Rill uses a lightweight Material 3 stack (`core`, `appcompat`, `activity`, `recyclerview`, `material`) with zero XML layouts, Fragments, or ViewModels. Live transfer state stays in the process-owned `Rill` instance, while `MainActivity` and four dedicated sheet classes render detached `Transfer` snapshots.

**Trade-off**: Imperative view construction in `Ui` and the sheet classes is more verbose than XML or Jetpack Compose. See [Programmatic Material 3 UI](./02-technical-concepts.md#programmatic-material-3-ui).

```java
// Do: observe detached snapshots from the Application coordinator
app.observe(this);

// Don't: hold live TorrentHandle references inside Activity or sheet state
```

## 6. Isolate Private Storage and Remove Transfers Without Disrupting Siblings

**Why**: `AndroidManifest.xml` disables backups (`allowBackup="false"`), `extraction.xml` excludes all backup domains, and `network_security_config.xml` blocks non-loopback cleartext HTTP. When deleting an active transfer while other transfers are running, `Engine.remove` awaits `session.removeAndAwait(t)` before deleting files instead of closing the whole session.

**Trade-off**: `Engine.remove` falls back to `close()` only if single-handle removal times out or no active siblings remain, and users must export files via `Exporter` to keep them after uninstall. See [Atomic Persistence and Path Confinement](./02-technical-concepts.md#atomic-persistence-and-path-confinement).

```java
// Do: remove only the target handle when sibling transfers are active
if (keepSiblings) {
  if (!session.removeAndAwait(t)) close();
} else {
  close();
}
store.delete(t);

// Don't: delete content/<id>/ while libtorrent disk threads still reference it
```

## 7. Guard Service Lifecycle with Atomic Revision Tokens and Debounced Wakes

**Why**: Asynchronous `worker` tasks can finish after `TransferService` restarts or stops. `Rill.revision` (`AtomicLong`) ensures an outdated `publish()` call never tells a newly connected service to `finishIdle()`. Meanwhile, `Rill.wake()` debounces native alert bursts at 25 milliseconds only when `resolving` is non-empty.

**Trade-off**: Metadata completion waits up to 25 milliseconds before waking `worker`, and steady-state UI updates occur once per second. See [Single-Threaded Coordinator](./02-technical-concepts.md#single-threaded-coordinator).

```java
// Do: verify the AtomicLong revision token before stopping an idle service
if (current != null && token == revision.get()) {
  if (active || exporting != null) current.update(...);
  else { disconnect(current); current.finishIdle(); }
}

// Don't: stop TransferService from an unguarded background callback
```

## 8. Enforce Defense-in-Depth File Security With Explicit User Override

**Why**: Torrents can contain malicious executables, disguised double extensions, bidirectional spoofing characters, or renamed APK/PE/ELF payloads. `FileSecurity` screens filenames before downloading (`assessPath`) and verifies magic bytes after completion (`verifyMagicBytes`), while letting users explicitly override blocks via `allowRiskyFiles` in `FileSelectionSheet`.

**Trade-off**: Automatic deselection forces an extra review step on torrents containing risky files, and power users must confirm before downloading or opening blocked payloads. See [Malware and Suspicious File Shield](./02-technical-concepts.md#malware-and-suspicious-file-shield).

```java
// Do: require explicit user confirmation before setting allowRiskyFiles
if (selectedBlocked > 0 && shieldEnabled) {
  // Show MaterialAlertDialogBuilder before setting chosen.allowRiskyFiles = true
}

// Don't: silently download or open disguised executables
```
