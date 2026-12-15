package dev.rill.client;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.libtorrent4j.*;
import org.libtorrent4j.swig.*;

/** Same native exercise on a Linux JVM and on Android. No outside swarm. */
public final class Loopback {
  static final class Log implements Engine.Listener {
    final Semaphore alerts = new Semaphore(0);

    public void wake() {
      alerts.release();
    }

    public void message(String s) {
      System.out.println(s);
    }

    public void finished(Transfer t) {
      System.out.println("Finished " + t.title);
    }
  }

  static void check(boolean ok, String why) {
    if (!ok) throw new AssertionError(why);
  }

  static void await(Engine e, Transfer t, int port, BooleanSupplier end) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
    int tries = 0;
    String last = "";
    while (!end.getAsBoolean()) {
      e.tick(null);
      if (!last.equals(t.status())) {
        last = t.status();
        System.out.println(last + " " + t.percent() + "%");
      }
      check(t.error.isEmpty(), t.error);
      TorrentHandle h = e.handle(t);
      if (h != null && tries++ % 12 == 0 && t.peers == 0)
        h.swig().connect_peer(new TcpEndpoint("127.0.0.1", port).swig());
      check(System.nanoTime() < deadline, "Timeout " + t.status() + " " + t.done + "/" + t.total);
      Thread.sleep(100);
    }
  }

  static String tracker(ServerSocket server) {
    return "&tr=http%3A%2F%2F127.0.0.1%3A" + server.getLocalPort() + "%2Fannounce";
  }

  // The first tracker never answers. Only the second tracker knows the local seed.
  static void announce(ServerSocket live, int port) throws IOException {
    live.setSoTimeout(8000);
    try (Socket socket = live.accept()) {
      socket.setSoTimeout(5000);
      BufferedReader in =
          new BufferedReader(
              new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
      String request = in.readLine();
      check(request != null && request.startsWith("GET /announce?"), "tracker request");
      while (true) {
        String line = in.readLine();
        if (line == null || line.isEmpty()) break;
      }
      ByteArrayOutputStream response = new ByteArrayOutputStream();
      response.write("d8:intervali900e5:peers6:".getBytes(StandardCharsets.US_ASCII));
      response.write(new byte[] {127, 0, 0, 1, (byte) (port >> 8), (byte) port, 'e'});
      OutputStream out = socket.getOutputStream();
      out.write(
          ("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: "
                  + response.size()
                  + "\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      response.writeTo(out);
    }
  }

  public static void main(String[] args) throws Exception {
    run(Files.createTempDirectory("rill-test-"));
  }

  static void run(Path temp) throws Exception {
    try {
      exercise(temp);
    } finally {
      try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
        for (Path p : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList()))
          Files.deleteIfExists(p);
      }
    }
  }

  static void exercise(Path tmp) throws Exception {
    System.out.println("libtorrent " + libtorrent.version());
    byte[] bytes = new byte[768 * 1024];
    new Random(42).nextBytes(bytes);
    Path dir = Files.createDirectories(tmp.resolve("source/Collection"));
    Files.write(dir.resolve("sample.bin"), bytes);
    Files.write(
        dir.resolve("note.txt"),
        "Independent local test\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    byte[] torrent =
        new TorrentBuilder().path(dir.toFile()).pieceSize(16384).generate().entry().bencode();
    Transfer file =
        NativeSession.inspect(Files.write(tmp.resolve("sample.torrent"), torrent).toFile());
    check(
        file.parts.size() == 2 && !file.v1.isEmpty() && !file.v2.isEmpty(),
        "hybrid metainfo or padding");
    check(NativeSession.magnet("magnet:?xt=urn:btih:" + file.v1).matches(file), "v1 magnet");
    check(NativeSession.magnet("magnet:?xt=urn:btmh:1220" + file.v2).matches(file), "v2 magnet");
    try {
      NativeSession.magnet("magnet:?xt=urn:btih:wrong");
      throw new AssertionError("bad magnet");
    } catch (IOException | IllegalArgumentException expected) {
    }
    try {
      NativeSession.inspect(Files.write(tmp.resolve("bad.torrent"), new byte[] {1, 2, 3}).toFile());
      throw new AssertionError("bad metainfo");
    } catch (IOException expected) {
    }
    SettingsPack cfg = new SettingsPack().listenInterfaces("127.0.0.1:0");
    cfg.setEnableDht(false);
    cfg.setEnableLsd(false);
    cfg.setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false);
    cfg.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false);
    cfg.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false);
    session seeder = new session(new SessionParams(cfg).swig());
    try {
      AddTorrentParams a = new AddTorrentParams();
      a.setTorrentInfo(new TorrentInfo(torrent));
      a.setSavePath(dir.getParent().toString());
      a.setFlags(a.getFlags().and_(TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.PAUSED).inv()));
      error_code ec = new error_code();
      TorrentHandle seed = new TorrentHandle(seeder.add_torrent(a.swig(), ec));
      check(ec.value() == 0, ec.message());
      seeder.resume();
      seed.resume();
      for (int i = 0; i < 300 && !seed.status(true).isSeeding(); i++) Thread.sleep(100);
      int port = seeder.listen_port();
      check(seed.status(true).isSeeding() && port > 0, "test seed");
      Store store = new Store(tmp.resolve("client").toFile());
      Log log = new Log();
      Transfer m;
      try (Engine e = new Engine(store, log, true)) {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        try (ServerSocket stalled = new ServerSocket(0, 4, loopback);
            ServerSocket live = new ServerSocket(0, 4, loopback)) {
          m =
              NativeSession.magnet(
                  "magnet:?xt=urn:btih:" + file.v1 + tracker(stalled) + tracker(live));
          m.choose = true;
          e.add(m, null);
          Transfer t = e.require(m.id);
          try {
            e.add(file, torrent);
            throw new AssertionError("duplicate");
          } catch (IOException expected) {
            check(expected.getMessage().startsWith("Already"), "duplicate rejection");
          }
          e.tick("Waiting for Wi-Fi");
          check(e.handle(t) == null, "network gate");
          e.tick(null);
          announce(live, port);
          // Only native alerts wake the coordinator. Never inject a peer or poll on a timer.
          long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
          while (!t.waiting()) {
            check(
                log.alerts.tryAcquire(deadline - System.nanoTime(), TimeUnit.NANOSECONDS),
                "missing metadata wake-up");
            log.alerts.drainPermits();
            e.tick(null);
            check(t.error.isEmpty(), t.error);
          }
          check(!t.active && !t.complete && t.done == 0, "payload before selection");
          System.out.println("PASS stalled first tracker, peer discovery and magnet alert");
        }
        Transfer t = e.require(m.id);
        check(store.resume(t).isFile(), "metadata cache");
        BitSet selected = new BitSet();
        for (Transfer.Part p : t.parts) if (p.name().equals("sample.bin")) selected.set(p.index);
        e.choose(t, selected, true);
        await(e, t, port, () -> t.complete);
        check(!t.active && t.total == bytes.length, "post-completion policy");
        check(
            Arrays.equals(
                bytes, Files.readAllBytes(store.data(t).toPath().resolve("Collection/sample.bin"))),
            "bytes");
        check(!Files.exists(store.data(t).toPath().resolve("Collection/note.txt")), "skipped file");
      }
      try (Engine e = new Engine(store, log, true)) {
        Transfer r = e.require(m.id);
        check(r.complete && !r.active && r.sequential && r.selected.cardinality() == 1, "restart");
        e.run(r, true);
        await(e, r, port, () -> "Seeding".equals(r.status()));
        e.all(false);
        e.tick(null);
        check(e.handle(r) == null, "pause");
        e.remove(r);
        check(!store.data(r).exists(), "remove");
        e.add(file, torrent);
        Transfer t = e.require(file.id);
        e.seed = true;
        await(e, t, port, () -> t.complete);
        check(t.active, "seeding");
        e.recheck(t);
        await(e, t, port, () -> t.complete);
        check(store.ready(t, t.parts.get(0)).isFile(), "export path");
        e.run(t, false);
        e.tick(null);
        check(store.resume(t).length() > 0, "resume cache");
        Store.put(store.resume(t), new byte[] {1, 2, 3});
        e.run(t, true);
        await(e, t, port, () -> "Seeding".equals(t.status()));
        e.remove(t);
        check(!e.hasWork(), "leftover transfers");

        byte[] restricted =
            new TorrentBuilder()
                .path(dir.toFile())
                .pieceSize(16384)
                .setPrivate(true)
                .generate()
                .entry()
                .bencode();
        Transfer privateFile =
            NativeSession.inspect(Files.write(tmp.resolve("private.torrent"), restricted).toFile());
        check(privateFile.privateTorrent, "private metadata");
        e.add(privateFile, restricted);
        e.tick(null);
        Transfer job = e.require(privateFile.id);
        torrent_flags_t flags = e.handle(job).status(true).flags();
        check(
            flags.and_(TorrentFlags.DISABLE_DHT).non_zero()
                && flags.and_(TorrentFlags.DISABLE_PEX).non_zero()
                && flags.and_(TorrentFlags.DISABLE_LSD).non_zero(),
            "private peer discovery");
        e.tick("Waiting for Wi-Fi");
        check(e.handle(job) == null, "network gate after startup");
        e.remove(job);
        System.out.println("PASS private torrent discovery restrictions and network change");
      }
      System.out.println(
          "PASS local magnet and torrent transfers, selection, restart, recheck, seeding and"
              + " removal");
    } finally {
      seeder.delete();
    }
  }
}
