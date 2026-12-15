package dev.rill.client;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.libtorrent4j.*;
import org.libtorrent4j.swig.*;

/** Same native exercise on a Linux JVM and on Android. No outside swarm. */
public final class Loopback {
    static final Engine.Listener LOG=new Engine.Listener(){
        public void message(String s) { System.out.println(s); }
        public void finished(Transfer t) { System.out.println("Finished "+t.title); }
    };
    static void check(boolean ok,String why) { if (!ok) throw new AssertionError(why); }
    static void await(Engine e,Transfer t,int port,BooleanSupplier end) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
        int tries=0;
        String last="";
        while (!end.getAsBoolean()) {
            e.tick(null);
            if (!last.equals(t.status())) {
                last=t.status();
                System.out.println(last+" "+t.percent()+"%");
            }
            check(t.error.isEmpty(),t.error);
            TorrentHandle h=e.handle(t);
            if (h!=null && tries++%12==0 && t.peers==0)
                h.swig().connect_peer(new TcpEndpoint("127.0.0.1",port).swig());
            check(System.nanoTime()<deadline,"Timeout "+t.status()+" "+t.done+"/"+t.total);
            Thread.sleep(100);
        }
    }
    public static void main(String[] args) throws Exception {
        run(Files.createTempDirectory("rill-test-"));
    }
    static void run(Path temp) throws Exception {
        try { exercise(temp); }
        finally {
            try (java.util.stream.Stream<Path> paths=Files.walk(temp)) {
                for (Path p:paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) Files.deleteIfExists(p);
            }
        }
    }
    static void exercise(Path tmp) throws Exception {
        System.out.println("libtorrent "+libtorrent.version());
        byte[] bytes=new byte[768*1024];
        new Random(42).nextBytes(bytes);
        Path dir=Files.createDirectories(tmp.resolve("source/Collection"));
        Files.write(dir.resolve("sample.bin"),bytes);
        Files.write(dir.resolve("note.txt"),"Independent local test\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] torrent=new TorrentBuilder().path(dir.toFile()).pieceSize(16384).generate().entry().bencode();
        Transfer file=NativeSession.inspect(Files.write(tmp.resolve("sample.torrent"),torrent).toFile());
        check(file.parts.size()==2 && !file.v1.isEmpty() && !file.v2.isEmpty(),"hybrid metainfo or padding");
        check(NativeSession.magnet("magnet:?xt=urn:btih:"+file.v1).matches(file),"v1 magnet");
        check(NativeSession.magnet("magnet:?xt=urn:btmh:1220"+file.v2).matches(file),"v2 magnet");
        try { NativeSession.magnet("magnet:?xt=urn:btih:wrong"); throw new AssertionError("bad magnet"); }
        catch (IOException | IllegalArgumentException expected) { }
        try {
            NativeSession.inspect(Files.write(tmp.resolve("bad.torrent"),new byte[]{1,2,3}).toFile());
            throw new AssertionError("bad metainfo");
        } catch (IOException expected) { }
        SettingsPack cfg=new SettingsPack().listenInterfaces("127.0.0.1:0");
        cfg.setEnableDht(false); cfg.setEnableLsd(false);
        cfg.setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(),false);
        cfg.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(),false);
        cfg.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(),false);
        session seeder=new session(new SessionParams(cfg).swig());
        try {
            AddTorrentParams a=new AddTorrentParams();
            a.setTorrentInfo(new TorrentInfo(torrent));
            a.setSavePath(dir.getParent().toString());
            a.setFlags(a.getFlags().and_(TorrentFlags.AUTO_MANAGED.or_(TorrentFlags.PAUSED).inv()));
            error_code ec=new error_code();
            TorrentHandle seed=new TorrentHandle(seeder.add_torrent(a.swig(),ec));
            check(ec.value()==0,ec.message());
            seeder.resume(); seed.resume();
            for (int i=0;i<300 && !seed.status(true).isSeeding();i++) Thread.sleep(100);
            int port=seeder.listen_port();
            check(seed.status(true).isSeeding() && port>0,"test seed");
            Store store=new Store(tmp.resolve("client").toFile());
            Transfer m=NativeSession.magnet(seed.makeMagnetUri());
            m.choose=true;
            try (Engine e=new Engine(store,LOG,true)) {
                e.add(m,null);
                Transfer t=e.require(m.id);
                try { e.add(file,torrent); throw new AssertionError("duplicate"); }
                catch (IOException expected) { check(expected.getMessage().startsWith("Already"),"duplicate rejection"); }
                e.tick("Waiting for Wi-Fi");
                check(e.handle(t)==null,"network gate");
                await(e,t,port,t::waiting);
                check(!t.active && !t.complete && t.done==0,"payload before selection");
                check(store.resume(t).isFile(),"metadata cache");
                BitSet selected=new BitSet();
                for (Transfer.Part p:t.parts) if (p.name().equals("sample.bin")) selected.set(p.index);
                e.choose(t,selected,true);
                await(e,t,port,()->t.complete);
                check(!t.active && t.total==bytes.length,"post-completion policy");
                check(Arrays.equals(bytes,Files.readAllBytes(store.data(t).toPath().resolve("Collection/sample.bin"))),"bytes");
                check(!Files.exists(store.data(t).toPath().resolve("Collection/note.txt")),"skipped file");
            }
            try (Engine e=new Engine(store,LOG,true)) {
                Transfer r=e.require(m.id);
                check(r.complete && !r.active && r.sequential && r.selected.cardinality()==1,"restart");
                e.run(r,true);
                await(e,r,port,()->"Seeding".equals(r.status()));
                e.all(false); e.tick(null);
                check(e.handle(r)==null,"pause");
                e.remove(r);
                check(!store.data(r).exists(),"remove");
                e.add(file,torrent);
                Transfer t=e.require(file.id);
                e.seed=true;
                await(e,t,port,()->t.complete);
                check(t.active,"seeding");
                e.recheck(t);
                await(e,t,port,()->t.complete);
                check(store.ready(t,t.parts.get(0)).isFile(),"export path");
                e.run(t,false); e.tick(null);
                check(store.resume(t).length()>0,"resume cache");
                Store.put(store.resume(t),new byte[]{1,2,3});
                e.run(t,true);
                await(e,t,port,()->"Seeding".equals(t.status()));
                e.remove(t);
                check(!e.hasWork(),"leftover transfers");
            }
            System.out.println("PASS local magnet and torrent transfers, selection, restart, recheck, seeding and removal");
        } finally { seeder.delete(); }
    }
}
