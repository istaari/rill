package dev.rill.client;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Atomic queue and content storage with path-traversal, symlink, and magic-byte validation before
 * exposing downloaded files.
 */
final class Store {
  private static final int JOB_VERSION = 1;
  private static final int MAX_PATH_CHARS = 4000;
  private static final int MAX_PATH_DEPTH = 128;
  private static final int IO_BUFFER_BYTES = 32768;

  private final File queue;
  private final File content;

  /** Initializes {@code queue/} and {@code content/} directories under {@code base}. */
  Store(File base) throws IOException {
    queue = new File(base, "queue");
    content = new File(base, "content");
    Files.createDirectories(queue.toPath());
    Files.createDirectories(content.toPath());
  }

  /** Returns the content root directory for {@code t}. */
  File data(Transfer t) {
    return new File(content, t.id);
  }

  /** Returns the persisted {@code .torrent} file for {@code t}. */
  File input(Transfer t) {
    return new File(queue, t.id + ".torrent");
  }

  /** Returns the persisted DHT bootstrap node cache file. */
  File dhtNodes() {
    return new File(queue, "dht.nodes");
  }

  /** Returns the persisted fast-resume data file for {@code t}. */
  File resume(Transfer t) {
    return new File(queue, t.id + ".resume");
  }

  private File record(Transfer t) {
    return new File(queue, t.id + ".job");
  }

  /**
   * Rejects relative paths that are empty, overlong, absolute, or contain traversal/control chars.
   */
  static void validate(String path) throws IOException {
    if (path.isEmpty()
        || path.length() > MAX_PATH_CHARS
        || path.startsWith("/")
        || path.indexOf('\\') >= 0
        || path.indexOf('\0') >= 0) {
      throw new IOException("Unsafe torrent filename.");
    }
    String[] parts = path.split("/", -1);
    if (parts.length > MAX_PATH_DEPTH) {
      throw new IOException("Too many nested folders.");
    }
    for (String part : parts) {
      if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
        throw new IOException("Unsafe torrent path.");
      }
    }
  }

  /**
   * Verifies that part {@code p} of completed transfer {@code t} exists, matches size, stays within
   * the transfer directory without symlinks, and passes magic-byte security checks.
   */
  File ready(Transfer t, Transfer.Part p) throws IOException {
    validate(p.path);
    File dir = data(t);
    File file = new File(dir, p.path);
    if (!t.complete
        || !t.selected.get(p.index)
        || !file.isFile()
        || file.length() != p.size
        || !file.getCanonicalPath().equals(new File(dir.getCanonicalFile(), p.path).getPath())
        || !file.getCanonicalPath()
            .startsWith(content.getCanonicalPath() + File.separator + t.id + File.separator)) {
      throw new IOException("File unavailable. Try rechecking this transfer.");
    }
    Path current = file.toPath();
    Path rootPath = dir.toPath();
    while (current != null && !current.equals(rootPath)) {
      if (Files.isSymbolicLink(current)) {
        throw new IOException("Unsafe symbolic link detected.");
      }
      current = current.getParent();
    }
    if (!t.allowRiskyFiles) {
      FileSecurity.Assessment check = FileSecurity.verifyMagicBytes(file, p.path);
      if (check.isBlocked()) {
        throw new IOException(check.reason());
      }
    }
    return file;
  }

  /** Reads a non-empty stream up to {@code max} bytes, throwing if the limit is exceeded. */
  static byte[] bounded(InputStream in, int max) throws IOException {
    if (in == null) {
      throw new IOException("Unable to open the document.");
    }
    byte[] buf = new byte[IO_BUFFER_BYTES];
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int n; (n = in.read(buf)) != -1; ) {
      if (out.size() > max - n) {
        throw new IOException("Metadata is too large.");
      }
      out.write(buf, 0, n);
    }
    if (out.size() == 0) {
      throw new IOException("The document is empty.");
    }
    return out.toByteArray();
  }

  private interface Writer {
    void write(DataOutputStream out) throws IOException;
  }

  private static void atomic(File file, Writer writer) throws IOException {
    File temp = File.createTempFile("new-", ".tmp", file.getParentFile());
    try {
      try (FileOutputStream f = new FileOutputStream(temp);
          DataOutputStream out = new DataOutputStream(new BufferedOutputStream(f))) {
        writer.write(out);
        out.flush();
        f.getFD().sync();
      }
      Files.move(
          temp.toPath(),
          file.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temp.toPath());
    }
  }

  /** Atomically writes {@code data} to {@code f} via a synced temporary file. */
  static void put(File f, byte[] data) throws IOException {
    atomic(f, out -> out.write(data));
  }

  /** Atomically persists the {@code .job} metadata and selection state for {@code t}. */
  void save(Transfer t) throws IOException {
    atomic(
        record(t),
        out -> {
          out.writeInt(JOB_VERSION);
          out.writeUTF(t.title);
          out.writeUTF(t.magnet);
          out.writeUTF(t.v1);
          out.writeUTF(t.v2);
          out.writeUTF(t.error);
          out.writeLong(t.added);
          out.writeLong(t.done);
          out.writeLong(t.uploaded);
          out.writeBoolean(t.active);
          out.writeBoolean(t.choose);
          out.writeBoolean(t.complete);
          out.writeBoolean(t.verify);
          out.writeBoolean(t.sequential);
          out.writeBoolean(t.privateTorrent);
          out.writeInt(t.trackers);
          out.writeInt(t.count);
          out.writeInt(t.parts.size());
          for (Transfer.Part p : t.parts) {
            out.writeInt(p.index);
            out.writeUTF(p.path);
            out.writeLong(p.size);
            out.writeBoolean(t.selected.get(p.index));
          }
        });
  }

  /** Loads all persisted {@code .job} records sorted by addition time, collecting load warnings. */
  List<Transfer> load(List<String> warnings) throws IOException {
    File[] files = queue.listFiles((d, s) -> s.endsWith(".job"));
    if (files == null) {
      throw new IOException("Cannot open the queue.");
    }
    ArrayList<Transfer> result = new ArrayList<>();
    for (File f : files) {
      try (DataInputStream in =
          new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
        Transfer t = new Transfer();
        t.id = UUID.fromString(f.getName().replace(".job", "")).toString();
        if (in.readInt() != JOB_VERSION) {
          throw new IOException("Unknown version");
        }
        t.title = in.readUTF();
        t.magnet = in.readUTF();
        t.v1 = in.readUTF();
        t.v2 = in.readUTF();
        t.error = in.readUTF();
        t.added = in.readLong();
        t.done = in.readLong();
        t.uploaded = in.readLong();
        t.active = in.readBoolean();
        t.choose = in.readBoolean();
        t.complete = in.readBoolean();
        t.verify = in.readBoolean();
        t.sequential = in.readBoolean();
        t.privateTorrent = in.readBoolean();
        t.trackers = in.readInt();
        t.count = in.readInt();
        int n = in.readInt();
        if (n < 0 || n > t.count || t.count > Transfer.MAX_FILES) {
          throw new IOException("Bad file count");
        }
        List<Transfer.Part> parts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
          int index = in.readInt();
          String path = in.readUTF();
          validate(path);
          long length = in.readLong();
          if (index < 0 || index >= t.count || length < 0) {
            throw new IOException("Invalid entry");
          }
          parts.add(new Transfer.Part(index, path, length));
          if (in.readBoolean()) {
            t.selected.set(index);
            t.total = Math.addExact(t.total, length);
          }
        }
        t.parts = Collections.unmodifiableList(parts);
        result.add(t);
      } catch (IOException | RuntimeException e) {
        warnings.add("A saved transfer is unreadable. Its files were left intact.");
      }
    }
    result.sort(Comparator.comparingLong(t -> t.added));
    return result;
  }

  /**
   * Deletes all downloaded files, resume data, input metadata, and job record for {@code t}. Caller
   * must release all native storage and export streams before removal.
   */
  void delete(Transfer t) throws IOException {
    Path dir = data(t).toPath();
    if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
      Files.walkFileTree(
          dir,
          new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path p, BasicFileAttributes attr) throws IOException {
              Files.delete(p);
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path p, IOException failure)
                throws IOException {
              if (failure != null) {
                throw failure;
              }
              Files.delete(p);
              return FileVisitResult.CONTINUE;
            }
          });
    }
    Files.deleteIfExists(resume(t).toPath());
    Files.deleteIfExists(input(t).toPath());
    Files.deleteIfExists(record(t).toPath());
  }
}
