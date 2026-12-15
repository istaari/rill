package dev.rill.client;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import java.util.List;

public final class TransferService extends Service {
  private static final int ONGOING = 101;
  private static final String TRANSFERS = "transfers", DONE = "finished", PAUSE = "dev.rill.PAUSE";
  private PowerManager.WakeLock wake;
  private Rill app;
  private long lastUpdate;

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
        .setColor(0xFF006A59)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE));
  }

  static void completed(Context c, Transfer t) {
    if (Build.VERSION.SDK_INT >= 33
        && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return;
    Notification n =
        base(c, DONE)
            .setContentTitle("Download complete")
            .setContentText(t.title)
            .setAutoCancel(true)
            .build();
    c.getSystemService(NotificationManager.class).notify(t.id, 1, n);
  }

  @Override
  public void onCreate() {
    super.onCreate();
    app = (Rill) getApplication();
    wake =
        getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Rill:transfer");
    wake.setReferenceCounted(false);
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    try {
      startForeground(
          ONGOING,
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

  void update(List<Transfer> jobs, boolean permitted, int copying) {
    if ((permitted || copying >= 0) && !wake.isHeld()) wake.acquire(600000L);
    else if (!permitted && copying < 0 && wake.isHeld()) wake.release();
    long now = SystemClock.elapsedRealtime();
    if (lastUpdate != 0 && now - lastUpdate < 2000) return;
    lastUpdate = now;
    long down = 0, up = 0;
    int count = 0;
    Transfer first = null;
    for (Transfer t : jobs)
      if (t.active) {
        if (first == null) first = t;
        down += t.down;
        up += t.up;
        count++;
      }
    String title = count == 1 ? first.title : count + " active transfers";
    String detail =
        permitted
            ? "↓ " + Transfer.rate(down) + "     ↑ " + Transfer.rate(up)
            : first == null ? "" : first.status();
    if (copying >= 0) {
      title = "Saving files · " + copying + "%";
      if (count == 0) detail = "Copying to the selected folder";
    }
    Notification.Builder b =
        base(this, TRANSFERS)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentText(detail);
    if (copying >= 0) b.setProgress(100, copying, false);
    else if (count == 1 && !first.complete) b.setProgress(100, first.percent(), first.total == 0);
    if (count > 0)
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
    getSystemService(NotificationManager.class).notify(ONGOING, b.build());
  }

  void finishIdle() {
    if (wake.isHeld()) wake.release();
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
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
    if (wake.isHeld()) wake.release();
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }
}
