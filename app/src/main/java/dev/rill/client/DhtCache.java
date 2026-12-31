package dev.rill.client;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.Vectors;
import org.libtorrent4j.swig.byte_vector;
import org.libtorrent4j.swig.dht_state;
import org.libtorrent4j.swig.session;
import org.libtorrent4j.swig.session_handle;
import org.libtorrent4j.swig.session_params;

/** Best-effort bootstrap contacts. Never restore session settings or a previous node identity. */
final class DhtCache {
  private static final int MAX_BYTES = 256 * 1024;
  private static final long MAX_AGE = TimeUnit.DAYS.toMillis(3);
  private final File file;

  /** Creates a DHT cache backed by {@code file}. */
  DhtCache(File file) {
    this.file = file;
  }

  /** Restores non-stale cached DHT node addresses into {@code target}, stripping node IDs. */
  void restore(session_params target) {
    long age = System.currentTimeMillis() - file.lastModified();
    if (!file.isFile() || age < 0 || age > MAX_AGE) {
      return;
    }
    try (InputStream in = new FileInputStream(file)) {
      session_params saved = new SessionParams(Store.bounded(in, MAX_BYTES)).swig();
      try {
        dht_state state = saved.getDht_state();
        state.getNids().clear();
        target.setDht_state(state);
      } finally {
        saved.delete();
      }
    } catch (IOException | IllegalArgumentException ignored) {
      // The configured routers still work with an empty or unreadable cache.
    }
  }

  /** Persists DHT node addresses from {@code snapshot} when non-empty and within size bounds. */
  void save(session_params snapshot) throws IOException {
    dht_state state = snapshot.getDht_state();
    if (state.getNodes().isEmpty() && state.getNodes6().isEmpty()) {
      return;
    }
    state.getNids().clear();
    byte_vector data =
        session_params.write_session_params_buf(snapshot, session_handle.save_dht_state);
    try {
      if (data.size() > 0 && data.size() <= MAX_BYTES) {
        Store.put(file, Vectors.byte_vector2bytes(data));
      }
    } finally {
      data.delete();
    }
  }

  /** Best-effort snapshot of the live session's DHT routing contacts to disk. */
  void checkpoint(session lib) {
    session_params snapshot = lib.session_state(session_handle.save_dht_state);
    try {
      save(snapshot);
    } catch (IOException ignored) {
      // A failed cache write must not interrupt a download.
    } finally {
      snapshot.delete();
    }
  }
}
