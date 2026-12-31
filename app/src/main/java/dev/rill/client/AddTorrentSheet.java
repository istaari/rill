package dev.rill.client;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputLayout;

/** Bottom sheet for pasting magnet links or opening a local {@code .torrent} file. */
final class AddTorrentSheet {
  private static final int MAX_MAGNET_LENGTH = 16000;

  private AddTorrentSheet() {}

  /** Displays the add-torrent bottom sheet pre-filled with {@code initial}. */
  static void show(Panels panels, String initial) {
    LinearLayout body = panels.stack();
    panels.gap(body, 8);
    TextInputLayout input = panels.textInput("Magnet link (magnet:?xt=urn:btih:...)", initial);
    EditText link = input.getEditText();
    if (link != null) {
      link.setInputType(
          InputType.TYPE_CLASS_TEXT
              | InputType.TYPE_TEXT_VARIATION_URI
              | InputType.TYPE_TEXT_FLAG_MULTI_LINE
              | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
      link.setMinLines(2);
      link.setMaxLines(4);
      link.setFilters(new InputFilter[] {new InputFilter.LengthFilter(MAX_MAGNET_LENGTH)});
    }
    body.addView(input, panels.fill());
    panels.gap(body, 6);

    body.addView(
        panels.tonalButton(
            "Paste from clipboard",
            0,
            v -> {
              ClipboardManager cm = panels.getSystemService(ClipboardManager.class);
              ClipData clip = cm == null ? null : cm.getPrimaryClip();
              if (clip != null && clip.getItemCount() > 0 && link != null) {
                CharSequence pasted = clip.getItemAt(0).coerceToText(panels);
                link.setText(pasted);
                input.setError(null);
              }
            }),
        panels.fill());
    panels.gap(body, 10);

    MaterialSwitch select =
        panels.switchRow(
            body,
            "Choose files before downloading",
            "Review file list and security checks first",
            false);
    panels.gap(body, 12);

    BottomSheetDialog dialog = panels.bottomSheet("Add torrent", body);
    body.addView(
        panels.primaryButton(
            "Add magnet",
            R.drawable.add,
            v -> {
              String value = link == null ? "" : link.getText().toString().trim();
              if (value.isEmpty()) {
                input.setError("Enter a magnet link");
                return;
              }
              input.setError(null);
              panels.app.preview(
                  value,
                  null,
                  (draft, ignored) -> {
                    if (!dialog.isShowing() || panels.isDestroyed()) {
                      return;
                    }
                    dialog.dismiss();
                    draft.choose = select.isChecked();
                    panels.showAll();
                    panels.start(e -> e.add(draft, null));
                  });
            }),
        panels.fill());
    panels.gap(body, 8);
    body.addView(
        panels.outlinedButton(
            "Open .torrent file",
            R.drawable.folder,
            v -> {
              dialog.dismiss();
              panels.browse();
            }),
        panels.fill());
    panels.gap(body, 14);
    body.addView(panels.text(panels.getString(R.string.privacy_notice), 13, panels.muted, false));
  }
}
