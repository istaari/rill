package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.text.InputFilter;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

abstract class Panels extends Ui {
  private static final int PICK = 11, EXPORT = 12, NOTIFICATIONS = 13;
  String exportId, detailId, pendingDetail;
  private Detail detail;

  abstract void showAll();

  void start(Rill.Command command) {
    app.command(true, command);
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        && !app.prefs.getBoolean("asked", false)) {
      app.prefs.edit().putBoolean("asked", true).apply();
      requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
    }
  }

  void toggleJob(Transfer t) {
    if (t.waiting()) selectFiles(t, null, false);
    else if (t.active) app.command(false, e -> e.run(e.require(t.id), false));
    else start(e -> e.run(e.require(t.id), true));
  }

  void browse() {
    picker(
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*"),
        PICK);
  }

  private void saveCopy(Transfer t) {
    if (app.exporting(t.id)) {
      app.cancelCopy();
      return;
    }
    exportId = t.id;
    picker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), EXPORT);
  }

  private void picker(Intent intent, int code) {
    try {
      startActivityForResult(intent, code);
    } catch (ActivityNotFoundException ex) {
      app.message("No document picker installed.");
    }
  }

  @Override
  protected void onActivityResult(int code, int result, Intent input) {
    super.onActivityResult(code, result, input);
    if (result != RESULT_OK || input == null || input.getData() == null) return;
    if (code == PICK) previewFile(input.getData());
    else if (code == EXPORT && exportId != null) {
      app.export(exportId, input.getData());
      exportId = null;
    }
  }

  void previewFile(Uri uri) {
    app.preview(
        "",
        uri,
        (t, bytes) -> {
          if (!isFinishing() && !isDestroyed()) selectFiles(t, bytes, true);
        });
  }

  void addDialog(String initial) {
    LinearLayout body = stack();
    EditText link = field("magnet:?xt=urn:btih:…", initial);
    link.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_VARIATION_URI
            | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    link.setMinLines(2);
    link.setMaxLines(4);
    link.setFilters(new InputFilter[] {new InputFilter.LengthFilter(16000)});
    gap(body, 9);
    body.addView(text("Magnet link", 14, muted, true));
    gap(body, 7);
    body.addView(link, fill());
    gap(body, 4);
    CheckBox select = toggle("Choose files before downloading", false);
    body.addView(select);
    gap(body, 8);
    Dialog d = sheet("Add torrent", body);
    body.addView(
        action(
            "Add magnet",
            R.drawable.add,
            true,
            v -> {
              String value = link.getText().toString().trim();
              if (value.isEmpty()) {
                link.setError("Enter a magnet link");
                return;
              }
              app.preview(
                  value,
                  null,
                  (draft, ignored) -> {
                    if (!d.isShowing() || isDestroyed()) return;
                    d.dismiss();
                    draft.choose = select.isChecked();
                    showAll();
                    start(e -> e.add(draft, null));
                  });
            }),
        fill());
    gap(body, 10);
    body.addView(
        action(
            "Open .torrent file",
            R.drawable.folder,
            false,
            v -> {
              d.dismiss();
              browse();
            }),
        fill());
    gap(body, 15);
    body.addView(
        text(
            "Peers can see your IP address. Rill uploads pieces while downloading.",
            13,
            muted,
            false));
  }

  private int listHeight(int n) {
    return Math.min(
        dp(68) * Math.min(n, 6),
        Math.max(dp(86), Math.round(getResources().getDisplayMetrics().heightPixels * .36f)));
  }

  void selectFiles(Transfer t, byte[] metadata, boolean adding) {
    if (t.parts.isEmpty()) {
      app.message("Waiting for file information.");
      return;
    }
    BitSet choice = (BitSet) t.selected.clone();
    LinearLayout body = stack();
    gap(body, 8);
    TextView name = text(t.title, 16, ink, true);
    limit(name, 2);
    body.addView(name);
    LinearLayout controls = row();
    TextView summary = text("", 13, muted, true);
    controls.addView(summary, flex());
    ListView fileList = new InnerList();
    fileList.setDividerHeight(0);
    Runnable update =
        () -> {
          long total = 0;
          for (Transfer.Part p : t.parts) if (choice.get(p.index)) total += p.size;
          summary.setText(
              getString(
                  R.string.selection_summary,
                  choice.cardinality(),
                  t.parts.size(),
                  Transfer.bytes(total)));
        };
    BaseAdapter adapter =
        new BaseAdapter() {
          @Override
          public int getCount() {
            return t.parts.size();
          }

          @Override
          public Transfer.Part getItem(int i) {
            return t.parts.get(i);
          }

          @Override
          public long getItemId(int i) {
            return i;
          }

          @Override
          public View getView(int i, View old, ViewGroup parent) {
            Transfer.Part p = getItem(i);
            CheckBox check = old == null ? toggle("", false) : (CheckBox) old;
            check.setOnCheckedChangeListener(null);
            check.setChecked(choice.get(p.index));
            check.setText(
                getString(R.string.file_summary, Transfer.clean(p.path), Transfer.bytes(p.size)));
            check.setTextSize(14);
            check.setPaddingRelative(dp(9), dp(8), 0, dp(8));
            check.setOnCheckedChangeListener(
                (box, on) -> {
                  choice.set(p.index, on);
                  update.run();
                });
            return check;
          }
        };
    fileList.setAdapter(adapter);
    controls.addView(
        action(
            "All",
            0,
            false,
            v -> {
              for (Transfer.Part p : t.parts) choice.set(p.index);
              adapter.notifyDataSetChanged();
              update.run();
            }));
    gap(controls, 5);
    controls.addView(
        action(
            "None",
            0,
            false,
            v -> {
              choice.clear();
              adapter.notifyDataSetChanged();
              update.run();
            }));
    update.run();
    gap(body, 8);
    body.addView(controls);
    body.addView(fileList, MATCH_PARENT, listHeight(t.parts.size()));
    CheckBox sequential = toggle("Download sequentially", t.sequential);
    body.addView(sequential);
    body.addView(text("Available on device · " + freeSpace(), 13, muted, false));
    gap(body, 12);
    Dialog dialog = sheet(adding ? "Add torrent" : "Choose files", body);
    body.addView(
        action(
            adding ? "Download" : "Apply & start",
            R.drawable.download,
            true,
            v -> {
              Transfer chosen = t.copy();
              try {
                chosen.select(choice);
              } catch (IllegalArgumentException ex) {
                app.message(ex.getMessage());
                return;
              }
              chosen.sequential = sequential.isChecked();
              if (app.exporting(t.id)) {
                app.message("Wait for the copy to finish.");
                return;
              }
              dialog.dismiss();
              if (adding) {
                showAll();
                start(e -> e.add(chosen, metadata));
              } else start(e -> e.choose(e.require(t.id), chosen.selected, chosen.sequential));
            }),
        fill());
  }

  void updateDetail(List<Transfer> jobs) {
    if (pendingDetail != null) {
      String id = pendingDetail;
      pendingDetail = null;
      for (Transfer t : jobs)
        if (t.id.equals(id)) {
          details(t);
          break;
        }
    }
    if (detail == null) return;
    for (Transfer t : jobs)
      if (t.id.equals(detailId)) {
        detail.bind(t);
        return;
      }
    detail.dialog.dismiss();
  }

  void details(Transfer t) {
    if (detail != null) detail.dialog.dismiss();
    detailId = t.id;
    detail = new Detail(t);
    app.command(false, e -> e.inspecting = t.id);
  }

  private final class Detail {
    final Dialog dialog;
    final TextView name = text("", 18, ink, true),
        status = text("", 14, accent, true),
        numbers = text("", 14, muted, false);
    final TextView filesTitle = text("", 15, ink, true), toggle, save, edit;
    final Meter meter = new Meter();
    final ListView list = new InnerList();
    final FilesAdapter files = new FilesAdapter();
    Transfer current;

    Detail(Transfer t) {
      current = t;
      LinearLayout body = stack();
      gap(body, 5);
      body.addView(name);
      gap(body, 8);
      body.addView(status);
      gap(body, 10);
      body.addView(meter, MATCH_PARENT, dp(7));
      gap(body, 10);
      numbers.setLineSpacing(dp(4), 1);
      body.addView(numbers);
      gap(body, 12);
      LinearLayout buttons = row();
      toggle = action("", 0, true, v -> toggleJob(current));
      edit = action("Choose files", 0, false, v -> selectFiles(current, null, false));
      buttons.addView(toggle, flex());
      gap(buttons, 8);
      buttons.addView(edit, flex());
      body.addView(buttons);
      gap(body, 12);
      body.addView(filesTitle);
      list.setAdapter(files);
      list.setDividerHeight(0);
      list.setOnItemClickListener((a, v, pos, id) -> fileActions(current, files.getItem(pos)));
      body.addView(list, MATCH_PARENT, 0);
      gap(body, 10);
      save = action("Save files", R.drawable.folder, false, v -> saveCopy(current));
      body.addView(save, fill());
      gap(body, 8);
      LinearLayout other = row();
      TextView remove = action("Remove", 0, false, v -> confirmRemoval(current));
      remove.setTextColor(red);
      remove.setBackground(ripple(surface, 14));
      other.addView(remove);
      spacer(other);
      other.addView(action("More", R.drawable.more, false, v -> extras(v, current)));
      body.addView(other);
      dialog = sheet("Transfer details", body);
      dialog.setOnDismissListener(
          d -> {
            if (detail == this) {
              detail = null;
              detailId = null;
              app.command(false, e -> e.inspecting = null);
            }
          });
      bind(t);
    }

    void bind(Transfer t) {
      current = t;
      name.setText(t.title);
      status.setText(
          t.error.isEmpty()
              ? t.status() + (t.total > 0 ? "  ·  " + t.percent() + "%" : "")
              : t.error);
      status.setTextColor(t.error.isEmpty() ? accent : red);
      meter.set(t.percent());
      String size =
          t.total == 0 ? "Size unknown" : Transfer.bytes(t.done) + " of " + Transfer.bytes(t.total);
      String amount = size + (t.down > 0 && !t.complete ? "   ·   " + t.eta() + " left" : "");
      numbers.setText(
          getString(
              R.string.transfer_stats,
              amount,
              Transfer.rate(t.down),
              Transfer.rate(t.up),
              Transfer.bytes(t.uploaded),
              getResources().getQuantityString(R.plurals.peers, t.peers, t.peers),
              getResources().getQuantityString(R.plurals.seeds, t.seeds, t.seeds),
              getResources().getQuantityString(R.plurals.trackers, t.trackers, t.trackers),
              t.privateTorrent ? "   ·   Private" : ""));
      toggle.setText(
          t.waiting()
              ? "Choose files"
              : t.active ? "Pause" : !t.error.isEmpty() ? "Retry" : t.complete ? "Seed" : "Resume");
      edit.setVisibility(t.parts.isEmpty() || t.waiting() ? View.GONE : View.VISIBLE);
      filesTitle.setText(
          t.parts.isEmpty()
              ? "Waiting for metadata"
              : getString(
                  R.string.file_list_title,
                  t.selected.cardinality(),
                  t.parts.size(),
                  t.complete ? "  ·  Tap to open" : ""));
      list.getLayoutParams().height = listHeight(t.parts.size());
      list.requestLayout();
      files.notifyDataSetChanged();
      save.setVisibility(t.complete ? View.VISIBLE : View.GONE);
      save.setText(
          app.exporting(t.id)
              ? "Cancel copy · " + app.exportPercent() + "%"
              : "Save files to folder");
    }

    final class FilesAdapter extends BaseAdapter {
      @Override
      public int getCount() {
        return current.parts.size();
      }

      @Override
      public Transfer.Part getItem(int index) {
        return current.parts.get(index);
      }

      @Override
      public long getItemId(int index) {
        return index;
      }

      @Override
      public View getView(int i, View old, ViewGroup parent) {
        Transfer.Part p = getItem(i);
        TextView label = old == null ? text("", 14, ink, false) : (TextView) old;
        label.setPadding(0, dp(9), 0, dp(9));
        boolean wanted = current.selected.get(p.index);
        String caption = Transfer.bytes(p.size);
        if (!wanted) caption += " · Skipped";
        else if (!current.complete
            && current.progress != null
            && p.index < current.progress.length
            && p.size > 0)
          caption += " · " + (int) (100d * current.progress[p.index] / p.size) + "%";
        label.setText(getString(R.string.file_summary, Transfer.clean(p.path), caption));
        label.setTextColor(wanted ? ink : muted);
        label.setCompoundDrawablesRelative(
            icon(R.drawable.file, wanted ? accent : muted, 20),
            null,
            wanted && current.complete ? icon(R.drawable.arrow, muted, 18) : null,
            null);
        label.setCompoundDrawablePadding(dp(9));
        return label;
      }
    }
  }

  private void fileActions(Transfer t, Transfer.Part p) {
    if (!t.complete || !t.selected.get(p.index)) {
      app.message(
          t.selected.get(p.index)
              ? "Open files after the download finishes."
              : "This file is skipped.");
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle(Transfer.clean(p.name()))
        .setItems(
            new String[] {"Open", "Share"},
            (d, opt) -> {
              try {
                File file = app.store.ready(t, p);
                Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file);
                Intent intent = new Intent(opt == 0 ? Intent.ACTION_VIEW : Intent.ACTION_SEND);
                if (opt == 0) intent.setDataAndType(uri, Exporter.mime(p.name()));
                else {
                  intent.setType(Exporter.mime(p.name()));
                  intent.putExtra(Intent.EXTRA_STREAM, uri);
                }
                intent.setClipData(ClipData.newRawUri("File", uri));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(intent, opt == 0 ? "Open file" : "Share file"));
              } catch (IOException | RuntimeException e) {
                app.message(Rill.reason(e));
              }
            })
        .show();
  }

  private void extras(View anchor, Transfer t) {
    PopupMenu menu = new PopupMenu(this, anchor);
    menu.getMenu()
        .add("Copy info hash")
        .setOnMenuItemClickListener(
            i -> {
              getSystemService(ClipboardManager.class)
                  .setPrimaryClip(ClipData.newPlainText("Info hash", t.hash()));
              if (Build.VERSION.SDK_INT < 33) app.message("Info hash copied.");
              return true;
            });
    if (t.active)
      menu.getMenu()
          .add("Find more peers")
          .setOnMenuItemClickListener(
              i -> {
                app.command(false, e -> e.reannounce(e.require(t.id)));
                return true;
              });
    if (!t.parts.isEmpty() && !t.waiting())
      menu.getMenu()
          .add("Recheck & resume")
          .setOnMenuItemClickListener(
              i -> {
                if (app.exporting(t.id)) app.message("Wait for the copy to finish.");
                else start(e -> e.recheck(e.require(t.id)));
                return true;
              });
    menu.show();
  }

  private void confirmRemoval(Transfer t) {
    if (app.exporting(t.id)) {
      app.message("Cancel the copy before removing this transfer.");
      return;
    }
    AlertDialog.Builder d =
        new AlertDialog.Builder(this)
            .setTitle("Remove transfer?")
            .setMessage(
                "This deletes Rill’s copy of “"
                    + t.title
                    + "” and its progress. Files saved to another folder stay there.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Delete",
                (dialog, which) ->
                    app.command(
                        false,
                        e -> {
                          if (app.exporting(t.id)) throw new IOException("A copy is in progress.");
                          e.remove(e.require(t.id));
                          getSystemService(NotificationManager.class).cancel(t.id, 1);
                        }));
    if (t.complete) d.setNeutralButton("Save first", (dialog, which) -> saveCopy(t));
    d.show();
  }

  private EditText number(LinearLayout body, String name, String key, int initial) {
    LinearLayout line = row();
    line.addView(text(name, 15, ink, false), flex());
    EditText field = field("0", Integer.toString(app.prefs.getInt(key, initial)));
    field.setInputType(InputType.TYPE_CLASS_NUMBER);
    field.setGravity(Gravity.END);
    field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(7)});
    field.setContentDescription(name);
    line.addView(field, dp(108), WRAP_CONTENT);
    body.addView(line);
    gap(body, 7);
    return field;
  }

  private int value(EditText field) {
    String text = field.getText().toString();
    return text.isEmpty() ? 0 : Integer.parseInt(text);
  }

  void settings() {
    LinearLayout body = stack();
    CheckBox wifi = toggle("Wi-Fi only", app.prefs.getBoolean("wifi", false));
    CheckBox seed = toggle("Keep seeding after completion", app.prefs.getBoolean("seed", false));
    body.addView(wifi);
    body.addView(seed);
    body.addView(
        text(
            "Applies when a download finishes. You can also start or pause seeding in transfer"
                + " details.",
            13,
            muted,
            false));
    gap(body, 16);
    EditText slots = number(body, "Active downloads", "slots", 3);
    EditText down = number(body, "Download KiB/s", "down", 0);
    EditText up = number(body, "Upload KiB/s", "up", 0);
    body.addView(
        text("Use 0 for unlimited speed. Choose 1–10 active downloads.", 13, muted, false));
    gap(body, 16);
    body.addView(text("Storage", 16, ink, true));
    gap(body, 6);
    body.addView(
        text(
            freeSpace()
                + " available. Downloads are private to Rill. Use Save files to folder before"
                + " removing a transfer or uninstalling.",
            14,
            muted,
            false));
    gap(body, 16);
    Dialog d = sheet("Settings", body);
    body.addView(
        action(
            "Save settings",
            R.drawable.tick,
            true,
            v -> {
              int count = value(slots), dl = value(down), ul = value(up);
              if (count < 1 || count > 10) {
                slots.setError("Enter 1–10");
                return;
              }
              if (dl > 2097151 || ul > 2097151) {
                (dl > 2097151 ? down : up).setError("Maximum 2097151");
                return;
              }
              app.prefs
                  .edit()
                  .putBoolean("wifi", wifi.isChecked())
                  .putBoolean("seed", seed.isChecked())
                  .putInt("slots", count)
                  .putInt("down", dl)
                  .putInt("up", ul)
                  .apply();
              d.dismiss();
              app.command(false, e -> {});
            }),
        fill());
    gap(body, 9);
    body.addView(action("Open source licenses", 0, false, v -> licenses()), fill());
  }

  private void licenses() {
    StringBuilder contents = new StringBuilder("Rill 1.0.0\n\n");
    try {
      for (String name : getAssets().list("")) {
        if (!name.endsWith(".txt")) continue;
        contents.append(name.replace(".txt", "")).append("\n\n");
        try (InputStream in = getAssets().open(name)) {
          contents
              .append(new String(Store.bounded(in, 1024 * 1024), StandardCharsets.UTF_8))
              .append("\n\n");
        }
      }
    } catch (IOException e) {
      app.message(Rill.reason(e));
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle("Open source licenses")
        .setMessage(contents)
        .setPositiveButton("Close", null)
        .show();
  }
}
