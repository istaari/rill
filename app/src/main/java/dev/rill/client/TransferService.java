package dev.rill.client;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import java.util.List;

/** Foreground service managing active transfer notifications, wake lock, and Wi-Fi lock. */
public final class TransferService extends Service {
  private static final int ONGOING_ID = 101;
  private static final int ACCENT_COLOR = 0xFF006A59;
  private static final long WAKE_LOCK_TIMEOUT_MS = 600_000L;
  private static final long WAKE_LOCK_RENEW_MS = 480_000L;
  private static final long NOTIFY_THROTTLE_MS = 2000L;
  private static final String TRANSFERS = "transfers";
  private static final String DONE = "finished";
  private static final String PAUSE = "dev.rill.PAUSE";

  private PowerManager.WakeLock wake;
  private WifiManager.WifiLock wifiLock;
  private long wakeAcquiredAt;
  private Rill app;
  private long lastUpdate;

  /** Registers notification channels for ongoing transfers and completed downloads. */
  static void channels(Context c) {
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    nm.createNotificationChannel(
        new NotificationChannel(TRANSFERS, "Transfers", NotificationManager.IMPORTANCE_LOW));
    nm.createNotificationChannel(
        new NotificationChannel(
            DONE, "Completed downloads", NotificationManager.IMPORTANCE_DEFAULT));
  }

  private static Notification.Builder base(Context c, String channel) {
    Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return new Notification.Builder(c, channel)
        .setSmallIcon(R.drawable.notification)
        .setColor(ACCENT_COLOR)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE));
  }

  /** Posts a completion notification for {@code t} when notification permission is granted. */
  static void completed(Context c, Transfer t) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
      return;
    }
    Notification n =
        base(c, DONE)
            .setContentTitle("Download complete")
            .setContentText(t.title)
            .setAutoCancel(true)
            .build();
    c.getSystemService(NotificationManager.class).notify(t.id, 1, n);
  }

  @Override
  @SuppressWarnings("deprecation")
  public void onCreate() {
    super.onCreate();
    app = (Rill) getApplication();
    wake =
        getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Rill:transfer");
    wake.setReferenceCounted(false);
    WifiManager wm = getSystemService(WifiManager.class);
    if (wm != null) {
      int mode =
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
              ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
              : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
      wifiLock = wm.createWifiLock(mode, "Rill:wifi");
      wifiLock.setReferenceCounted(false);
    }
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    try {
      startForeground(
          ONGOING_ID,
          base(this, TRANSFERS)
              .setOngoing(true)
              .setContentTitle("Rill")
              .setContentText("Preparing transfers…")
              .build());
      lastUpdate = 0;
      app.connect(this, intent != null && PAUSE.equals(intent.getAction()));
    } catch (RuntimeException ex) {
      app.message("Android stopped transfers. Reopen Rill to continue.");
      stopSelf();
    }
    return START_NOT_STICKY;
  }

  /** Updates wake/Wi-Fi locks and throttles ongoing foreground notification refreshes. */
  void update(List<Transfer> jobs, boolean permitted, boolean onWifi, int copying) {
    long now = SystemClock.elapsedRealtime();
    boolean needWake = permitted || copying >= 0;
    if (needWake && (!wake.isHeld() || now - wakeAcquiredAt >= WAKE_LOCK_RENEW_MS)) {
      wake.acquire(WAKE_LOCK_TIMEOUT_MS);
      wakeAcquiredAt = now;
    } else if (!needWake && wake.isHeld()) {
      wake.release();
    }
    if (wifiLock != null) {
      if (permitted && onWifi && !wifiLock.isHeld()) {
        wifiLock.acquire();
      } else if ((!permitted || !onWifi) && wifiLock.isHeld()) {
        wifiLock.release();
      }
    }
    if (lastUpdate != 0 && now - lastUpdate < NOTIFY_THROTTLE_MS) {
      return;
    }
    lastUpdate = now;
    long down = 0;
    long up = 0;
    int count = 0;
    Transfer first = null;
    for (Transfer t : jobs) {
      if (t.active) {
        if (first == null) {
          first = t;
        }
        down += t.down;
        up += t.up;
        count++;
      }
    }
    String title = count == 1 ? first.title : count + " active transfers";
    String detail =
        permitted
            ? "↓ " + Transfer.rate(down) + "     ↑ " + Transfer.rate(up)
            : first == null ? "" : first.status();
    if (copying >= 0) {
      title = "Saving files · " + copying + "%";
      if (count == 0) {
        detail = "Copying to the selected folder";
      }
    }
    Notification.Builder b =
        base(this, TRANSFERS)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentText(detail);
    if (copying >= 0) {
      b.setProgress(100, copying, false);
    } else if (count == 1 && !first.complete) {
      b.setProgress(100, first.percent(), first.total == 0);
    }
    if (count > 0) {
      b.addAction(
          new Notification.Action.Builder(
                  null,
                  "Pause all",
                  PendingIntent.getService(
                      this,
                      1,
                      new Intent(this, TransferService.class).setAction(PAUSE),
                      PendingIntent.FLAG_IMMUTABLE))
              .build());
    }
    getSystemService(NotificationManager.class).notify(ONGOING_ID, b.build());
  }

  /** Releases locks, removes the foreground notification, and stops the service. */
  void finishIdle() {
    releaseLocks();
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
  }

  private void releaseLocks() {
    if (wake != null && wake.isHeld()) {
      wake.release();
    }
    if (wifiLock != null && wifiLock.isHeld()) {
      wifiLock.release();
    }
  }

  @Override
  public void onTimeout(int startId, int type) {
    app.cancelCopy();
    app.disconnect(this);
    finishIdle();
  }

  @Override
  public void onDestroy() {
    app.disconnect(this);
    releaseLocks();
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }
}
