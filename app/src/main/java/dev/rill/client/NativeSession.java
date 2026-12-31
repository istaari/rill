package dev.rill.client;

import static org.libtorrent4j.TorrentFlags.AUTO_MANAGED;
import static org.libtorrent4j.TorrentFlags.DEFAULT_DONT_DOWNLOAD;
import static org.libtorrent4j.TorrentFlags.DISABLE_DHT;
import static org.libtorrent4j.TorrentFlags.DISABLE_LSD;
import static org.libtorrent4j.TorrentFlags.DISABLE_PEX;
import static org.libtorrent4j.TorrentFlags.DUPLICATE_IS_ERROR;
import static org.libtorrent4j.TorrentFlags.PAUSED;
import static org.libtorrent4j.TorrentFlags.SEED_MODE;
import static org.libtorrent4j.TorrentFlags.SEQUENTIAL_DOWNLOAD;
import static org.libtorrent4j.TorrentFlags.STOP_WHEN_READY;
import static org.libtorrent4j.TorrentFlags.UPLOAD_MODE;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.libtorrent4j.AddTorrentParams;
import org.libtorrent4j.FileStorage;
import org.libtorrent4j.InfoHash;
import org.libtorrent4j.Priority;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.Sha256Hash;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.Vectors;
import org.libtorrent4j.swig.add_torrent_params;
import org.libtorrent4j.swig.alert;
import org.libtorrent4j.swig.alert_notify_callback;
import org.libtorrent4j.swig.alert_ptr_vector;
import org.libtorrent4j.swig.byte_vector;
import org.libtorrent4j.swig.dht_bootstrap_alert;
import org.libtorrent4j.swig.error_code;
import org.libtorrent4j.swig.libtorrent;
import org.libtorrent4j.swig.load_torrent_limits;
import org.libtorrent4j.swig.resume_data_flags_t;
import org.libtorrent4j.swig.save_resume_data_alert;
import org.libtorrent4j.swig.save_resume_data_failed_alert;
import org.libtorrent4j.swig.session;
import org.libtorrent4j.swig.session_params;
import org.libtorrent4j.swig.settings_pack;
import org.libtorrent4j.swig.torrent_alert;
import org.libtorrent4j.swig.torrent_flags_t;
import org.libtorrent4j.swig.torrent_handle;
import org.libtorrent4j.swig.torrent_paused_alert;
import org.libtorrent4j.swig.torrent_removed_alert;

/**
 * Native {@code libtorrent4j} session wrapper. All session calls and borrowed alert pointers stay
 * on a single worker.
 */
final class NativeSession implements AutoCloseable {
  private static final int MAX_TRACKERS_PARALLEL = 32;
  private static final int AWAIT_TIMEOUT_MS = 1800;
  private static final int ALERT_WAIT_STEP_MS = 80;
  private static final int DHT_CHECKPOINT_MINUTES = 5;
  private static final int DHT_INITIAL_RETRY_SECONDS = 30;
  private static final int DHT_REPEAT_RETRY_MINUTES = 3;
  private static final int MAGNET_PREFIX_LEN = 8;
  private static final int MAX_MAGNET_LENGTH = 16000;
  private static final int HASH_PREVIEW_LENGTH = 16;

  private final session lib;
  private final Store store;
  private final alert_ptr_vector events = new alert_ptr_vector();
  private final Map<Transfer, TorrentHandle> handles = new LinkedHashMap<>();
  private final Map<Transfer, Integer> pending = new HashMap<>();
  private final Set<Transfer> resolving = ConcurrentHashMap.newKeySet();
  private final alert_notify_callback notifier;
  private final DhtCache dht;
  private final Map<Transfer, Long> retryDht = new HashMap<>();
  private TorrentHandle pausing;
  private boolean removingPending;
  private boolean bootstrapped;
  private long nextDhtSave;
  private boolean parallelTiers;
  private int down = -1;
  private int up = -1;

  /** Creates and starts a native session, restoring cached DHT contacts for non-local runs. */
  NativeSession(Store store, boolean local, Engine.Listener listener) {
    this.store = store;
    SettingsPack cfg = SessionConfig.create(local);
    dht = local ? null : new DhtCache(store.dhtNodes());
    session_params params = new session_params(cfg.swig());
    try {
      if (dht != null) {
        dht.restore(params);
      }
      lib = new session(params);
    } finally {
      params.delete();
    }
    nextDhtSave = System.nanoTime() + TimeUnit.MINUTES.toNanos(DHT_CHECKPOINT_MINUTES);
    // Keep a strong reference to the SWIG director until the native thread has joined.
    notifier =
        new alert_notify_callback() {
          @Override
          public void on_alert() {
            if (!resolving.isEmpty()) {
              listener.wake();
            }
          }
        };
    lib.set_alert_notify_callback(notifier);
    lib.resume();
  }

  /**
   * Enables parallel tracker tier announces unless a transfer is private or exceeds 32 trackers.
   */
  void trackerPolicy(Set<Transfer> wanted) {
    // This switch is session-wide. Preserve normal failover for private and very large lists.
    boolean parallel = true;
    for (Transfer t : wanted) {
      if (t.privateTorrent || t.trackers > MAX_TRACKERS_PARALLEL) {
        parallel = false;
        break;
      }
    }
    if (parallelTiers == parallel) {
      return;
    }
    lib.apply_settings(
        new SettingsPack()
            .setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), parallel)
            .swig());
    parallelTiers = parallel;
  }

  /** Periodically persists DHT routing contacts to disk. */
  void checkpointDht() {
    if (dht == null || System.nanoTime() - nextDhtSave < 0) {
      return;
    }
    dht.checkpoint(lib);
    nextDhtSave = System.nanoTime() + TimeUnit.MINUTES.toNanos(DHT_CHECKPOINT_MINUTES);
  }

  /** Triggers a periodic DHT announce for peerless, non-private, incomplete transfers. */
  // A magnet can start before the DHT is up. Retry only while no peers are connected.
  void lookForPeers(Transfer t, TorrentHandle h) {
    if (dht == null || t.privateTorrent || t.complete || t.peers > 0) {
      retryDht.remove(t);
      return;
    }
    long now = System.nanoTime();
    Long due = retryDht.get(t);
    if (due == null) {
      retryDht.put(t, now + TimeUnit.SECONDS.toNanos(DHT_INITIAL_RETRY_SECONDS));
    } else if (now - due >= 0 && lib.is_dht_running()) {
      h.forceDHTAnnounce();
      retryDht.put(t, now + TimeUnit.MINUTES.toNanos(DHT_REPEAT_RETRY_MINUTES));
    }
  }

  /** Marks {@code t} as having completed initial metadata resolution. */
  void metadataReady(Transfer t) {
    resolving.remove(t);
  }

  /** Applies download and upload rate limits in bytes per second ({@code 0} = unlimited). */
  void limits(int download, int upload) {
    if (download == down && upload == up) {
      return;
    }
    lib.apply_settings(
        new SettingsPack().downloadRateLimit(download).uploadRateLimit(upload).swig());
    down = download;
    up = upload;
  }

  private static void identify(Transfer t, InfoHash h) throws IOException {
    String a = h.hasV1() ? h.getV1().toHex() : "";
    String b = h.hasV2() ? new Sha256Hash(h.swig().getV2()).toHex() : "";
    if (a.isEmpty() && b.isEmpty()) {
      throw new IOException("Missing torrent hash.");
    }
    if (!t.hash().isEmpty()
        && !(!a.isEmpty() && a.equals(t.v1))
        && !(!b.isEmpty() && b.equals(t.v2))) {
      throw new IOException("Metadata belongs to another torrent.");
    }
    if (!a.isEmpty()) {
      t.v1 = a;
    }
    if (!b.isEmpty()) {
      t.v2 = b;
    }
  }

  /** Parses and validates a magnet URI into a draft {@link Transfer}. */
  static Transfer magnet(String text) throws IOException {
    String link = text.trim();
    if (!link.regionMatches(true, 0, "magnet:?", 0, MAGNET_PREFIX_LEN)
        || link.length() > MAX_MAGNET_LENGTH
        || link.indexOf('\0') >= 0
        || link.contains("\n")
        || link.contains("\r")) {
      throw new IOException("Paste a valid magnet link.");
    }
    Transfer t = new Transfer();
    t.magnet = "magnet:?" + link.substring(MAGNET_PREFIX_LEN);
    AddTorrentParams p = AddTorrentParams.parseMagnetUri(t.magnet);
    identify(t, p.getInfoHashes());
    t.title = Transfer.clean(p.getName());
    if (t.title.isEmpty()) {
      t.title = t.hash().substring(0, Math.min(HASH_PREVIEW_LENGTH, t.hash().length())) + "…";
    }
    t.trackers = p.getTrackers().size();
    return t;
  }

  private static AddTorrentParams load(File file) throws IOException {
    error_code ec = new error_code();
    load_torrent_limits bounds = new load_torrent_limits();
    bounds.setMax_buffer_size(Transfer.MAX_BYTES);
    add_torrent_params raw = libtorrent.load_torrent_file(file.getPath(), ec, bounds);
    if (ec.value() != 0) {
      throw new IOException("Cannot read torrent. " + ec.message());
    }
    AddTorrentParams p = new AddTorrentParams(raw);
    if (p.getTorrentInfo() == null) {
      throw new IOException("Missing metadata.");
    }
    return p;
  }

  /** Reads a {@code .torrent} file and returns a populated draft {@link Transfer}. */
  static Transfer inspect(File file) throws IOException {
    AddTorrentParams p = load(file);
    Transfer t = new Transfer();
    t.trackers = p.getTrackers().size();
    catalog(t, p.getTorrentInfo(), true, true);
    return t;
  }

  /**
   * Populates {@code t} from {@code info}, validating paths, sizes, and file security.
   *
   * @param t target transfer to populate
   * @param info parsed torrent metadata
   * @param blockRisky whether to filter out blocked files unless explicitly allowed
   * @param allowEmptySelection if {@code true}, permits an empty selection when all files are
   *     blocked
   * @throws IOException if metadata is invalid, contains unsafe paths, or has no selectable files
   */
  static void catalog(Transfer t, TorrentInfo info, boolean blockRisky, boolean allowEmptySelection)
      throws IOException {
    if (info == null || !info.isValid()) {
      throw new IOException("Invalid metadata.");
    }
    identify(t, info.infoHashes());
    FileStorage fs = info.files();
    int n = fs.numFiles();
    if (n < 1 || n > Transfer.MAX_FILES) {
      throw new IOException("Unsupported file count (" + n + ").");
    }
    List<Transfer.Part> parts = new ArrayList<>();
    BitSet safe = new BitSet();
    BitSet all = new BitSet();
    for (int i = 0; i < n; i++) {
      if (fs.padFileAt(i)) {
        continue;
      }
      if (fs.fileAbsolutePath(i) || fs.fileFlags(i).and_(FileStorage.FLAG_SYMLINK).non_zero()) {
        throw new IOException("Absolute paths and symbolic links are unsupported.");
      }
      String path = fs.filePath(i);
      Store.validate(path);
      long size = fs.fileSize(i);
      if (size < 0) {
        throw new IOException("Invalid file size.");
      }
      Transfer.Part part = new Transfer.Part(i, path, size);
      parts.add(part);
      all.set(i);
      if (!part.security.isBlocked()) {
        safe.set(i);
      }
    }
    t.title = Transfer.clean(info.name());
    if (t.title.isEmpty()) {
      t.title = t.hash();
    }
    t.privateTorrent = info.isPrivate();
    t.parts = Collections.unmodifiableList(parts);
    t.count = n;
    if (!t.selected.isEmpty()) {
      t.select(t.selected);
      return;
    }
    boolean filterBlocked = blockRisky && !t.allowRiskyFiles;
    if (filterBlocked && t.hasRiskyFiles()) {
      t.choose = true;
    }
    BitSet initial = filterBlocked ? safe : all;
    if (initial.isEmpty() && allowEmptySelection) {
      t.selected = new BitSet();
      t.total = 0;
      return;
    }
    if (initial.isEmpty()) {
      throw new IOException("Blocked: this torrent contains only potentially unsafe files.");
    }
    t.select(initial);
  }

  private AddTorrentParams parameters(Transfer t) throws IOException {
    File resume = store.resume(t);
    if (resume.isFile()) {
      try (InputStream in = new FileInputStream(resume)) {
        error_code ec = new error_code();
        byte_vector data = Vectors.bytes2byte_vector(Store.bounded(in, Transfer.MAX_BYTES * 2));
        add_torrent_params raw;
        try {
          raw = libtorrent.read_resume_data_ex(data, ec);
        } finally {
          data.delete();
        }
        if (ec.value() == 0) {
          AddTorrentParams p = new AddTorrentParams(raw);
          Transfer identity = new Transfer();
          identify(identity, p.getInfoHashes());
          if (identity.matches(t)) {
            if (p.getTorrentInfo() != null) {
              return p;
            }
            if (!t.magnet.isEmpty() && !t.privateTorrent) {
              // An interrupted metadata fetch may already have useful peer addresses.
              AddTorrentParams magnet = AddTorrentParams.parseMagnetUri(t.magnet);
              magnet.swig().getPeers().addAll(p.swig().getPeers());
              magnet.swig().setBanned_peers(p.swig().getBanned_peers());
              return magnet;
            }
          }
        }
      } catch (IOException | RuntimeException ignored) {
        // Reopen the original and let libtorrent verify existing pieces.
      }
    }
    return t.magnet.isEmpty() ? load(store.input(t)) : AddTorrentParams.parseMagnetUri(t.magnet);
  }

  /** Builds the per-file priority array matching {@code t.selected}. */
  static Priority[] priorities(Transfer t) {
    Priority[] a = Priority.array(Priority.IGNORE, t.count);
    for (Transfer.Part p : t.parts) {
      if (t.selected.get(p.index)) {
        a[p.index] = Priority.DEFAULT;
      }
    }
    return a;
  }

  /** Attaches {@code t} to the native session using resume data or original metadata. */
  TorrentHandle attach(Transfer t) throws IOException {
    AddTorrentParams p = parameters(t);
    Files.createDirectories(store.data(t).toPath());
    p.setSavePath(store.data(t).getAbsolutePath());
    boolean info = p.getTorrentInfo() != null;
    torrent_flags_t clear =
        PAUSED
            .or_(AUTO_MANAGED)
            .or_(SEED_MODE)
            .or_(UPLOAD_MODE)
            .or_(SEQUENTIAL_DOWNLOAD)
            .or_(STOP_WHEN_READY)
            .or_(DEFAULT_DONT_DOWNLOAD);
    torrent_flags_t flags = p.getFlags().and_(clear.inv()).or_(DUPLICATE_IS_ERROR);
    if (t.sequential) {
      flags = flags.or_(SEQUENTIAL_DOWNLOAD);
    }
    if (t.privateTorrent) {
      flags = flags.or_(DISABLE_DHT).or_(DISABLE_PEX).or_(DISABLE_LSD);
    }
    // Upload mode permits metadata exchange but holds payload requests until validation.
    if (!info) {
      flags = flags.or_(UPLOAD_MODE);
    } else if (!t.parts.isEmpty()) {
      p.filePriorities(priorities(t));
    }
    p.setFlags(flags);
    error_code ec = new error_code();
    torrent_handle raw = lib.add_torrent(p.swig(), ec);
    if (ec.value() != 0 || !raw.is_valid()) {
      throw new IOException(ec.value() != 0 ? ec.message() : "Could not start.");
    }
    TorrentHandle h = new TorrentHandle(raw);
    handles.put(t, h);
    if (!info) {
      // The callback fires only when the alert queue changes from empty to nonempty.
      // Drain any startup alerts now. The caller checks for already available metadata next.
      resolving.add(t);
      drain();
    }
    if (t.verify && info) {
      h.forceRecheck();
    }
    return h;
  }

  /** Returns the active native handle for {@code t}, or {@code null} if detached. */
  TorrentHandle handle(Transfer t) {
    return handles.get(t);
  }

  /** Returns a snapshot of transfers currently attached to the native session. */
  Set<Transfer> attached() {
    return new LinkedHashSet<>(handles.keySet());
  }

  /**
   * Requests an asynchronous resume-data snapshot for {@code t}, optionally flushing disk cache.
   */
  void save(Transfer t, boolean flush) {
    TorrentHandle h = handle(t);
    if (h == null || !h.isValid() || (!flush && pending.containsKey(t))) {
      return;
    }
    resume_data_flags_t flags = TorrentHandle.SAVE_INFO_DICT;
    if (flush) {
      flags = flags.or_(TorrentHandle.FLUSH_DISK_CACHE);
    }
    h.saveResumeData(flags);
    pending.put(t, pending.getOrDefault(t, 0) + 1);
  }

  /**
   * Drains pending native alerts and writes completed resume-data buffers to disk. Consume borrowed
   * pointers before the next call to {@code pop_alerts}.
   */
  void drain() throws IOException {
    lib.pop_alerts(events);
    for (alert a : events) {
      if (pausing != null
          && a.type() == torrent_paused_alert.alert_type
          && pausing.swig().eq(alert.cast_to_torrent_paused_alert(a).getHandle())) {
        pausing = null;
      }
      if (removingPending && a.type() == torrent_removed_alert.alert_type) {
        removingPending = false;
      }
      if (!bootstrapped && a.type() == dht_bootstrap_alert.alert_type) {
        bootstrapped = true;
        long now = System.nanoTime();
        retryDht.replaceAll((t, due) -> now);
      }
      boolean ok = a.type() == save_resume_data_alert.alert_type;
      if (!ok && a.type() != save_resume_data_failed_alert.alert_type) {
        continue;
      }
      torrent_alert event =
          ok
              ? alert.cast_to_save_resume_data_alert(a)
              : alert.cast_to_save_resume_data_failed_alert(a);
      for (Transfer t : new ArrayList<>(pending.keySet())) {
        TorrentHandle h = handle(t);
        if (h == null || !h.swig().eq(event.getHandle())) {
          continue;
        }
        int left = pending.get(t) - 1;
        if (left == 0) {
          pending.remove(t);
        } else {
          pending.put(t, left);
        }
        if (ok) {
          byte_vector buf =
              libtorrent.write_resume_data_buf_ex(((save_resume_data_alert) event).getParams());
          try {
            Store.put(store.resume(t), Vectors.byte_vector2bytes(buf));
          } finally {
            buf.delete();
          }
        }
        break;
      }
    }
  }

  private void await(Transfer item) throws IOException {
    long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(AWAIT_TIMEOUT_MS);
    while ((pausing != null
            || removingPending
            || (item == null ? !pending.isEmpty() : pending.containsKey(item)))
        && System.nanoTime() < until) {
      lib.wait_for_alert_ms(ALERT_WAIT_STEP_MS);
      drain();
    }
  }

  /** Pauses, flushes resume data, and removes {@code t} from the native session. */
  void detach(Transfer t) throws IOException {
    TorrentHandle h = handle(t);
    if (h == null) {
      return;
    }
    try {
      if (h.isValid()) {
        // The last pieces can finish before the disk queue drains. Wait for the pause
        // acknowledgement before taking the final snapshot of a completed download.
        if (t.complete) {
          pausing = h;
        }
        h.pause();
        if (pausing != null) {
          await(t);
        }
        pausing = null;
        save(t, true);
        await(t);
      }
    } finally {
      pausing = null;
      if (h.isValid()) {
        lib.remove_torrent(h.swig());
      }
      pending.remove(t);
      handles.remove(t);
      retryDht.remove(t);
      resolving.remove(t);
    }
  }

  /** Pauses, removes {@code t} from the native session, and awaits removal confirmation. */
  boolean removeAndAwait(Transfer t) throws IOException {
    TorrentHandle h = handle(t);
    if (h == null) {
      return true;
    }
    try {
      if (h.isValid()) {
        pausing = h;
        h.pause();
        await(t);
        pausing = null;
        removingPending = true;
        lib.remove_torrent(h.swig());
        await(t);
      }
      return !removingPending;
    } finally {
      pausing = null;
      removingPending = false;
      pending.remove(t);
      handles.remove(t);
      retryDht.remove(t);
      resolving.remove(t);
    }
  }

  /** Pauses the session, saves resume data and DHT state, and frees native resources. */
  @Override
  public void close() throws IOException {
    try {
      lib.pause();
      for (Transfer t : handles.keySet()) {
        save(t, true);
      }
      await(null);
      if (dht != null) {
        dht.checkpoint(lib);
      }
    } finally {
      resolving.clear();
      handles.clear();
      pending.clear();
      events.delete();
      lib.delete();
      notifier.delete();
    }
  }
}
