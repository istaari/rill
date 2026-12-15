package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import androidx.core.graphics.Insets;
import androidx.core.view.*;

abstract class Ui extends Activity {
  int paper, surface, ink, muted, accent, tint, line, red, tile;
  Rill app;

  @Override
  protected void onCreate(Bundle state) {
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
    tile = getColor(R.color.tile);
    WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    boolean light =
        (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            != Configuration.UI_MODE_NIGHT_YES;
    WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
        .setAppearanceLightNavigationBars(light);
  }

  void install(View content) {
    FrameLayout outer = new FrameLayout(this);
    outer.setBackgroundColor(paper);
    int width = Math.min(dp(680), getResources().getDisplayMetrics().widthPixels);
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

  TextView action(String label, int res, boolean primary, View.OnClickListener click) {
    int fg = primary ? Color.WHITE : accent;
    TextView v = text(label, 15, fg, true);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(dp(48));
    v.setBackground(ripple(primary ? 0xFF006A59 : tint, 16));
    pad(v, 14, 12);
    if (res != 0) {
      v.setCompoundDrawablesRelative(icon(res, fg, 21), null, null, null);
      v.setCompoundDrawablePadding(dp(8));
    }
    v.setOnClickListener(click);
    v.setFocusable(true);
    return v;
  }

  EditText field(String hint, String value) {
    EditText v = new EditText(this);
    v.setTextSize(16);
    v.setTextColor(ink);
    v.setHintTextColor(muted);
    v.setBackground(shape(paper, 14));
    pad(v, 14, 13);
    v.setHint(hint);
    v.setText(value);
    v.setMinHeight(dp(50));
    return v;
  }

  CheckBox toggle(String name, boolean on) {
    CheckBox v = new CheckBox(this);
    v.setText(name);
    v.setChecked(on);
    v.setTextColor(ink);
    v.setTextSize(15);
    v.setMinHeight(dp(48));
    v.setPaddingRelative(dp(7), 0, 0, 0);
    return v;
  }

  Dialog sheet(String title, LinearLayout body) {
    Dialog d = new Dialog(this);
    d.requestWindowFeature(Window.FEATURE_NO_TITLE);
    LinearLayout top = row();
    top.addView(text(title, 21, ink, true), flex());
    top.addView(tool(R.drawable.close, "Close", v -> d.dismiss()));
    body.addView(top, 0, fill());
    body.setPadding(dp(22), dp(12), dp(22), dp(22));
    ScrollView scroll = new ScrollView(this);
    scroll.addView(body);
    d.setContentView(scroll);
    d.setCanceledOnTouchOutside(true);
    Window window = d.getWindow();
    window.setBackgroundDrawable(shape(surface, 24));
    window.setDimAmount(0.4f);
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    d.show();
    window.setLayout(
        Math.min(dp(520), getResources().getDisplayMetrics().widthPixels - dp(28)), WRAP_CONTENT);
    return d;
  }

  String freeSpace() {
    return Transfer.bytes(new StatFs(getFilesDir().getPath()).getAvailableBytes());
  }

  final class InnerList extends ListView {
    private float lastY;

    InnerList() {
      super(Ui.this);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
      int a = ev.getActionMasked();
      boolean inside =
          a == MotionEvent.ACTION_DOWN
              || (a == MotionEvent.ACTION_MOVE && canScrollVertically(ev.getY() < lastY ? 1 : -1));
      lastY = ev.getY();
      getParent().requestDisallowInterceptTouchEvent(inside);
      return super.dispatchTouchEvent(ev);
    }
  }

  final class Meter extends View {
    private int percent;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    Meter() {
      super(Ui.this);
    }

    void set(int value) {
      percent = value;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      p.setColor(line);
      c.drawRoundRect(0, 0, getWidth(), getHeight(), dp(4), dp(4), p);
      p.setColor(accent);
      c.drawRoundRect(0, 0, getWidth() * percent / 100f, getHeight(), dp(4), dp(4), p);
    }
  }

  /** Aggregate rate over 45 samples. Draw only observed traffic. */
  final class Trace extends View {
    private final long[] data = new long[45];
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
      if (now - last > 2500) java.util.Arrays.fill(data, 0);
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
      for (long v : data) max = Math.max(max, v);
      float span = getWidth() - dp(6), floor = getHeight() - dp(4), x = 0, y = 0;
      path.rewind();
      for (int i = 0; i < data.length; i++) {
        float nx = dp(3) + span * i / (data.length - 1),
            ny = floor - (floor - dp(3)) * data[i] / max;
        if (i == 0) path.moveTo(nx, ny);
        else path.cubicTo((x + nx) / 2, y, (x + nx) / 2, ny, nx, ny);
        x = nx;
        y = ny;
      }
      brush.setColor(color);
      brush.setStyle(Paint.Style.STROKE);
      brush.setStrokeWidth(dp(1));
      brush.setAlpha(max == 1024 && y == floor ? 90 : 240);
      c.drawPath(path, brush);
      brush.setStyle(Paint.Style.FILL);
      brush.setAlpha(255);
      c.drawCircle(x, y, dp(2), brush);
    }
  }
}
