package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import java.io.File;
import java.io.IOException;

/** Bottom sheet displaying live transfer stats, file progress, export, and removal actions. */
final class TransferDetailSheet {
  final BottomSheetDialog dialog;
  private final Panels panels;
  private final TextView name;
  private final TextView status;
  private final TextView numbers;
  private final TextView securityBanner;
  private final TextView filesTitle;
  private final MaterialButton toggle;
  private final MaterialButton edit;
  private final MaterialButton save;
  private final LinearProgressIndicator meter;
  private final RecyclerView list;
  private final FilesAdapter files;
  private Transfer current;

  /** Creates and displays the detail bottom sheet for {@code t}. */
  TransferDetailSheet(Panels panels, Transfer t) {
    this.panels = panels;
    this.current = t;
    LinearLayout body = panels.stack();
    panels.gap(body, 4);

    name = panels.text("", 18, panels.ink, true);
    status = panels.text("", 14, panels.accent, true);
    numbers = panels.text("", 14, panels.muted, false);
    numbers.setLineSpacing(panels.dp(4), 1);
    securityBanner = panels.badge("", panels.red, panels.redTint);
    securityBanner.setVisibility(View.GONE);
    filesTitle = panels.text("", 15, panels.ink, true);
    meter = panels.progressBar();

    body.addView(name);
    panels.gap(body, 6);
    body.addView(status);
    panels.gap(body, 10);
    body.addView(meter, MATCH_PARENT, WRAP_CONTENT);
    panels.gap(body, 10);
    body.addView(numbers);
    panels.gap(body, 8);
    body.addView(securityBanner, panels.fill());
    panels.gap(body, 12);

    LinearLayout buttons = panels.row();
    toggle = panels.primaryButton("", 0, v -> panels.toggleJob(current));
    edit =
        panels.tonalButton(
            "Choose files", 0, v -> FileSelectionSheet.show(panels, current, null, false));
    buttons.addView(toggle, panels.flex());
    panels.gap(buttons, 8);
    buttons.addView(edit, panels.flex());
    body.addView(buttons, panels.fill());
    panels.gap(body, 14);

    body.addView(filesTitle);
    panels.gap(body, 6);

    list = new RecyclerView(panels);
    list.setLayoutManager(new LinearLayoutManager(panels));
    files = new FilesAdapter();
    list.setAdapter(files);
    body.addView(list, MATCH_PARENT, 0);
    panels.gap(body, 10);

    save =
        panels.tonalButton(
            "Save files to folder", R.drawable.folder, v -> panels.saveCopy(current));
    body.addView(save, panels.fill());
    panels.gap(body, 8);

    LinearLayout other = panels.row();
    MaterialButton remove = panels.outlinedButton("Remove", 0, v -> confirmRemoval(current));
    remove.setTextColor(panels.red);
    other.addView(remove);
    panels.spacer(other);
    other.addView(panels.outlinedButton("More", R.drawable.more, v -> extras(v, current)));
    body.addView(other, panels.fill());

    dialog = panels.bottomSheet("Transfer details", body);
    dialog.setOnDismissListener(d -> panels.onDetailDismissed(this));
    bind(t);
  }

  /** Binds the latest {@link Transfer} snapshot to the detail sheet views and file list. */
  void bind(Transfer t) {
    current = t;
    name.setText(t.title);
    status.setText(
        t.error.isEmpty()
            ? t.status() + (t.total > 0 ? "  ·  " + t.percent() + "%" : "")
            : t.error);
    status.setTextColor(t.error.isEmpty() ? panels.accent : panels.red);
    if (t.active && t.total == 0) {
      meter.setIndeterminate(true);
    } else {
      meter.setIndeterminate(false);
      meter.setProgress(t.percent(), true);
    }

    String size =
        t.total == 0 ? "Size unknown" : Transfer.bytes(t.done) + " of " + Transfer.bytes(t.total);
    String amount = size + (t.down > 0 && !t.complete ? "   ·   " + t.eta() + " left" : "");
    numbers.setText(
        panels.getString(
            R.string.transfer_stats,
            amount,
            Transfer.rate(t.down),
            Transfer.rate(t.up),
            Transfer.bytes(t.uploaded),
            panels.getResources().getQuantityString(R.plurals.peers, t.peers, t.peers),
            panels.getResources().getQuantityString(R.plurals.seeds, t.seeds, t.seeds),
            panels.getResources().getQuantityString(R.plurals.trackers, t.trackers, t.trackers),
            t.privateTorrent ? "   ·   Private" : ""));

    if (t.hasRiskyFiles() && !t.allowRiskyFiles) {
      securityBanner.setVisibility(View.VISIBLE);
      securityBanner.setText(
          panels.getString(
              R.string.security_warning_summary, t.blockedCount(), t.suspiciousCount()));
    } else {
      securityBanner.setVisibility(View.GONE);
    }

    toggle.setText(
        t.waiting()
            ? "Choose files"
            : t.active ? "Pause" : !t.error.isEmpty() ? "Retry" : t.complete ? "Seed" : "Resume");
    edit.setVisibility(t.parts.isEmpty() || t.waiting() ? View.GONE : View.VISIBLE);
    filesTitle.setText(
        t.parts.isEmpty()
            ? "Waiting for metadata"
            : panels.getString(
                R.string.file_list_title,
                t.selected.cardinality(),
                t.parts.size(),
                t.complete ? "  ·  Tap to open" : ""));
    int maxH =
        Math.min(
            panels.dp(60) * Math.min(t.parts.size(), 6),
            Math.max(
                panels.dp(86),
                Math.round(panels.getResources().getDisplayMetrics().heightPixels * 0.34f)));
    list.getLayoutParams().height = maxH;
    list.requestLayout();
    files.notifyDataSetChanged();
    save.setVisibility(t.complete ? View.VISIBLE : View.GONE);
    save.setText(
        panels.app.exporting(t.id)
            ? "Cancel copy · " + panels.app.exportPercent() + "%"
            : "Save files to folder");
  }

  private void fileActions(Transfer t, Transfer.Part p) {
    if (!t.complete || !t.selected.get(p.index)) {
      panels.app.message(
          t.selected.get(p.index)
              ? "Open files after the download finishes."
              : "This file is skipped.");
      return;
    }
    if ((t.isContentBlocked(p.index) || p.security.isBlocked()) && !t.allowRiskyFiles) {
      panels.app.message("Blocked by Security Shield: potentially dangerous file.");
      return;
    }
    String mime = Exporter.mime(p.name());
    if (FileSecurity.isBlockedMimeForOpen(mime, p.name()) && !t.allowRiskyFiles) {
      panels.app.message("Opening executable or installer files is blocked by Security Shield.");
      return;
    }
    new MaterialAlertDialogBuilder(panels)
        .setTitle(Transfer.clean(p.name()))
        .setItems(
            new String[] {"Open", "Share"},
            (d, opt) -> {
              try {
                File file = panels.app.store.ready(t, p);
                Uri uri =
                    FileProvider.getUriForFile(panels, panels.getPackageName() + ".files", file);
                Intent intent = new Intent(opt == 0 ? Intent.ACTION_VIEW : Intent.ACTION_SEND);
                if (opt == 0) {
                  intent.setDataAndType(uri, mime);
                } else {
                  intent.setType(mime);
                  intent.putExtra(Intent.EXTRA_STREAM, uri);
                }
                intent.setClipData(ClipData.newRawUri("File", uri));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                panels.startActivity(
                    Intent.createChooser(intent, opt == 0 ? "Open file" : "Share file"));
              } catch (IOException | RuntimeException e) {
                panels.app.message(Rill.reason(e));
              }
            })
        .show();
  }

  private void extras(View anchor, Transfer t) {
    PopupMenu menu = new PopupMenu(panels, anchor);
    menu.getMenu()
        .add("Copy info hash")
        .setOnMenuItemClickListener(
            i -> {
              ClipboardManager cm = panels.getSystemService(ClipboardManager.class);
              if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Info hash", t.hash()));
              }
              if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                panels.app.message("Info hash copied.");
              }
              return true;
            });
    if (t.active) {
      menu.getMenu()
          .add("Find more peers")
          .setOnMenuItemClickListener(
              i -> {
                panels.app.command(false, e -> e.reannounce(e.require(t.id)));
                return true;
              });
    }
    if (!t.parts.isEmpty() && !t.waiting()) {
      menu.getMenu()
          .add("Recheck & resume")
          .setOnMenuItemClickListener(
              i -> {
                if (panels.app.exporting(t.id)) {
                  panels.app.message("Wait for the copy to finish.");
                } else {
                  panels.start(e -> e.recheck(e.require(t.id)));
                }
                return true;
              });
    }
    menu.show();
  }

  private void confirmRemoval(Transfer t) {
    if (panels.app.exporting(t.id)) {
      panels.app.message("Cancel the copy before removing this transfer.");
      return;
    }
    MaterialAlertDialogBuilder d =
        new MaterialAlertDialogBuilder(panels)
            .setTitle("Remove transfer?")
            .setMessage(
                "This deletes Rill's copy of \""
                    + t.title
                    + "\" and its progress. Files saved to another folder stay there.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Delete",
                (dialogInterface, which) ->
                    panels.app.command(
                        false,
                        e -> {
                          if (panels.app.exporting(t.id)) {
                            throw new IOException("A copy is in progress.");
                          }
                          e.remove(e.require(t.id));
                          NotificationManager nm =
                              panels.getSystemService(NotificationManager.class);
                          if (nm != null) {
                            nm.cancel(t.id, 1);
                          }
                        }));
    if (t.complete) {
      d.setNeutralButton("Save first", (dialogInterface, which) -> panels.saveCopy(t));
    }
    d.show();
  }

  private final class FilesAdapter extends RecyclerView.Adapter<FilesAdapter.Holder> {
    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
      TextView label = panels.text("", 14, panels.ink, false);
      label.setLayoutParams(new RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
      label.setPadding(0, panels.dp(9), 0, panels.dp(9));
      label.setBackground(panels.ripple(0, 8));
      return new Holder(label);
    }

    @Override
    public void onBindViewHolder(Holder h, int i) {
      Transfer.Part p = current.parts.get(i);
      boolean wanted = current.selected.get(p.index);
      boolean blocked = current.isContentBlocked(p.index) || p.security.isBlocked();
      String caption = Transfer.bytes(p.size);
      if (blocked && !current.allowRiskyFiles) {
        caption += " · Blocked";
      } else if (!wanted) {
        caption += " · Skipped";
      } else if (!current.complete
          && current.progress != null
          && p.index < current.progress.length
          && p.size > 0) {
        caption += " · " + (int) (100d * current.progress[p.index] / p.size) + "%";
      }
      h.label.setText(panels.getString(R.string.file_summary, Transfer.clean(p.path), caption));
      int color =
          blocked && !current.allowRiskyFiles ? panels.red : wanted ? panels.ink : panels.muted;
      h.label.setTextColor(color);
      h.label.setCompoundDrawablesRelative(
          panels.icon(R.drawable.file, wanted && !blocked ? panels.accent : color, 20),
          null,
          wanted && current.complete && (!blocked || current.allowRiskyFiles)
              ? panels.icon(R.drawable.arrow, panels.muted, 18)
              : null,
          null);
      h.label.setCompoundDrawablePadding(panels.dp(9));
      h.label.setOnClickListener(v -> fileActions(current, p));
    }

    @Override
    public int getItemCount() {
      return current.parts.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
      final TextView label;

      Holder(TextView label) {
        super(label);
        this.label = label;
      }
    }
  }
}
