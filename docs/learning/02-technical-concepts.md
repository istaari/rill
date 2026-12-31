# Core Technical Concepts

Rill enforces thread safety, download performance, and file security through nine tightly coupled mechanisms. This file explains each mechanism once, grounded in the exact classes and constants that implement it.

![Rill Concept Map](./diagrams/concept-map.svg)

## Concept Summary

| Concept | Primary Symbols | Core Mechanism |
| --- | --- | --- |
| Single-Threaded Coordinator | `Rill.worker`, `Rill.wake`, `Rill.revision` | Serializes `Engine` access and reacts to `NetworkCallback` |
| Detached Snapshot State | `Transfer.copy`, `Engine.snapshots` | Isolates UI reads from worker mutations via defensive copies |
| Tick Scheduler | `Engine.tick`, `Engine.poll`, `Engine.slots` | Caps active downloads while letting completed transfers seed |
| JNI and Session Tuning | `SessionConfig`, `NativeSession`, `UPLOAD_MODE` | Configures throughput buffers and drains SWIG alert pointers |
| Malware and File Shield | `FileSecurity`, `assessPath`, `verifyMagicBytes` | Screens filenames pre-download and magic bytes post-download |
| Atomic Persistence | `Store.atomic`, `Store.validate`, `Store.ready` | Uses temp-file `fsync` moves and canonical path confinement |
| DHT and Peer Controls | `DhtCache`, `trackerPolicy`, `lookForPeers` | Strips node IDs and switches tracker tiers dynamically |
| Service and Network Gate | `TransferService`, `Rill.cycle`, `Exporter.copy` | Renews wake/Wi-Fi locks and streams SAF exports |
| Programmatic Material 3 UI | `Ui`, `MainActivity`, `TransferAdapter`, sheets | Builds Material 3 views in Java with edge-to-edge and predictive back |

## Single-Threaded Coordinator

`Rill` owns three executors: a single-threaded `worker` scheduler, a single-threaded `io` executor, and the main thread handler. Only the worker thread touches `Engine`, `NativeSession`, and `Store` mutations. Every UI action calls `Rill.command`, which increments an `AtomicLong` `revision` token to discard stale updates.

Native metadata alerts fire on a `libtorrent` thread and invoke `Rill.wake()`. As shown in `app/src/main/java/dev/rill/client/Rill.java`, `wake()` coalesces alert bursts into a 25-millisecond scheduled tick:

```java
public void wake() {
  if (!wakePosted.compareAndSet(false, true)) return;
  worker.schedule(() -> {
    wakePosted.set(false);
    if (running()) cycle(revision.get());
  }, WAKE_COALESCE_MS, TimeUnit.MILLISECONDS);
}
```

## Detached Snapshot State Model

`Transfer` holds mutable state owned exclusively by the worker thread. Each `Transfer.Part` caches its pre-download `FileSecurity.Assessment`. Before posting updates to the main thread, `Engine.snapshots()` builds a reversed list of `Transfer.copy()` objects with cloned `BitSet` selections and `contentBlocked` sets.

- **Hybrid hashes**: `Transfer` stores both SHA-1 and SHA-256 hex hashes, and `matches()` detects duplicates on either.
- **Padding exclusion**: `NativeSession.catalog` skips `fs.padFileAt(i)` entries so padding indices never enter `Transfer.parts`.
- **Progress boundary**: `Transfer.percent()` caps progress at 99 until `complete` becomes `true`.

## Tick Scheduler and Transfer Lifecycle

`Rill` runs `Engine.tick` every second via its ticker while `TransferService` is active. If a network block exists or `hasWork()` is false, `Engine` closes `NativeSession` and marks active transfers idle.

When unblocked, `Engine.tick` opens `NativeSession`, drains alerts, and admits up to `slots` incomplete transfers (default 3, range 1–10). Completed transfers (`t.complete`) bypass the `slots` cap so seeding continues when `seed` is enabled. Every 30 seconds, `Engine` checkpoints DHT contacts, `.resume` data, and `.job` files. When `Engine.inspecting` matches a transfer ID, `Engine.poll` fetches per-file progress via `h.fileProgress()`. When `Engine.remove` deletes one transfer while sibling transfers remain active, it calls `session.removeAndAwait(t)` instead of closing the entire session.

| State Condition | `Transfer.status()` | Next Transition |
| --- | --- | --- |
| `!error.isEmpty()` | `Error` | User taps retry or removes transfer |
| `choose && !parts.isEmpty()` | `Choose files` | `Engine.choose` applies `BitSet` and starts |
| `!active && !complete` | `Paused` | `Engine.run(t, true)` queues transfer |
| `active && !hasMetadata()` | `Getting metadata` | `catalog()` runs once metadata arrives |
| `active && CHECKING_*` | `Checking` | Transitions to download or seeding |
| `active && peers == 0` | `Finding peers` | Switches to `Downloading` when peers connect |
| `active && peers > 0` | `Downloading` | Completes or pauses |
| `complete && active` | `Seeding` | Continues until paused or stopped |
| `complete && !active` | `Complete` | Ready for `Exporter.copy` or `FileProvider` |

## JNI Bridge, Session Tuning, and SWIG Memory Hygiene

`SessionConfig.create` configures `libtorrent` via `SettingsPack` with mobile-tuned throughput settings: 240 connections, 2000 max peers, `torrent_connect_boost` of 60, and `connection_speed` of 60. It sets a 1500 ms Micro Transport Protocol (uTP) connect timeout, 2 MiB receive socket buffer, 512 KiB send socket buffer, and 1000-request outbound queue. Disk I/O adapts to heap size (16 MiB disk queue on 256 MiB+ heaps, 8 MiB otherwise) with 2–4 `aio_threads` and 1–2 `hashing_threads`. It prefers TCP in mixed mode, enables opportunistic peer encryption (`pe_enabled`, `pe_both`, `prefer_rc4`), caps metadata at 12 MiB, enables Server-Side Request Forgery (SSRF) mitigation, and disables UPnP, NAT-PMP, LSD, and the native IP notifier.

As shown in `app/src/main/java/dev/rill/client/NativeSession.java`, `attach()` sets `UPLOAD_MODE` until metadata is validated:

```java
if (t.sequential) flags = flags.or_(SEQUENTIAL_DOWNLOAD);
if (t.privateTorrent) flags = flags.or_(DISABLE_DHT).or_(DISABLE_PEX).or_(DISABLE_LSD);
// Upload mode permits metadata exchange but holds payload requests until validation.
if (!info) flags = flags.or_(UPLOAD_MODE);
else if (!t.parts.isEmpty()) p.filePriorities(priorities(t));
p.setFlags(flags);
```

SWIG wrapper objects such as `session_params`, `byte_vector`, and `session` allocate native C++ memory. `NativeSession` calls `.delete()` on native buffers in `finally` blocks and keeps a strong reference to `notifier`. All borrowed pointers in `alert_ptr_vector` are consumed inside `drain()` before the next `pop_alerts()` call. On `detach()`, Rill pauses the handle, awaits `torrent_paused_alert` when complete, and flushes disk cache before saving resume data.

## Malware and Suspicious File Shield

`FileSecurity` runs pure-Java security checks before downloads start and before completed files are opened or exported. Pre-download checks run inside `FileSecurity.assessPath(String path)` during `Transfer.Part` construction:

- **Dangerous executables**: Flags installers, scripts, and binaries (such as `.apk`, `.exe`, `.bat`, `.ps1`, `.sh`, `.so`) as `Risk.BLOCKED`.
- **Disguised double extensions**: Detects decoy extensions followed by executables (such as `movie.mp4.exe` or `manual.pdf.apk`).
- **Unicode spoofing**: Rejects bidirectional override characters and zero-width characters (`BIDI_SPOOF`).
- **Suspicious formats**: Marks macro documents, disk images, and HTML shortcuts (`.docm`, `.iso`, `.html`) as `Risk.SUSPICIOUS`.

When `malwareShield` is enabled and `!t.allowRiskyFiles`, `NativeSession.catalog` deselects blocked files and forces `t.choose = true` so the user must review them in `FileSelectionSheet`. After completion, `Engine.scanCompletedFiles` and `Store.ready` call `FileSecurity.verifyMagicBytes`, blocking disguised PE, ELF, Mach-O, DEX, LNK, shebang script, and renamed APK payloads:

```java
if (!t.allowRiskyFiles) {
  FileSecurity.Assessment check = FileSecurity.verifyMagicBytes(file, p.path);
  if (check.isBlocked()) {
    throw new IOException(check.reason());
  }
}
```

## Atomic Persistence and Path Confinement

`Store` manages transfer state under two private directories: `queue/` and `content/<id>/`. The queue directory holds `.job`, `.torrent`, and `.resume` files alongside `dht.nodes`. `Store.save` writes version 1 binary `.job` records, and `Store.load` isolates corrupt records with warnings without dropping healthy transfers.

As shown in `app/src/main/java/dev/rill/client/Store.java`, `atomic()` guarantees crash-safe file writes:

```java
try (FileOutputStream f = new FileOutputStream(temp);
    DataOutputStream out = new DataOutputStream(new BufferedOutputStream(f))) {
  writer.write(out);
  out.flush();
  f.getFD().sync();
}
Files.move(temp.toPath(), file.toPath(),
    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
```

To prevent traversal attacks, `Store.validate` rejects empty names, backslashes, null bytes, leading slashes, `.` or `..` segments, and paths deeper than 128 folders. `Store.ready` verifies completion, selection, exact byte length, canonical path containment inside `content/<id>/`, absence of symbolic links on any ancestor path, and `FileSecurity.verifyMagicBytes`. `Store.bounded` caps metadata reads at `Transfer.MAX_BYTES` (12 MiB).

## DHT Cache and Peer Discovery Controls

`DhtCache` persists `dht.nodes` (max 256 KiB, max age 3 days) to speed up Distributed Hash Table (DHT) bootstrapping. As shown in `app/src/main/java/dev/rill/client/DhtCache.java`, `restore()` clears node IDs (`nids`) so each session generates a fresh identity:

```java
session_params saved = new SessionParams(Store.bounded(in, MAX_BYTES)).swig();
try {
  dht_state state = saved.getDht_state();
  state.getNids().clear();
  target.setDht_state(state);
} finally {
  saved.delete();
}
```

- **Tracker tier policy**: `NativeSession.trackerPolicy` enables `announce_to_all_tiers` only when all active transfers are public and have at most 32 trackers.
- **DHT retry backoff**: `lookForPeers` calls `forceDHTAnnounce()` after 30 seconds with zero peers, then every 3 minutes, or immediately on `dht_bootstrap_alert`.
- **Private torrents**: `attach()` disables DHT, Peer Exchange (PEX), and LSD, and skips `forceDHTAnnounce()` and cached peer merging.

## Foreground Service, Network Gate, and Export

`TransferService` runs as a data-sync foreground service with `stopWithTask="false"`. It acquires a 10-minute `PARTIAL_WAKE_LOCK` (renewed every 8 minutes while active) and a `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY` on API 29+) while on Wi-Fi. It throttles notification updates to once every 2 seconds and stops itself via `onTimeout()` if Android ends its data-sync quota.

In `Rill`, `registerNetworkMonitor()` registers a `ConnectivityManager.NetworkCallback` to trigger immediate `worker` ticks on network transitions alongside the 1-second ticker. Whenever the active network changes, `Rill.cycle` closes `Engine` so `libtorrent` rebinds fresh sockets on the next tick. `network_security_config.xml` blocks cleartext HTTP outside `127.0.0.1` and `localhost`.

`Exporter.copy` streams completed files on `io` in 128 KiB chunks into user-chosen Storage Access Framework (SAF) folders. If copying fails or is cancelled, `Exporter` deletes the partial document via `DocumentsContract.deleteDocument`. In-app file opening uses `FileProvider` scoped strictly to `content/` via `app/src/main/res/xml/paths.xml`.

## Programmatic Material 3 UI

Rill builds its entire Material 3 interface in Java without layout XML files across `Ui`, `Panels`, `MainActivity`, `TransferAdapter`, and four modular modal bottom sheets. `Ui` enables `EdgeToEdge.enable(this)` on `AppCompatActivity`, applies system-bar/cutout/IME window insets, supplies Material 3 components (`MaterialButton`, `MaterialSwitch`, `TextInputLayout`, `LinearProgressIndicator`, `BottomSheetDialog` with `BottomSheetDragHandleView`), and draws `Trace` 45-sample cubic Bezier rate sparklines.

`MainActivity` implements `Rill.Observer`, handles view and send intents, registers an `OnBackPressedCallback` for predictive back when search is open, renders filter `Chip` counts (`All`, `Active`, `Paused`, `Done`), and drives a `RecyclerView` with `TransferAdapter` (`ListAdapter` and `DiffUtil`). `Panels` coordinates Activity Result launchers and delegates modal UIs to `AddTorrentSheet`, `FileSelectionSheet`, `TransferDetailSheet`, and `SettingsSheet`.
