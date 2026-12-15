package dev.rill.client;

import android.app.Application;
import android.content.*;
import android.net.*;
import android.os.*;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Process-owned queue survives Activity recreation. Only the coordinator accesses live jobs. */
public final class Rill extends Application implements Engine.Listener {
  interface Observer {
    void render(List<Transfer> list);
  }

  interface Command {
    void apply(Engine engine) throws IOException;
  }

  interface Preview {
    void ready(Transfer draft, byte[] metadata);
  }

  final Handler main = new Handler(Looper.getMainLooper());
  private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  SharedPreferences prefs;
  Store store;
  private ConnectivityManager networks;
  private Network previous;
  private Engine engine;
  private volatile TransferService service;
  private volatile long revision;
  private ScheduledFuture<?> ticker;
  private final AtomicBoolean wakePosted = new AtomicBoolean();
  private Observer observer;
  private List<Transfer> latest;
  private volatile String exporting;
  private volatile int percent;
  private volatile boolean cancelled;

  @Override
  public void onCreate() {
    super.onCreate();
    prefs = getSharedPreferences("settings", MODE_PRIVATE);
    networks = getSystemService(ConnectivityManager.class);
    TransferService.channels(this);
    worker.execute(
        () -> {
          try {
            store = new Store(getFilesDir());
            engine = new Engine(store, this, false);
          } catch (Exception failure) {
            message(reason(failure));
          }
          publish(false, -1);
        });
  }

  void observe(Observer next) {
    observer = next;
    if (next != null && latest != null) next.render(latest);
  }

  void forget(Observer old) {
    if (observer == old) observer = null;
  }

  boolean running() {
    return service != null;
  }

  boolean exporting(String id) {
    return id.equals(exporting);
  }

  int exportPercent() {
    return percent;
  }

  void cancelCopy() {
    cancelled = true;
  }

  void launch() {
    if (running()) return;
    try {
      startForegroundService(new Intent(this, TransferService.class));
    } catch (RuntimeException error) {
      message("Android could not start transfers. Reopen Rill to retry.");
    }
  }

  void command(boolean start, Command command) {
    long token = ++revision;
    worker.execute(
        () -> {
          try {
            if (engine == null) throw new IOException("Storage unavailable.");
            command.apply(engine);
          } catch (Exception | LinkageError ex) {
            message(reason(ex));
          }
          cycle(token);
        });
    if (start) launch();
  }

  void connect(TransferService current, boolean pause) {
    service = current;
    if (ticker != null) ticker.cancel(false);
    command(
        false,
        e -> {
          if (pause) e.all(false);
        });
    ticker =
        worker.scheduleWithFixedDelay(
            () -> {
              if (service == current) cycle(revision);
            },
            1,
            1,
            TimeUnit.SECONDS);
  }

  void disconnect(TransferService old) {
    if (service != old) return;
    service = null;
    ++revision;
    if (ticker != null) ticker.cancel(false);
    ticker = null;
    worker.execute(
        () -> {
          if (engine == null || running()) return;
          try {
            engine.close();
          } catch (IOException ex) {
            message(reason(ex));
          }
        });
  }

  @Override
  public void wake() {
    // Coalesce bursts of native alerts. The one-second ticker remains the fallback.
    if (!wakePosted.compareAndSet(false, true)) return;
    worker.schedule(
        () -> {
          wakePosted.set(false);
          if (running()) cycle(revision);
        },
        25,
        TimeUnit.MILLISECONDS);
  }

  private void cycle(long token) {
    boolean permitted = false;
    try {
      if (engine != null) {
        engine.seed = prefs.getBoolean("seed", false);
        engine.slots = prefs.getInt("slots", 3);
        engine.downLimit = prefs.getInt("down", 0) * 1024;
        engine.upLimit = prefs.getInt("up", 0) * 1024;
        Network net = networks.getActiveNetwork();
        NetworkCapabilities caps = net == null ? null : networks.getNetworkCapabilities(net);
        String blocked = null;
        if (!running()) blocked = "Starting";
        else if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
          blocked = "Waiting for network";
        else if (prefs.getBoolean("wifi", false)
            && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
          blocked = "Waiting for Wi-Fi";
        if (!Objects.equals(previous, net)) {
          previous = net;
          engine.close();
        }
        engine.tick(blocked);
        permitted = blocked == null;
      }
    } catch (Exception | LinkageError error) {
      message(reason(error));
      if (engine != null) {
        try {
          engine.close();
        } catch (IOException ignored) {
        }
        for (Transfer t : engine.jobs.values()) if (t.active) engine.fail(t, error);
      }
    }
    publish(permitted, token);
  }

  private void publish(boolean permitted, long token) {
    List<Transfer> snapshot = engine == null ? Collections.emptyList() : engine.snapshots();
    boolean active = engine != null && engine.hasWork();
    main.post(
        () -> {
          latest = snapshot;
          if (observer != null) observer.render(snapshot);
          TransferService current = service;
          if (current != null && token == revision) {
            if (active || exporting != null)
              current.update(snapshot, active && permitted, exporting == null ? -1 : percent);
            else {
              disconnect(current);
              current.finishIdle();
            }
          }
        });
  }

  void preview(String link, Uri uri, Preview callback) {
    io.execute(
        () -> {
          try {
            Transfer draft;
            byte[] bytes;
            if (uri == null) {
              draft = NativeSession.magnet(link);
              bytes = null;
            } else {
              if (!"content".equals(uri.getScheme())
                  || (getPackageName() + ".files").equals(uri.getAuthority()))
                throw new IOException("Use the document picker to select a torrent.");
              try (InputStream in = getContentResolver().openInputStream(uri)) {
                bytes = Store.bounded(in, Transfer.MAX_BYTES);
              }
              File temp = File.createTempFile("inspect-", ".torrent", getCacheDir());
              try {
                Store.put(temp, bytes);
                draft = NativeSession.inspect(temp);
              } finally {
                temp.delete();
              }
            }
            worker.execute(
                () -> {
                  if (engine == null) {
                    message("Storage unavailable.");
                    return;
                  }
                  try {
                    engine.check(draft);
                    main.post(() -> callback.ready(draft, bytes));
                  } catch (IOException e) {
                    message(reason(e));
                  }
                });
          } catch (Exception | LinkageError e) {
            message(reason(e));
          }
        });
  }

  void export(String id, Uri tree) {
    if (exporting != null) {
      message("A copy is already in progress.");
      return;
    }
    exporting = id;
    cancelled = false;
    percent = 0;
    command(
        true,
        e -> {
          Transfer t;
          try {
            t = e.require(id).copy();
            if (!t.complete) throw new IOException("Wait for the download to finish.");
          } catch (IOException ex) {
            exporting = null;
            throw ex;
          }
          io.execute(
              () -> {
                try {
                  Exporter.copy(
                      this,
                      store,
                      t,
                      tree,
                      value -> {
                        if (cancelled) throw new InterruptedIOException("Copy cancelled.");
                        percent = value;
                      });
                  message("Saved a copy of " + t.title);
                } catch (Exception ex) {
                  message(reason(ex));
                } finally {
                  exporting = null;
                  main.post(() -> command(false, ignored -> {}));
                }
              });
        });
  }

  static String reason(Throwable e) {
    if (e instanceof LinkageError)
      return "Could not load the native torrent library on this device.";
    String text = Transfer.clean(e.getMessage());
    return text.isEmpty() ? "Could not complete that action." : text;
  }

  @Override
  public void message(String text) {
    main.post(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
  }

  @Override
  public void finished(Transfer t) {
    main.post(() -> TransferService.completed(this, t));
  }
}
