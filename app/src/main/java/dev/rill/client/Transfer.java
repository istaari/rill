package dev.rill.client;

import java.util.*;

/** Worker-owned data. UI gets detached snapshots. Padding indices never appear in the UI. */
final class Transfer {
  static final int MAX_BYTES = 12 * 1024 * 1024, MAX_FILES = 20_000;

  static final class Part {
    final String path;
    final int index;
    final long size;

    Part(int index, String path, long size) {
      this.index = index;
      this.path = path;
      this.size = size;
    }

    String name() {
      return path.substring(path.lastIndexOf('/') + 1);
    }
  }

  String id = UUID.randomUUID().toString(), title = "", magnet = "", v1 = "", v2 = "", error = "";
  long added = System.currentTimeMillis(), total, done, uploaded;
  boolean active, choose, complete, sequential, verify, privateTorrent;
  int count, trackers;
  List<Part> parts = Collections.emptyList();
  BitSet selected = new BitSet();
  String phase = "Queued";
  int down, up, peers, seeds;
  long[] progress;

  Transfer copy() {
    Transfer t = new Transfer();
    t.id = id;
    t.title = title;
    t.magnet = magnet;
    t.v1 = v1;
    t.v2 = v2;
    t.error = error;
    t.added = added;
    t.total = total;
    t.done = done;
    t.uploaded = uploaded;
    t.active = active;
    t.choose = choose;
    t.complete = complete;
    t.sequential = sequential;
    t.verify = verify;
    t.privateTorrent = privateTorrent;
    t.count = count;
    t.trackers = trackers;
    t.parts = parts;
    t.selected = (BitSet) selected.clone();
    t.phase = phase;
    t.down = down;
    t.up = up;
    t.peers = peers;
    t.seeds = seeds;
    t.progress = progress;
    return t;
  }

  boolean matches(Transfer t) {
    return !v1.isEmpty() && v1.equals(t.v1) || !v2.isEmpty() && v2.equals(t.v2);
  }

  String hash() {
    return v1.isEmpty() ? v2 : v1;
  }

  boolean waiting() {
    return choose && !parts.isEmpty();
  }

  String status() {
    if (!error.isEmpty()) return "Error";
    if (waiting()) return "Choose files";
    return active ? phase : complete ? "Complete" : "Paused";
  }

  void idle(String reason) {
    down = up = peers = seeds = 0;
    phase = reason;
  }

  void select(BitSet input) {
    BitSet valid = new BitSet();
    long bytes = 0;
    for (Part p : parts)
      if (input.get(p.index)) {
        valid.set(p.index);
        bytes = Math.addExact(bytes, p.size);
      }
    if (bytes == 0) throw new IllegalArgumentException("Select at least one non-empty file.");
    if (!valid.equals(selected)) {
      done = 0;
      complete = false;
    }
    selected = valid;
    total = bytes;
  }

  int percent() {
    return complete ? 100 : total == 0 ? 0 : Math.min(99, (int) (100d * done / total));
  }

  String eta() {
    if (down < 1 || done >= total) return "—";
    long mins = (total - done) / down / 60;
    if (mins < 1) return "< 1 min";
    if (mins < 60) return mins + " min";
    if (mins < 1440) return mins / 60 + " h " + mins % 60 + " min";
    return mins / 1440 + " d " + mins / 60 % 24 + " h";
  }

  static String bytes(long value) {
    String[] units = {"B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB"};
    int i = 0;
    double n = Math.max(0, value);
    while (n >= 1024 && i < units.length - 1) {
      n /= 1024;
      i++;
    }
    return String.format(Locale.US, i == 0 || n >= 100 ? "%.0f %s" : "%.1f %s", n, units[i]);
  }

  static String rate(long value) {
    return bytes(value) + "/s";
  }

  static String clean(String s) {
    if (s == null) return "";
    String safe = s.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
    return safe.substring(0, Math.min(240, safe.length()));
  }
}
