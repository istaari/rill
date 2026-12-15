package dev.rill.client;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

final class Store {
  private final File queue, content;

  Store(File base) throws IOException {
    queue = new File(base, "queue");
    content = new File(base, "content");
    Files.createDirectories(queue.toPath());
    Files.createDirectories(content.toPath());
  }

  File data(Transfer t) {
    return new File(content, t.id);
  }

  File input(Transfer t) {
    return new File(queue, t.id + ".torrent");
  }

  File dhtNodes() {
    return new File(queue, "dht.nodes");
  }

  File resume(Transfer t) {
    return new File(queue, t.id + ".resume");
  }

  private File record(Transfer t) {
    return new File(queue, t.id + ".job");
  }

  static void validate(String path) throws IOException {
    if (path.isEmpty()
        || path.length() > 4000
        || path.startsWith("/")
        || path.indexOf('\\') >= 0
        || path.indexOf('\0') >= 0) throw new IOException("Unsafe torrent filename.");
    String[] parts = path.split("/", -1);
    if (parts.length > 128) throw new IOException("Too many nested folders.");
    for (String part : parts)
      if (part.isEmpty() || part.equals(".") || part.equals(".."))
        throw new IOException("Unsafe torrent path.");
  }

  File ready(Transfer t, Transfer.Part p) throws IOException {
    validate(p.path);
    File dir = data(t), file = new File(dir, p.path);
    if (!t.complete
        || !t.selected.get(p.index)
        || !file.isFile()
        || file.length() != p.size
        || !file.getCanonicalPath().equals(new File(dir.getCanonicalFile(), p.path).getPath())
        || !file.getCanonicalPath()
            .startsWith(content.getCanonicalPath() + File.separator + t.id + File.separator))
      throw new IOException("File unavailable. Try rechecking this transfer.");
    return file;
  }

  static byte[] bounded(InputStream in, int max) throws IOException {
    if (in == null) throw new IOException("Unable to open the document.");
    byte[] buf = new byte[32768];
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int n; (n = in.read(buf)) != -1; ) {
      if (out.size() > max - n) throw new IOException("Metadata is too large.");
      out.write(buf, 0, n);
    }
    if (out.size() == 0) throw new IOException("The document is empty.");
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

  static void put(File f, byte[] data) throws IOException {
    atomic(f, out -> out.write(data));
  }

  void save(Transfer t) throws IOException {
    atomic(
        record(t),
        out -> {
          out.writeInt(1);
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

  List<Transfer> load(List<String> warnings) throws IOException {
    File[] files = queue.listFiles((d, s) -> s.endsWith(".job"));
    if (files == null) throw new IOException("Cannot open the queue.");
    ArrayList<Transfer> result = new ArrayList<>();
    for (File f : files) {
      try (DataInputStream in =
          new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
        Transfer t = new Transfer();
        t.id = UUID.fromString(f.getName().replace(".job", "")).toString();
        if (in.readInt() != 1) throw new IOException("Unknown version");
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
        if (n < 0 || n > t.count || t.count > Transfer.MAX_FILES)
          throw new IOException("Bad file count");
        List<Transfer.Part> parts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
          int index = in.readInt();
          String path = in.readUTF();
          validate(path);
          long length = in.readLong();
          if (index < 0 || index >= t.count || length < 0) throw new IOException("Invalid entry");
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

  // Caller releases all native storage and export streams before removal.
  void delete(Transfer t) throws IOException {
    Path dir = data(t).toPath();
    if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS))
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
              if (failure != null) throw failure;
              Files.delete(p);
              return FileVisitResult.CONTINUE;
            }
          });
    Files.deleteIfExists(resume(t).toPath());
    Files.deleteIfExists(input(t).toPath());
    Files.deleteIfExists(record(t).toPath());
  }
}
