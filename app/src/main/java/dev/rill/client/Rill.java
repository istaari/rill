package dev.rill.client;

import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Process-owned queue survives Activity recreation. Only the coordinator accesses live jobs. */
public final class Rill extends Application implements Engine.Listener {
  static final String PREF_WIFI = "wifi";
  static final String PREF_SEED = "seed";
  static final String PREF_SLOTS = "slots";
  static final String PREF_DOWN = "down";
  static final String PREF_UP = "up";
  static final String PREF_MALWARE_SHIELD = "malware_shield";
  static final String PREF_ASKED = "asked";

  private static final int DEFAULT_SLOTS = 3;
  private static final int KIB_TO_BYTES = 1024;
  private static final int WAKE_COALESCE_MS = 25;

  /** UI observer notified on the main thread whenever the transfer list snapshot updates. */
  interface Observer {
    void render(List<Transfer> list);
  }

  /** Serialized operation executed against the {@link Engine} on the coordinator thread. */
  interface Command {
    void apply(Engine engine) throws IOException;
  }

  /** Callback invoked on the main thread when a magnet or {@code .torrent} preview is ready. */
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
  private final AtomicLong revision = new AtomicLong();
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
    registerNetworkMonitor();
    worker.execute(
        () -> {
          try {
            store = new Store(getFilesDir());
            engine = new Engine(store, this, false);
          } catch (Exception failure) {
            message(reason(failure));
          }
          publish(false, false, -1);
        });
  }

  private void registerNetworkMonitor() {
    if (networks == null) {
      return;
    }
    try {
      networks.registerDefaultNetworkCallback(
          new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
              if (running()) {
                worker.execute(() -> cycle(revision.get()));
              }
            }

            @Override
            public void onLost(Network network) {
              if (running()) {
                worker.execute(() -> cycle(revision.get()));
              }
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
              if (running()) {
                worker.execute(() -> cycle(revision.get()));
              }
            }
          });
    } catch (RuntimeException ignored) {
      // One-second ticker remains active as fallback.
    }
  }

  /**
   * Registers {@code next} to receive transfer snapshots and immediately delivers the latest one.
   */
  void observe(Observer next) {
    observer = next;
    if (next != null && latest != null) {
      next.render(latest);
    }
  }

  /** Unregisters {@code old} if it is still the active observer. */
  void forget(Observer old) {
    if (observer == old) {
      observer = null;
    }
  }

  /** Returns {@code true} while {@link TransferService} is bound and active. */
  boolean running() {
    return service != null;
  }

  /** Returns {@code true} if {@code id} is currently being exported to a SAF folder. */
  boolean exporting(String id) {
    return id.equals(exporting);
  }

  /** Returns the current SAF export progress percentage ({@code 0..100}). */
  int exportPercent() {
    return percent;
  }

  /** Signals any in-flight SAF folder export to cancel at the next progress check. */
  void cancelCopy() {
    cancelled = true;
  }

  /** Starts {@link TransferService} in the foreground if not already running. */
  void launch() {
    if (running()) {
      return;
    }
    try {
      startForegroundService(new Intent(this, TransferService.class));
    } catch (RuntimeException error) {
      message("Android could not start transfers. Reopen Rill to retry.");
    }
  }

  /** Enqueues {@code command} on the coordinator thread and optionally starts the service. */
  void command(boolean start, Command command) {
    long token = revision.incrementAndGet();
    worker.execute(
        () -> {
          try {
            if (engine == null) {
              throw new IOException("Storage unavailable.");
            }
            command.apply(engine);
          } catch (Exception | LinkageError ex) {
            message(reason(ex));
          }
          cycle(token);
        });
    if (start) {
      launch();
    }
  }

  /** Attaches {@code current} to the coordinator and starts the 1-second tick loop. */
  void connect(TransferService current, boolean pause) {
    service = current;
    if (ticker != null) {
      ticker.cancel(false);
    }
    command(
        false,
        e -> {
          if (pause) {
            e.all(false);
          }
        });
    ticker =
        worker.scheduleWithFixedDelay(
            () -> {
              if (service == current) {
                cycle(revision.get());
              }
            },
            1,
            1,
            TimeUnit.SECONDS);
  }

  /** Detaches {@code old}, stops the tick loop, and closes the native session if idle. */
  void disconnect(TransferService old) {
    if (service != old) {
      return;
    }
    service = null;
    revision.incrementAndGet();
    if (ticker != null) {
      ticker.cancel(false);
    }
    ticker = null;
    worker.execute(
        () -> {
          if (engine == null || running()) {
            return;
          }
          try {
            engine.close();
          } catch (IOException ex) {
            message(reason(ex));
          }
        });
  }

  /** Coalesces bursts of native alerts into a scheduled coordinator cycle. */
  @Override
  public void wake() {
    // Coalesce bursts of native alerts. The one-second ticker remains the fallback.
    if (!wakePosted.compareAndSet(false, true)) {
      return;
    }
    worker.schedule(
        () -> {
          wakePosted.set(false);
          if (running()) {
            cycle(revision.get());
          }
        },
        WAKE_COALESCE_MS,
        TimeUnit.MILLISECONDS);
  }

  private void cycle(long token) {
    boolean permitted = false;
    boolean onWifi = false;
    try {
      if (engine != null) {
        engine.seed = prefs.getBoolean(PREF_SEED, false);
        engine.slots = prefs.getInt(PREF_SLOTS, DEFAULT_SLOTS);
        engine.downLimit = prefs.getInt(PREF_DOWN, 0) * KIB_TO_BYTES;
        engine.upLimit = prefs.getInt(PREF_UP, 0) * KIB_TO_BYTES;
        engine.malwareShield = prefs.getBoolean(PREF_MALWARE_SHIELD, true);
        Network net = networks == null ? null : networks.getActiveNetwork();
        NetworkCapabilities caps = net == null ? null : networks.getNetworkCapabilities(net);
        onWifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        String blocked = null;
        if (!running()) {
          blocked = "Starting";
        } else if (caps == null
            || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
          blocked = "Waiting for network";
        } else if (prefs.getBoolean(PREF_WIFI, false) && !onWifi) {
          blocked = "Waiting for Wi-Fi";
        }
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
          // Best-effort cleanup after failure.
        }
        for (Transfer t : engine.jobs.values()) {
          if (t.active) {
            engine.fail(t, error);
          }
        }
      }
    }
    publish(permitted, onWifi, token);
  }

  private void publish(boolean permitted, boolean onWifi, long token) {
    List<Transfer> snapshot = engine == null ? Collections.emptyList() : engine.snapshots();
    boolean active = engine != null && engine.hasWork();
    main.post(
        () -> {
          latest = snapshot;
          if (observer != null) {
            observer.render(snapshot);
          }
          TransferService current = service;
          if (current != null && token == revision.get()) {
            if (active || exporting != null) {
              current.update(
                  snapshot, active && permitted, onWifi, exporting == null ? -1 : percent);
            } else {
              disconnect(current);
              current.finishIdle();
            }
          }
        });
  }

  /**
   * Parses a magnet link or {@code .torrent} content URI off the main thread for file selection.
   */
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
                  || (getPackageName() + ".files").equals(uri.getAuthority())) {
                throw new IOException("Use the document picker to select a torrent.");
              }
              try (InputStream in = getContentResolver().openInputStream(uri)) {
                bytes = Store.bounded(in, Transfer.MAX_BYTES);
              }
              FileSecurity.validateTorrentBytes(bytes);
              File temp = File.createTempFile("inspect-", ".torrent", getCacheDir());
              try {
                Store.put(temp, bytes);
                draft = NativeSession.inspect(temp);
              } finally {
                Files.deleteIfExists(temp.toPath());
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

  /**
   * Exports completed transfer {@code id} into the SAF {@code tree} on the background I/O thread.
   */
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
            if (!t.complete) {
              throw new IOException("Wait for the download to finish.");
            }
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
                        if (cancelled) {
                          throw new InterruptedIOException("Copy cancelled.");
                        }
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

  /** Converts an exception or {@link LinkageError} into a concise user-facing error message. */
  static String reason(Throwable e) {
    if (e instanceof LinkageError) {
      return "Could not load the native torrent library on this device.";
    }
    String text = Transfer.clean(e.getMessage());
    return text.isEmpty() ? "Could not complete that action." : text;
  }

  /** Posts a toast message to the main thread. */
  @Override
  public void message(String text) {
    main.post(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
  }

  /** Posts a completion notification for {@code t} on the main thread. */
  @Override
  public void finished(Transfer t) {
    main.post(() -> TransferService.completed(this, t));
  }
}
