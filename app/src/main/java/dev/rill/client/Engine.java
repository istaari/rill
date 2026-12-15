package dev.rill.client;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.libtorrent4j.TorrentFlags;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentStatus;

/** Serialized transfer coordinator. No Android dependencies. */
final class Engine implements AutoCloseable {
  interface Listener {
    void message(String text);

    void finished(Transfer t);

    // Called on the libtorrent thread. Schedule work without calling back into the session.
    default void wake() {}
  }

  final Map<String, Transfer> jobs = new LinkedHashMap<>();
  final Store store;
  private final Listener listener;
  private final boolean local;
  private NativeSession session;
  private long nextSave;
  int slots = 3, downLimit, upLimit;
  boolean seed;
  String inspecting;

  Engine(Store store, Listener listener, boolean local) throws IOException {
    this.store = store;
    this.listener = listener;
    this.local = local;
    List<String> warnings = new ArrayList<>();
    for (Transfer t : store.load(warnings)) jobs.put(t.id, t);
    for (String s : warnings) listener.message(s);
  }

  void check(Transfer item) throws IOException {
    for (Transfer t : jobs.values())
      if (t != item && item.matches(t)) throw new IOException("Already added. " + t.title);
  }

  void add(Transfer draft, byte[] metadata) throws IOException {
    check(draft);
    Transfer t = draft.copy();
    if (t.magnet.isEmpty()) {
      if (metadata == null || metadata.length > Transfer.MAX_BYTES)
        throw new IOException("Invalid torrent.");
      Store.put(store.input(t), metadata);
    }
    t.active = true;
    t.added = System.currentTimeMillis();
    store.save(t);
    jobs.put(t.id, t);
  }

  Transfer require(String id) throws IOException {
    Transfer t = jobs.get(id);
    if (t == null) throw new IOException("Transfer no longer available.");
    return t;
  }

  void run(Transfer t, boolean start) throws IOException {
    if (start && t.waiting()) throw new IOException("Choose files first.");
    t.active = start;
    t.error = "";
    t.idle("Queued");
    store.save(t);
  }

  void all(boolean start) throws IOException {
    for (Transfer t : jobs.values()) {
      if (start && (t.waiting() || t.complete || !t.error.isEmpty())) continue;
      if (t.active != start) run(t, start);
    }
  }

  void recheck(Transfer t) throws IOException {
    detach(t);
    t.verify = true;
    t.complete = false;
    t.done = 0;
    t.progress = null;
    run(t, true);
  }

  void choose(Transfer t, BitSet selected, boolean sequential) throws IOException {
    t.copy().select(selected);
    detach(t);
    t.select(selected);
    t.choose = false;
    t.sequential = sequential;
    t.progress = null;
    run(t, true);
  }

  void reannounce(Transfer t) throws IOException {
    TorrentHandle h = handle(t);
    if (h == null || !h.isValid()) throw new IOException("Start the transfer first.");
    h.forceReannounce();
    if (!t.privateTorrent) h.forceDHTAnnounce();
    listener.message("Requested fresh peers.");
  }

  void remove(Transfer t) throws IOException {
    close(); // Join native disk operations before deleting the isolated payload directory.
    store.delete(t);
    jobs.remove(t.id);
  }

  boolean hasWork() {
    for (Transfer t : jobs.values()) if (t.active) return true;
    return false;
  }

  List<Transfer> snapshots() {
    List<Transfer> list = new ArrayList<>();
    for (Transfer t : jobs.values()) list.add(t.copy());
    Collections.reverse(list);
    return Collections.unmodifiableList(list);
  }

  TorrentHandle handle(Transfer t) {
    return session == null ? null : session.handle(t);
  }

  void detach(Transfer t) throws IOException {
    if (session != null) session.detach(t);
  }

  void fail(Transfer t, Throwable error) {
    t.active = false;
    t.idle("Error");
    t.error = Transfer.clean(error.getMessage());
    if (t.error.isEmpty()) t.error = "Transfer interrupted. Tap retry.";
    try {
      store.save(t);
    } catch (IOException e) {
      listener.message("Cannot save progress. Check free space.");
    }
  }

  /** A non-null reason prevents all native network sessions. */
  void tick(String blocked) throws IOException {
    if (blocked != null || !hasWork()) {
      close();
      for (Transfer t : jobs.values()) if (t.active) t.idle(blocked);
      return;
    }
    if (session == null) {
      session = new NativeSession(store, local, listener);
      nextSave = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    }
    session.limits(downLimit, upLimit);
    session.drain();
    Set<Transfer> wanted = new LinkedHashSet<>();
    int free = slots;
    for (Transfer t : jobs.values())
      if (t.active) {
        if (t.complete || free-- > 0) wanted.add(t);
        else t.idle("Queued");
      }
    for (Transfer t : session.attached()) if (!wanted.contains(t)) detach(t);
    session.trackerPolicy(wanted);
    boolean checkpoint = System.nanoTime() >= nextSave;
    if (checkpoint) {
      nextSave = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
      session.checkpointDht();
    }
    for (Transfer t : wanted) {
      try {
        TorrentHandle h = handle(t);
        if (h == null) h = session.attach(t);
        poll(t, h);
        if (!t.active) detach(t);
        else if (checkpoint) {
          session.save(t, false);
          store.save(t);
        }
      } catch (IOException | RuntimeException e) {
        fail(t, e);
        if (handle(t) != null) detach(t);
      }
    }
    if (!hasWork()) close();
  }

  private void poll(Transfer t, TorrentHandle h) throws IOException {
    if (!h.isValid()) throw new IOException("Invalid native handle.");
    TorrentStatus s = h.status(true);
    if (s.errorCode().isError()) throw new IOException(s.errorCode().getMessage());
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
      NativeSession.catalog(t, h.torrentFile());
      check(t);
      t.trackers = h.trackers().size();
      h.prioritizeFiles(NativeSession.priorities(t));
      session.save(t, false);
      if (t.choose) {
        run(t, false);
        listener.message("Choose files for " + t.title);
        return;
      }
      h.unsetFlags(TorrentFlags.UPLOAD_MODE);
      if (t.verify) h.forceRecheck();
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
        store.save(t);
        if (t.active) session.save(t, true); // Auto-stop saves once after the disk flush.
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

  @Override
  public void close() throws IOException {
    if (session == null) return;
    NativeSession old = session;
    session = null;
    try {
      old.close();
    } finally {
      for (Transfer t : jobs.values())
        if (t.active) {
          t.idle("Queued");
          store.save(t);
        }
    }
  }
}
