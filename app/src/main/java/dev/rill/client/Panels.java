package dev.rill.client;

import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import java.util.List;

/** Activity base coordinating SAF pickers, notification permission, and modal bottom sheets. */
abstract class Panels extends Ui {
  String exportId;
  String detailId;
  String pendingDetail;
  private TransferDetailSheet detail;

  private ActivityResultLauncher<String[]> pickTorrentLauncher;
  private ActivityResultLauncher<Uri> exportFolderLauncher;
  private ActivityResultLauncher<String> notifyPermissionLauncher;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    pickTorrentLauncher =
        registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            uri -> {
              if (uri != null) {
                previewFile(uri);
              }
            });
    exportFolderLauncher =
        registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),
            tree -> {
              if (tree != null && exportId != null) {
                app.export(exportId, tree);
                exportId = null;
              }
            });
    notifyPermissionLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {});
  }

  /** Resets list filters so newly added transfers are visible. */
  abstract void showAll();

  /** Enqueues a starting command and requests {@code POST_NOTIFICATIONS} once on Android 13+. */
  void start(Rill.Command command) {
    app.command(true, command);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        && !app.prefs.getBoolean(Rill.PREF_ASKED, false)) {
      app.prefs.edit().putBoolean(Rill.PREF_ASKED, true).apply();
      notifyPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
    }
  }

  /** Opens file selection for waiting magnets, or pauses/resumes an existing transfer. */
  void toggleJob(Transfer t) {
    if (t.waiting()) {
      FileSelectionSheet.show(this, t, null, false);
    } else if (t.active) {
      app.command(false, e -> e.run(e.require(t.id), false));
    } else {
      start(e -> e.run(e.require(t.id), true));
    }
  }

  /** Launches the system document picker to open a local {@code .torrent} file. */
  void browse() {
    pickTorrentLauncher.launch(
        new String[] {"application/x-bittorrent", "application/octet-stream", "*/*"});
  }

  /** Starts folder selection to export {@code t}, or cancels an active export. */
  void saveCopy(Transfer t) {
    if (app.exporting(t.id)) {
      app.cancelCopy();
      return;
    }
    exportId = t.id;
    exportFolderLauncher.launch(null);
  }

  /** Parses a {@code .torrent} URI off-thread and opens {@link FileSelectionSheet}. */
  void previewFile(Uri uri) {
    app.preview(
        "",
        uri,
        (t, bytes) -> {
          if (!isFinishing() && !isDestroyed()) {
            FileSelectionSheet.show(this, t, bytes, true);
          }
        });
  }

  /** Opens {@link AddTorrentSheet} pre-populated with {@code initial} magnet text. */
  void addDialog(String initial) {
    AddTorrentSheet.show(this, initial);
  }

  /** Opens {@link SettingsSheet}. */
  void settings() {
    SettingsSheet.show(this);
  }

  /** Refreshes the open {@link TransferDetailSheet}, or opens a pending detail sheet on restore. */
  void updateDetail(List<Transfer> jobs) {
    if (pendingDetail != null) {
      String id = pendingDetail;
      pendingDetail = null;
      for (Transfer t : jobs) {
        if (t.id.equals(id)) {
          details(t);
          break;
        }
      }
    }
    if (detail == null) {
      return;
    }
    for (Transfer t : jobs) {
      if (t.id.equals(detailId)) {
        detail.bind(t);
        return;
      }
    }
    detail.dialog.dismiss();
  }

  /** Opens {@link TransferDetailSheet} for {@code t} and enables per-file progress tracking. */
  void details(Transfer t) {
    if (detail != null) {
      detail.dialog.dismiss();
    }
    detailId = t.id;
    detail = new TransferDetailSheet(this, t);
    app.command(false, e -> e.inspecting = t.id);
  }

  /** Clears the active detail sheet reference and stops per-file progress polling. */
  void onDetailDismissed(TransferDetailSheet sheet) {
    if (detail == sheet) {
      detail = null;
      detailId = null;
      app.command(false, e -> e.inspecting = null);
    }
  }
}
