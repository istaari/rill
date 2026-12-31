package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.util.BitSet;

/** Bottom sheet for selecting files, sequential mode, and security overrides on a transfer. */
final class FileSelectionSheet {
  private FileSelectionSheet() {}

  /**
   * Displays file selection for {@code t}, adding it as a new transfer when {@code adding} is true.
   */
  static void show(Panels panels, Transfer t, byte[] metadata, boolean adding) {
    if (t.parts.isEmpty()) {
      panels.app.message("Waiting for file information.");
      return;
    }
    boolean shieldEnabled = panels.app.prefs.getBoolean(Rill.PREF_MALWARE_SHIELD, true);
    BitSet choice = (BitSet) t.selected.clone();
    LinearLayout body = panels.stack();
    panels.gap(body, 6);

    TextView name = panels.text(t.title, 16, panels.ink, true);
    panels.limit(name, 2);
    body.addView(name);
    panels.gap(body, 8);

    if (t.hasRiskyFiles()) {
      TextView warningBanner =
          panels.badge(
              panels.getString(
                  R.string.security_warning_summary, t.blockedCount(), t.suspiciousCount()),
              t.blockedCount() > 0 ? panels.red : panels.warning,
              t.blockedCount() > 0 ? panels.redTint : panels.warningTint);
      body.addView(warningBanner, panels.fill());
      panels.gap(body, 8);
    }

    LinearLayout controls = panels.row();
    TextView summary = panels.text("", 13, panels.muted, true);
    controls.addView(summary, panels.flex());

    TextView spaceWarning = panels.text("", 12, panels.red, true);
    spaceWarning.setVisibility(View.GONE);

    Runnable update =
        () -> {
          long total = 0;
          for (Transfer.Part p : t.parts) {
            if (choice.get(p.index)) {
              total += p.size;
            }
          }
          summary.setText(
              panels.getString(
                  R.string.selection_summary,
                  choice.cardinality(),
                  t.parts.size(),
                  Transfer.bytes(total)));
          long free = panels.availableBytes();
          if (total > free) {
            spaceWarning.setVisibility(View.VISIBLE);
            spaceWarning.setText(
                panels.getString(
                    R.string.low_space_warning, Transfer.bytes(total), Transfer.bytes(free)));
          } else {
            spaceWarning.setVisibility(View.GONE);
          }
        };

    RecyclerView fileList = new RecyclerView(panels);
    fileList.setLayoutManager(new LinearLayoutManager(panels));
    FileAdapter adapter = new FileAdapter(panels, t, choice, update);
    fileList.setAdapter(adapter);

    controls.addView(
        panels.tonalButton(
            "All safe",
            0,
            v -> {
              for (Transfer.Part p : t.parts) {
                if (!shieldEnabled || !p.security.isBlocked()) {
                  choice.set(p.index);
                }
              }
              adapter.notifyDataSetChanged();
              update.run();
            }));
    panels.gap(controls, 6);
    controls.addView(
        panels.outlinedButton(
            "None",
            0,
            v -> {
              choice.clear();
              adapter.notifyDataSetChanged();
              update.run();
            }));

    body.addView(controls, panels.fill());
    panels.gap(body, 6);
    body.addView(spaceWarning, panels.fill());
    panels.gap(body, 4);

    int maxH =
        Math.min(
            panels.dp(64) * Math.min(t.parts.size(), 6),
            Math.max(
                panels.dp(96),
                Math.round(panels.getResources().getDisplayMetrics().heightPixels * 0.36f)));
    body.addView(fileList, MATCH_PARENT, maxH);
    panels.gap(body, 8);

    MaterialSwitch sequential =
        panels.switchRow(
            body, "Download sequentially", "Fetch pieces in order from start to end", t.sequential);
    panels.gap(body, 4);
    body.addView(
        panels.text("Available on device · " + panels.freeSpace(), 13, panels.muted, false));
    panels.gap(body, 12);

    BottomSheetDialog dialog = panels.bottomSheet(adding ? "Add torrent" : "Choose files", body);
    body.addView(
        panels.primaryButton(
            adding ? "Download" : "Apply & start",
            R.drawable.download,
            v -> {
              Transfer chosen = t.copy();
              try {
                chosen.select(choice);
              } catch (IllegalArgumentException ex) {
                panels.app.message(ex.getMessage());
                return;
              }
              chosen.sequential = sequential.isChecked();
              if (panels.app.exporting(t.id)) {
                panels.app.message("Wait for the copy to finish.");
                return;
              }
              int selectedBlocked = countSelectedBlocked(t, choice);
              if (selectedBlocked > 0 && shieldEnabled) {
                new MaterialAlertDialogBuilder(panels)
                    .setTitle("Download blocked file(s)?")
                    .setMessage(
                        "You selected "
                            + selectedBlocked
                            + " file(s) flagged as dangerous executables or disguised filenames."
                            + " Continue only if you trust the source.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(
                        "Download anyway",
                        (d, w) -> {
                          chosen.allowRiskyFiles = true;
                          commitSelection(panels, dialog, t, chosen, metadata, adding);
                        })
                    .show();
                return;
              }
              commitSelection(panels, dialog, t, chosen, metadata, adding);
            }),
        panels.fill());
    update.run();
  }

  private static int countSelectedBlocked(Transfer t, BitSet choice) {
    int count = 0;
    for (Transfer.Part p : t.parts) {
      if (choice.get(p.index) && p.security.isBlocked()) {
        count++;
      }
    }
    return count;
  }

  private static void commitSelection(
      Panels panels,
      BottomSheetDialog dialog,
      Transfer original,
      Transfer chosen,
      byte[] metadata,
      boolean adding) {
    dialog.dismiss();
    if (adding) {
      panels.showAll();
      panels.start(e -> e.add(chosen, metadata));
    } else {
      panels.start(
          e ->
              e.choose(
                  e.require(original.id),
                  chosen.selected,
                  chosen.sequential,
                  chosen.allowRiskyFiles));
    }
  }

  private static final class FileAdapter extends RecyclerView.Adapter<FileAdapter.Holder> {
    private final Panels panels;
    private final Transfer transfer;
    private final BitSet choice;
    private final Runnable onChange;

    FileAdapter(Panels panels, Transfer transfer, BitSet choice, Runnable onChange) {
      this.panels = panels;
      this.transfer = transfer;
      this.choice = choice;
      this.onChange = onChange;
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
      LinearLayout row = panels.stack();
      row.setLayoutParams(new RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
      MaterialCheckBox check = new MaterialCheckBox(panels);
      check.setTextColor(panels.ink);
      check.setTextSize(14);
      row.addView(check, panels.fill());

      TextView badge = panels.badge("", panels.red, panels.redTint);
      badge.setVisibility(View.GONE);
      LinearLayout.LayoutParams bp = panels.fill();
      bp.width = WRAP_CONTENT;
      bp.setMargins(panels.dp(36), 0, 0, panels.dp(6));
      row.addView(badge, bp);
      return new Holder(row, check, badge);
    }

    @Override
    public void onBindViewHolder(Holder h, int pos) {
      Transfer.Part p = transfer.parts.get(pos);
      h.check.setOnCheckedChangeListener(null);
      h.check.setChecked(choice.get(p.index));
      h.check.setText(
          panels.getString(R.string.file_summary, Transfer.clean(p.path), Transfer.bytes(p.size)));
      h.check.setOnCheckedChangeListener(
          (box, on) -> {
            choice.set(p.index, on);
            onChange.run();
          });
      if (p.security.isBlocked()) {
        h.badge.setVisibility(View.VISIBLE);
        h.badge.setText(p.security.reason());
        h.badge.setTextColor(panels.red);
        h.badge.setBackground(panels.shape(panels.redTint, 8));
      } else if (p.security.isRisky()) {
        h.badge.setVisibility(View.VISIBLE);
        h.badge.setText(p.security.reason());
        h.badge.setTextColor(panels.warning);
        h.badge.setBackground(panels.shape(panels.warningTint, 8));
      } else {
        h.badge.setVisibility(View.GONE);
      }
    }

    @Override
    public int getItemCount() {
      return transfer.parts.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
      final MaterialCheckBox check;
      final TextView badge;

      Holder(View root, MaterialCheckBox check, TextView badge) {
        super(root);
        this.check = check;
        this.badge = badge;
      }
    }
  }
}
