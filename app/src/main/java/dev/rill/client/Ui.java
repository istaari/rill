package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.StatFs;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDragHandleView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.Arrays;

/** Edge-to-edge Material 3 activity base with theme tokens and programmatic view builders. */
abstract class Ui extends AppCompatActivity {
  private static final int MAX_CONTENT_WIDTH_DP = 680;
  private static final int TRACE_SAMPLES = 45;

  int paper;
  int surface;
  int ink;
  int muted;
  int accent;
  int tint;
  int line;
  int red;
  int redTint;
  int warning;
  int warningTint;
  int tile;
  Rill app;

  @Override
  protected void onCreate(Bundle state) {
    EdgeToEdge.enable(this);
    super.onCreate(state);
    app = (Rill) getApplication();
    paper = getColor(R.color.paper);
    surface = getColor(R.color.surface);
    ink = getColor(R.color.ink);
    muted = getColor(R.color.muted);
    accent = getColor(R.color.accent);
    tint = getColor(R.color.tint);
    line = getColor(R.color.line);
    red = getColor(R.color.red);
    redTint = getColor(R.color.redTint);
    warning = getColor(R.color.warning);
    warningTint = getColor(R.color.warningTint);
    tile = getColor(R.color.tile);
    boolean light =
        (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            != Configuration.UI_MODE_NIGHT_YES;
    WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
        .setAppearanceLightNavigationBars(light);
  }

  /** Centers {@code content} within {@code MAX_CONTENT_WIDTH_DP} and applies system bar insets. */
  void install(View content) {
    FrameLayout outer = new FrameLayout(this);
    outer.setBackgroundColor(paper);
    int width = Math.min(dp(MAX_CONTENT_WIDTH_DP), getResources().getDisplayMetrics().widthPixels);
    outer.addView(
        content, new FrameLayout.LayoutParams(width, MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
    ViewCompat.setOnApplyWindowInsetsListener(
        outer,
        (v, wi) -> {
          Insets i =
              wi.getInsets(
                  WindowInsetsCompat.Type.systemBars()
                      | WindowInsetsCompat.Type.displayCutout()
                      | WindowInsetsCompat.Type.ime());
          v.setPadding(i.left, i.top, i.right, i.bottom);
          return wi;
        });
    setContentView(outer);
  }

  int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  LinearLayout stack() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  LinearLayout row() {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  LinearLayout.LayoutParams flex() {
    return new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
  }

  LinearLayout.LayoutParams fill() {
    return new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
  }

  void gap(LinearLayout box, int n) {
    box.addView(new Space(this), dp(n), dp(n));
  }

  void spacer(LinearLayout row) {
    row.addView(new Space(this), flex());
  }

  GradientDrawable shape(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  Drawable ripple(int color, int radius) {
    return new RippleDrawable(
        ColorStateList.valueOf(0x3688AFA7), shape(color, radius), shape(Color.WHITE, radius));
  }

  TextView text(String s, int size, int color, boolean strong) {
    TextView v = new TextView(this);
    v.setText(s);
    v.setTextSize(size);
    v.setTextColor(color);
    v.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    v.setIncludeFontPadding(false);
    v.setLineSpacing(dp(2), 1);
    return v;
  }

  void limit(TextView v, int count) {
    v.setMaxLines(count);
    v.setEllipsize(TextUtils.TruncateAt.END);
  }

  Drawable icon(int res, int color, int size) {
    Drawable d = getDrawable(res).mutate();
    d.setTint(color);
    d.setBounds(0, 0, dp(size), dp(size));
    return d;
  }

  ImageButton tool(int res, String label, View.OnClickListener click) {
    ImageButton v = new ImageButton(this);
    v.setImageDrawable(icon(res, ink, 23));
    v.setContentDescription(label);
    v.setTooltipText(label);
    v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    v.setBackground(ripple(0, 30));
    v.setMinimumWidth(dp(48));
    v.setMinimumHeight(dp(48));
    pad(v, 12, 12);
    v.setOnClickListener(click);
    return v;
  }

  MaterialButton primaryButton(String label, int iconRes, View.OnClickListener click) {
    return materialButton(label, iconRes, 0xFF006A59, Color.WHITE, 0, click);
  }

  MaterialButton tonalButton(String label, int iconRes, View.OnClickListener click) {
    return materialButton(label, iconRes, tint, accent, 0, click);
  }

  MaterialButton outlinedButton(String label, int iconRes, View.OnClickListener click) {
    return materialButton(label, iconRes, Color.TRANSPARENT, accent, line, click);
  }

  private MaterialButton materialButton(
      String label, int iconRes, int bg, int fg, int strokeColor, View.OnClickListener click) {
    MaterialButton b = new MaterialButton(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextSize(15);
    b.setTextColor(fg);
    b.setBackgroundTintList(ColorStateList.valueOf(bg));
    b.setCornerRadius(dp(16));
    b.setMinHeight(dp(48));
    b.setInsetTop(0);
    b.setInsetBottom(0);
    if (strokeColor != 0) {
      b.setStrokeColor(ColorStateList.valueOf(strokeColor));
      b.setStrokeWidth(dp(1));
    }
    if (iconRes != 0) {
      b.setIcon(getDrawable(iconRes));
      b.setIconTint(ColorStateList.valueOf(fg));
      b.setIconSize(dp(20));
      b.setIconPadding(dp(8));
    }
    b.setOnClickListener(click);
    return b;
  }

  TextView badge(String label, int textColor, int bgColor) {
    TextView v = text(label, 12, textColor, true);
    v.setBackground(shape(bgColor, 8));
    pad(v, 8, 4);
    return v;
  }

  MaterialSwitch switchRow(LinearLayout parent, String title, String subtitle, boolean checked) {
    LinearLayout row = row();
    row.setMinimumHeight(dp(48));
    LinearLayout labels = stack();
    labels.addView(text(title, 15, ink, true));
    if (subtitle != null && !subtitle.isEmpty()) {
      gap(labels, 2);
      labels.addView(text(subtitle, 13, muted, false));
    }
    row.addView(labels, flex());
    gap(row, 12);
    MaterialSwitch sw = new MaterialSwitch(this);
    sw.setChecked(checked);
    sw.setContentDescription(title);
    row.addView(sw);
    row.setOnClickListener(v -> sw.toggle());
    parent.addView(row, fill());
    return sw;
  }

  TextInputLayout textInput(String hint, String value) {
    TextInputLayout layout = new TextInputLayout(this);
    layout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
    layout.setBoxCornerRadii(dp(14), dp(14), dp(14), dp(14));
    layout.setHint(hint);
    TextInputEditText edit = new TextInputEditText(layout.getContext());
    edit.setText(value);
    edit.setTextSize(15);
    edit.setTextColor(ink);
    layout.addView(edit, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    return layout;
  }

  LinearProgressIndicator progressBar() {
    LinearProgressIndicator bar = new LinearProgressIndicator(this);
    bar.setTrackCornerRadius(dp(4));
    bar.setTrackThickness(dp(6));
    bar.setTrackColor(line);
    bar.setIndicatorColor(accent);
    return bar;
  }

  BottomSheetDialog bottomSheet(String title, LinearLayout body) {
    BottomSheetDialog dialog = new BottomSheetDialog(this);
    LinearLayout container = stack();
    container.setBackgroundColor(surface);
    container.setPadding(dp(20), dp(8), dp(20), dp(20));

    BottomSheetDragHandleView handle = new BottomSheetDragHandleView(this);
    container.addView(handle, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    LinearLayout top = row();
    top.addView(text(title, 20, ink, true), flex());
    top.addView(tool(R.drawable.close, "Close", v -> dialog.dismiss()));
    container.addView(top, fill());

    ScrollView scroll = new ScrollView(this);
    scroll.addView(body);
    container.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    ViewCompat.setOnApplyWindowInsetsListener(
        container,
        (v, wi) -> {
          Insets i =
              wi.getInsets(
                  WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.ime());
          v.setPadding(dp(20), dp(8), dp(20), dp(20) + i.bottom);
          return wi;
        });

    dialog.setContentView(container);
    BottomSheetBehavior<View> behavior = BottomSheetBehavior.from((View) container.getParent());
    behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    behavior.setSkipCollapsed(true);
    dialog.show();
    return dialog;
  }

  long availableBytes() {
    return new StatFs(getFilesDir().getPath()).getAvailableBytes();
  }

  String freeSpace() {
    return Transfer.bytes(availableBytes());
  }

  /** Aggregate rate over 45 samples. Draw only observed traffic. */
  final class Trace extends View {
    private final long[] data = new long[TRACE_SAMPLES];
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int color;
    private long last;

    Trace(int color) {
      super(Ui.this);
      this.color = color;
    }

    void sample(long value) {
      long now = SystemClock.elapsedRealtime();
      if (now - last > 2500) {
        Arrays.fill(data, 0);
      }
      if (now - last > 750) {
        System.arraycopy(data, 1, data, 0, data.length - 1);
        last = now;
      }
      data[data.length - 1] = value;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      long max = 1024;
      for (long v : data) {
        max = Math.max(max, v);
      }
      float span = getWidth() - dp(6);
      float floor = getHeight() - dp(4);
      float x = 0;
      float y = 0;
      path.rewind();
      for (int i = 0; i < data.length; i++) {
        float nx = dp(3) + span * i / (data.length - 1);
        float ny = floor - (floor - dp(3)) * data[i] / max;
        if (i == 0) {
          path.moveTo(nx, ny);
        } else {
          path.cubicTo((x + nx) / 2, y, (x + nx) / 2, ny, nx, ny);
        }
        x = nx;
        y = ny;
      }
      brush.setColor(color);
      brush.setStyle(Paint.Style.STROKE);
      brush.setStrokeWidth(dp(1));
      brush.setAlpha(max == 1024 && data[data.length - 1] == 0 ? 90 : 240);
      c.drawPath(path, brush);
      brush.setStyle(Paint.Style.FILL);
      brush.setAlpha(255);
      c.drawCircle(x, y, dp(2), brush);
    }
  }
}
