package dev.rill.client;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.libtorrent4j.TorrentFlags;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentStatus;

/** Serialized transfer coordinator. No Android dependencies. */
final class Engine implements AutoCloseable {
  /** Coordinator callbacks for user messages, completion notices, and alert wake-ups. */
  interface Listener {
    /** Delivers a status or error message to the UI. */
    void message(String text);

    /** Notifies the host that {@code t} has finished downloading. */
    void finished(Transfer t);

    /**
     * Wakes the coordinator when native alerts arrive. Called on the libtorrent thread; schedule
     * work without calling back into the session.
     */
    default void wake() {}
  }

  private static final int DEFAULT_SLOTS = 3;
  private static final int CHECKPOINT_INTERVAL_SECONDS = 30;

  final Map<String, Transfer> jobs = new LinkedHashMap<>();
  private final Store store;
  private final Listener listener;
  private final boolean local;
  private NativeSession session;
  private long nextSave;
  int slots = DEFAULT_SLOTS;
  int downLimit;
  int upLimit;
  boolean seed;
  boolean malwareShield = true;
  String inspecting;

  /** Loads persisted transfers from {@code store} and reports any unreadable job warnings. */
  Engine(Store store, Listener listener, boolean local) throws IOException {
    this.store = store;
    this.listener = listener;
    this.local = local;
    List<String> warnings = new ArrayList<>();
    for (Transfer t : store.load(warnings)) {
      jobs.put(t.id, t);
    }
    for (String s : warnings) {
      listener.message(s);
    }
  }

  /** Rejects {@code item} if a transfer with the same v1 or v2 info hash already exists. */
  void check(Transfer item) throws IOException {
    for (Transfer t : jobs.values()) {
      if (t != item && item.matches(t)) {
        throw new IOException("Already added. " + t.title);
      }
    }
  }

  /**
   * Persists and activates a new transfer from {@code draft} and optional {@code .torrent} bytes.
   */
  void add(Transfer draft, byte[] metadata) throws IOException {
    check(draft);
    Transfer t = draft.copy();
    if (t.magnet.isEmpty()) {
      if (metadata == null || metadata.length > Transfer.MAX_BYTES) {
        throw new IOException("Invalid torrent.");
      }
      Store.put(store.input(t), metadata);
    }
    t.active = true;
    t.added = System.currentTimeMillis();
    store.save(t);
    jobs.put(t.id, t);
  }

  /** Returns the transfer for {@code id}, or throws if it has been removed. */
  Transfer require(String id) throws IOException {
    Transfer t = jobs.get(id);
    if (t == null) {
      throw new IOException("Transfer no longer available.");
    }
    return t;
  }

  /** Marks {@code t} as active or paused and persists its state. */
  void run(Transfer t, boolean start) throws IOException {
    if (start && t.waiting()) {
      throw new IOException("Choose files first.");
    }
    t.active = start;
    t.error = "";
    t.idle("Queued");
    store.save(t);
  }

  /** Starts or pauses all eligible transfers in the queue. */
  void all(boolean start) throws IOException {
    for (Transfer t : jobs.values()) {
      if (start && (t.waiting() || t.complete || !t.error.isEmpty())) {
        continue;
      }
      if (t.active != start) {
        run(t, start);
      }
    }
  }

  /** Detaches {@code t} and restarts it with a full piece recheck. */
  void recheck(Transfer t) throws IOException {
    detach(t);
    t.verify = true;
    t.complete = false;
    t.done = 0;
    t.progress = null;
    t.contentBlocked.clear();
    run(t, true);
  }

  /**
   * Applies a file selection and sequential flag to {@code t}, preserving {@code allowRiskyFiles}.
   */
  void choose(Transfer t, BitSet selected, boolean sequential) throws IOException {
    choose(t, selected, sequential, t.allowRiskyFiles);
  }

  /** Applies a file selection, sequential mode, and risky-file override, then starts {@code t}. */
  void choose(Transfer t, BitSet selected, boolean sequential, boolean allowRiskyFiles)
      throws IOException {
    t.copy().select(selected);
    detach(t);
    t.allowRiskyFiles = allowRiskyFiles;
    t.select(selected);
    t.choose = false;
    t.sequential = sequential;
    t.progress = null;
    run(t, true);
  }

  /** Forces an immediate tracker and (for public torrents) DHT reannounce for {@code t}. */
  void reannounce(Transfer t) throws IOException {
    TorrentHandle h = handle(t);
    if (h == null || !h.isValid()) {
      throw new IOException("Start the transfer first.");
    }
    h.forceReannounce();
    if (!t.privateTorrent) {
      h.forceDHTAnnounce();
    }
    listener.message("Requested fresh peers.");
  }

  /** Detaches {@code t} and deletes its metadata, resume state, and downloaded files. */
  void remove(Transfer t) throws IOException {
    boolean keepSiblings = false;
    if (session != null) {
      for (Transfer other : session.attached()) {
        if (other != t && other.active) {
          keepSiblings = true;
          break;
        }
      }
    }
    if (keepSiblings) {
      if (!session.removeAndAwait(t)) {
        close();
      }
    } else {
      close();
    }
    store.delete(t);
    jobs.remove(t.id);
  }

  /** Returns {@code true} if at least one transfer is currently active. */
  boolean hasWork() {
    for (Transfer t : jobs.values()) {
      if (t.active) {
        return true;
      }
    }
    return false;
  }

  /** Returns an unmodifiable, newest-first list of detached {@link Transfer} snapshots. */
  List<Transfer> snapshots() {
    List<Transfer> list = new ArrayList<>();
    for (Transfer t : jobs.values()) {
      list.add(t.copy());
    }
    Collections.reverse(list);
    return Collections.unmodifiableList(list);
  }

  /** Returns the native {@link TorrentHandle} for {@code t}, or {@code null}. */
  TorrentHandle handle(Transfer t) {
    return session == null ? null : session.handle(t);
  }

  /** Detaches {@code t} from the active native session, if one is running. */
  void detach(Transfer t) throws IOException {
    if (session != null) {
      session.detach(t);
    }
  }

  /** Marks {@code t} as failed with a sanitized error message and persists the state. */
  void fail(Transfer t, Throwable error) {
    t.active = false;
    t.idle("Error");
    t.error = Transfer.clean(error.getMessage());
    if (t.error.isEmpty()) {
      t.error = "Transfer interrupted. Tap retry.";
    }
    try {
      store.save(t);
    } catch (IOException e) {
      listener.message("Cannot save progress. Check free space.");
    }
  }

  /**
   * Advances active transfers, enforces slot and rate limits, and checkpoints state. A non-null
   * {@code blocked} reason prevents all native network sessions.
   */
  void tick(String blocked) throws IOException {
    if (blocked != null || !hasWork()) {
      close();
      for (Transfer t : jobs.values()) {
        if (t.active) {
          t.idle(blocked);
        }
      }
      return;
    }
    if (session == null) {
      session = new NativeSession(store, local, listener);
      nextSave = System.nanoTime() + TimeUnit.SECONDS.toNanos(CHECKPOINT_INTERVAL_SECONDS);
    }
    session.limits(downLimit, upLimit);
    session.drain();
    Set<Transfer> wanted = new LinkedHashSet<>();
    int free = slots;
    for (Transfer t : jobs.values()) {
      if (t.active) {
        if (t.complete || free-- > 0) {
          wanted.add(t);
        } else {
          t.idle("Queued");
        }
      }
    }
    for (Transfer t : session.attached()) {
      if (!wanted.contains(t)) {
        detach(t);
      }
    }
    session.trackerPolicy(wanted);
    boolean checkpoint = System.nanoTime() >= nextSave;
    if (checkpoint) {
      nextSave = System.nanoTime() + TimeUnit.SECONDS.toNanos(CHECKPOINT_INTERVAL_SECONDS);
      session.checkpointDht();
    }
    for (Transfer t : wanted) {
      try {
        TorrentHandle h = handle(t);
        if (h == null) {
          h = session.attach(t);
        }
        long prevDone = t.done;
        long prevUploaded = t.uploaded;
        boolean prevComplete = t.complete;
        boolean prevActive = t.active;
        poll(t, h);
        if (!t.active) {
          detach(t);
        } else if (checkpoint
            && (prevDone != t.done
                || prevUploaded != t.uploaded
                || prevComplete != t.complete
                || prevActive != t.active)) {
          session.save(t, false);
          store.save(t);
        }
      } catch (IOException | RuntimeException e) {
        fail(t, e);
        if (handle(t) != null) {
          detach(t);
        }
      }
    }
    if (!hasWork()) {
      close();
    }
  }

  private void poll(Transfer t, TorrentHandle h) throws IOException {
    if (!h.isValid()) {
      throw new IOException("Invalid native handle.");
    }
    TorrentStatus s = h.status(false);
    if (s.errorCode().isError()) {
      throw new IOException(s.errorCode().getMessage());
    }
    t.down = s.downloadPayloadRate();
    t.up = s.uploadPayloadRate();
    t.peers = s.numPeers();
    t.seeds = s.numSeeds();
    t.uploaded = Math.max(t.uploaded, s.allTimeUpload());
    if (!s.hasMetadata()) {
      session.lookForPeers(t, h);
      t.phase = "Getting metadata";
      return;
    }
    if (t.parts.isEmpty() || s.flags().and_(TorrentFlags.UPLOAD_MODE).non_zero()) {
      session.metadataReady(t);
      NativeSession.catalog(t, h.torrentFile(), malwareShield, false);
      check(t);
      t.trackers = h.trackers().size();
      h.prioritizeFiles(NativeSession.priorities(t));
      session.save(t, false);
      if (t.choose) {
        run(t, false);
        String notice =
            t.hasRiskyFiles()
                ? "Review flagged files for " + t.title
                : "Choose files for " + t.title;
        listener.message(notice);
        return;
      }
      h.unsetFlags(TorrentFlags.UPLOAD_MODE);
      if (t.verify) {
        h.forceRecheck();
      }
      t.phase = "Starting";
      store.save(t);
      return;
    }
    if (s.state() == TorrentStatus.State.CHECKING_FILES
        || s.state() == TorrentStatus.State.CHECKING_RESUME_DATA) {
      t.phase = "Checking";
      return;
    }
    if (t.verify) {
      t.verify = false;
      store.save(t);
    }
    t.progress = t.id.equals(inspecting) ? h.fileProgress() : null;
    t.done = Math.min(t.total, s.totalWantedDone());
    if (s.isFinished() && s.totalWanted() > 0 && t.done == t.total) {
      boolean first = !t.complete;
      t.complete = true;
      t.phase = "Seeding";
      if (first && !seed) {
        t.active = false;
        t.idle("Complete");
      }
      if (first) {
        if (malwareShield && !t.allowRiskyFiles) {
          scanCompletedFiles(t);
        }
        store.save(t);
        if (t.active) {
          session.save(t, true);
        }
        listener.finished(t.copy());
      }
    } else {
      if (t.complete) {
        t.complete = false;
        store.save(t);
      }
      session.lookForPeers(t, h);
      t.phase = t.peers == 0 ? "Finding peers" : "Downloading";
    }
  }

  private void scanCompletedFiles(Transfer t) {
    File dir = store.data(t);
    boolean flaggedAny = false;
    for (Transfer.Part p : t.parts) {
      if (!t.selected.get(p.index)) {
        continue;
      }
      File file = new File(dir, p.path);
      try {
        FileSecurity.Assessment check = FileSecurity.verifyMagicBytes(file, p.path);
        if (check.isBlocked()) {
          t.contentBlocked.add(p.index);
          flaggedAny = true;
        }
      } catch (IOException ignored) {
        // Store.ready will re-verify before open or export.
      }
    }
    if (flaggedAny) {
      listener.message("Security shield blocked a disguised file in " + t.title);
    }
  }

  /** Closes the native session and marks active transfers as queued. */
  @Override
  public void close() throws IOException {
    if (session == null) {
      return;
    }
    NativeSession old = session;
    session = null;
    try {
      old.close();
    } finally {
      for (Transfer t : jobs.values()) {
        if (t.active) {
          t.idle("Queued");
          store.save(t);
        }
      }
    }
  }
}
