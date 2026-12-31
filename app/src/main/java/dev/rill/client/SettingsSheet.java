package dev.rill.client;

import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputLayout;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Bottom sheet for configuring Wi-Fi, seeding, security shield, slot, and rate preferences. */
final class SettingsSheet {
  private static final int MAX_SLOTS = 10;
  private static final int MAX_RATE_KIB = 2_097_151;
  private static final int MAX_NUMBER_LEN = 7;
  private static final int MAX_LICENSE_BYTES = 1024 * 1024;
  private static final int DEFAULT_SLOTS = 3;

  private SettingsSheet() {}

  /** Displays the settings bottom sheet bound to shared preferences. */
  static void show(Panels panels) {
    LinearLayout body = panels.stack();
    MaterialSwitch wifi =
        panels.switchRow(
            body,
            "Wi-Fi only",
            "Pause downloads and seeding on cellular data",
            panels.app.prefs.getBoolean(Rill.PREF_WIFI, false));
    panels.gap(body, 6);
    MaterialSwitch seed =
        panels.switchRow(
            body,
            "Keep seeding after completion",
            "Continue uploading pieces once a transfer finishes",
            panels.app.prefs.getBoolean(Rill.PREF_SEED, false));
    panels.gap(body, 6);
    MaterialSwitch shield =
        panels.switchRow(
            body,
            "Malware & suspicious file shield",
            "Auto-block dangerous executables and disguised filenames",
            panels.app.prefs.getBoolean(Rill.PREF_MALWARE_SHIELD, true));
    panels.gap(body, 14);

    TextInputLayout slotsLayout =
        numberField(
            panels,
            body,
            "Active downloads (1–10)",
            panels.app.prefs.getInt(Rill.PREF_SLOTS, DEFAULT_SLOTS));
    TextInputLayout downLayout =
        numberField(
            panels,
            body,
            "Download limit (KiB/s, 0 = unlimited)",
            panels.app.prefs.getInt(Rill.PREF_DOWN, 0));
    TextInputLayout upLayout =
        numberField(
            panels,
            body,
            "Upload limit (KiB/s, 0 = unlimited)",
            panels.app.prefs.getInt(Rill.PREF_UP, 0));
    panels.gap(body, 8);

    body.addView(panels.text("Storage", 15, panels.ink, true));
    panels.gap(body, 4);
    body.addView(
        panels.text(
            panels.freeSpace()
                + " available. Downloads stay in private app storage until you save a copy.",
            13,
            panels.muted,
            false));
    panels.gap(body, 14);

    BottomSheetDialog dialog = panels.bottomSheet("Settings", body);
    body.addView(
        panels.primaryButton(
            "Save settings",
            R.drawable.tick,
            v -> {
              int count = parseValue(slotsLayout);
              int dl = parseValue(downLayout);
              int ul = parseValue(upLayout);
              slotsLayout.setError(null);
              downLayout.setError(null);
              upLayout.setError(null);
              if (count < 1 || count > MAX_SLOTS) {
                slotsLayout.setError("Enter 1–10");
                return;
              }
              if (dl > MAX_RATE_KIB) {
                downLayout.setError("Maximum 2097151");
                return;
              }
              if (ul > MAX_RATE_KIB) {
                upLayout.setError("Maximum 2097151");
                return;
              }
              panels
                  .app
                  .prefs
                  .edit()
                  .putBoolean(Rill.PREF_WIFI, wifi.isChecked())
                  .putBoolean(Rill.PREF_SEED, seed.isChecked())
                  .putBoolean(Rill.PREF_MALWARE_SHIELD, shield.isChecked())
                  .putInt(Rill.PREF_SLOTS, count)
                  .putInt(Rill.PREF_DOWN, dl)
                  .putInt(Rill.PREF_UP, ul)
                  .apply();
              dialog.dismiss();
              panels.app.command(false, e -> {});
            }),
        panels.fill());
    panels.gap(body, 8);
    body.addView(
        panels.outlinedButton("Open source licenses", 0, v -> showLicenses(panels)), panels.fill());
  }

  private static TextInputLayout numberField(
      Panels panels, LinearLayout body, String hint, int initial) {
    TextInputLayout layout = panels.textInput(hint, Integer.toString(initial));
    EditText field = layout.getEditText();
    if (field != null) {
      field.setInputType(InputType.TYPE_CLASS_NUMBER);
      field.setGravity(Gravity.END);
      field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(MAX_NUMBER_LEN)});
    }
    body.addView(layout, panels.fill());
    panels.gap(body, 8);
    return layout;
  }

  private static int parseValue(TextInputLayout layout) {
    EditText field = layout.getEditText();
    String text = field == null ? "" : field.getText().toString().trim();
    return text.isEmpty() ? 0 : Integer.parseInt(text);
  }

  private static void showLicenses(Panels panels) {
    StringBuilder contents = new StringBuilder("Rill 1.0.0\n\n");
    try {
      String[] files = panels.getAssets().list("");
      if (files != null) {
        for (String name : files) {
          if (!name.endsWith(".txt")) {
            continue;
          }
          contents.append(name.replace(".txt", "")).append("\n\n");
          try (InputStream in = panels.getAssets().open(name)) {
            contents
                .append(new String(Store.bounded(in, MAX_LICENSE_BYTES), StandardCharsets.UTF_8))
                .append("\n\n");
          }
        }
      }
    } catch (IOException e) {
      panels.app.message(Rill.reason(e));
      return;
    }
    new MaterialAlertDialogBuilder(panels)
        .setTitle("Open source licenses")
        .setMessage(contents)
        .setPositiveButton("Close", null)
        .show();
  }
}
