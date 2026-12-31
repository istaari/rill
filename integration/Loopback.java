package dev.rill.client;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.Random;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.libtorrent4j.AddTorrentParams;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.TcpEndpoint;
import org.libtorrent4j.TorrentBuilder;
import org.libtorrent4j.TorrentFlags;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.UdpEndpoint;
import org.libtorrent4j.Vectors;
import org.libtorrent4j.swig.address_sha1_hash_pair;
import org.libtorrent4j.swig.byte_vector;
import org.libtorrent4j.swig.dht_state;
import org.libtorrent4j.swig.error_code;
import org.libtorrent4j.swig.libtorrent;
import org.libtorrent4j.swig.session;
import org.libtorrent4j.swig.session_params;
import org.libtorrent4j.swig.settings_pack;
import org.libtorrent4j.swig.torrent_flags_t;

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
      if (h != null && tries++ % 12 == 0 && t.peers == 0) {
        h.swig().connect_peer(new TcpEndpoint("127.0.0.1", port).swig());
      }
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

  static void testDhtCache(Store store) throws Exception {
    File file = store.dhtNodes();
    check(!file.exists(), "local sessions must leave the DHT cache alone");
    DhtCache cache = new DhtCache(file);
    session_params sample = new session_params();
    session_params restored = new session_params();
    try {
      sample.getDht_state().getNodes().add(new UdpEndpoint("192.0.2.1", 6881).swig());
      sample.getDht_state().getNodes6().add(new UdpEndpoint("2001:db8::1", 6882).swig());
      sample.getDht_state().getNids().add(new address_sha1_hash_pair());
      cache.save(sample);
      cache.save(restored); // A brief offline session must keep the previous contacts.
      int limit = settings_pack.int_types.connections_limit.swigValue();
      restored.getSettings().set_int(limit, 77);
      cache.restore(restored);
      dht_state state = restored.getDht_state();
      check(state.getNodes().size() == 1 && state.getNodes6().size() == 1, "cached contacts");
      check(
          state.getNids().isEmpty() && restored.getSettings().get_int(limit) == 77,
          "only node addresses should be restored");
      state.clear();
      check(
          file.setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(4)),
          "cache age");
      cache.restore(restored);
      check(state.getNodes().isEmpty() && state.getNodes6().isEmpty(), "stale cache");
      Store.put(file, new byte[] {1, 2, 3});
      cache.restore(restored);
      check(state.getNodes().isEmpty(), "damaged cache");
    } finally {
      sample.delete();
      restored.delete();
    }
    System.out.println("PASS DHT cache, expiry and recovery");
  }

  static void testResumePeer(Store store) throws Exception {
    // The magnet has no tracker or peer hint. Only the incomplete resume data has this address.
    try (Engine e = new Engine(store, new Log(), true);
        ServerSocket target = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
      target.setSoTimeout(20000);
      Transfer magnet =
          NativeSession.magnet("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567");
      e.add(magnet, null);
      Transfer t = e.require(magnet.id);
      AddTorrentParams saved = AddTorrentParams.parseMagnetUri(t.magnet);
      saved.setSavePath(store.data(t).getAbsolutePath());
      saved.peers(Collections.singletonList(new TcpEndpoint("127.0.0.1", target.getLocalPort())));
      byte_vector data = libtorrent.write_resume_data_buf_ex(saved.swig());
      try {
        Store.put(store.resume(t), Vectors.byte_vector2bytes(data));
      } finally {
        data.delete();
      }
      e.tick(null);
      try (Socket peer = target.accept()) {
        check(peer.getInetAddress().isLoopbackAddress(), "cached peer connection");
      }
      e.remove(t);
    }
    System.out.println("PASS reconnect to a cached TCP peer before metadata");
  }

  public static void main(String[] args) throws Exception {
    run(Files.createTempDirectory("rill-test-"));
  }

  static void run(Path temp) throws Exception {
    try {
      exercise(temp);
    } finally {
      try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
        for (Path p : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
          Files.deleteIfExists(p);
        }
      }
    }
  }

  // Exercise sustained transfers without holding two large files in the Android heap.
  private static final int SAMPLE_BYTES = 96 * 1024 * 1024;
  private static final int CHUNK_BYTES = 64 * 1024;

  static void writeSample(Path path) throws IOException {
    Random random = new Random(42);
    byte[] chunk = new byte[CHUNK_BYTES];
    try (OutputStream out = Files.newOutputStream(path)) {
      for (int n = 0; n < SAMPLE_BYTES; n += chunk.length) {
        random.nextBytes(chunk);
        out.write(chunk);
      }
    }
  }

  static void verifySample(Path path) throws IOException {
    Random random = new Random(42);
    byte[] actual = new byte[CHUNK_BYTES], expected = new byte[CHUNK_BYTES];
    try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
      for (int n = 0; n < SAMPLE_BYTES; n += actual.length) {
        random.nextBytes(expected);
        in.readFully(actual);
        check(Arrays.equals(expected, actual), "wrong bytes at offset " + n);
      }
      check(in.read() == -1, "unexpected trailing bytes");
    }
  }

  static void exercise(Path tmp) throws Exception {
    System.out.println("libtorrent " + libtorrent.version());
    Path dir = Files.createDirectories(tmp.resolve("source/Collection"));
    writeSample(dir.resolve("sample.bin"));
    Files.write(
        dir.resolve("note.txt"),
        "Independent local test\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    byte[] torrent =
        new TorrentBuilder().path(dir.toFile()).pieceSize(32768).generate().entry().bencode();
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
        for (Transfer.Part p : t.parts) {
          if (p.name().equals("sample.bin")) {
            selected.set(p.index);
          }
        }
        e.choose(t, selected, true);
        await(e, t, port, () -> t.complete);
        check(!t.active && t.total == SAMPLE_BYTES, "post-completion policy");
        verifySample(store.data(t).toPath().resolve("Collection/sample.bin"));
        System.out.println("PASS 96 MiB transfer with byte-for-byte verification");
        check(!Files.exists(store.data(t).toPath().resolve("Collection/note.txt")), "skipped file");
      }
      try (Engine e = new Engine(store, log, true)) {
        Transfer r = e.require(m.id);
        check(r.complete && !r.active && r.sequential && r.selected.cardinality() == 1, "restart");
        e.run(r, true);
        await(e, r, port, () -> "Seeding".equals(r.status()));
        check(
            e.handle(r).status(true).totalPayloadDownload() == 0,
            "resuming a complete transfer downloaded data again");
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
        verifySample(store.data(t).toPath().resolve("Collection/sample.bin"));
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
                .pieceSize(32768)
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
      testResumePeer(store);
      testDhtCache(store);
      System.out.println(
          "PASS local magnet and torrent transfers, selection, restart, recheck, seeding and"
              + " removal");
    } finally {
      seeder.delete();
    }
  }
}
