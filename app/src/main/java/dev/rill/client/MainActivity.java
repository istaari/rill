package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;

public final class MainActivity extends Panels implements Rill.Observer {
  private final List<Transfer> displayed = new ArrayList<>();
  private List<Transfer> all = Collections.emptyList();
  private final TextView[] tabs = new TextView[4], rates = new TextView[2];
  private final Trace[] traces = new Trace[2];
  private EditText search;
  private ImageButton searchIcon;
  private int filter;
  private ListView list;
  private Rows rows;
  private View loading;
  private boolean restoreActive;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (state != null) {
      filter = state.getInt("filter");
      exportId = state.getString("export");
      pendingDetail = state.getString("detail");
    }
    FrameLayout root = new FrameLayout(this);
    LinearLayout column = stack();
    root.addView(column, MATCH_PARENT, MATCH_PARENT);
    LinearLayout bar = row();
    bar.setPadding(dp(20), dp(10), dp(8), dp(8));
    ImageView logo = new ImageView(this);
    logo.setImageDrawable(icon(R.drawable.notification, accent, 30));
    logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
    bar.addView(logo, dp(33), dp(33));
    gap(bar, 8);
    bar.addView(text("Rill", 29, ink, true), flex());
    searchIcon = tool(R.drawable.search, "Search", v -> toggleSearch());
    bar.addView(searchIcon);
    bar.addView(tool(R.drawable.options, "Settings", v -> settings()));
    bar.addView(tool(R.drawable.more, "Transfer actions", this::bulk));
    column.addView(bar);
    search = field("Search transfers", "");
    search.setBackground(shape(surface, 16));
    search.setSingleLine();
    search.setVisibility(View.GONE);
    LinearLayout.LayoutParams params = fill();
    params.setMargins(dp(18), 0, dp(18), dp(10));
    column.addView(search, params);
    search.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

          @Override
          public void afterTextChanged(Editable s) {}

          @Override
          public void onTextChanged(CharSequence s, int a, int b, int c) {
            filterRows();
          }
        });
    list = new ListView(this);
    list.setDivider(null);
    list.setSelector(android.R.color.transparent);
    list.setVerticalScrollBarEnabled(false);
    list.setClipToPadding(false);
    list.setPadding(dp(16), dp(6), dp(16), dp(100));
    list.addHeaderView(header(), null, false);
    rows = new Rows();
    list.setAdapter(rows);
    column.addView(list, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
    TextView add = action("Add torrent", R.drawable.add, true, v -> addDialog(""));
    add.setBackground(ripple(0xFF006A59, 24));
    pad(add, 21, 16);
    add.setElevation(dp(5));
    FrameLayout.LayoutParams place =
        new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
    place.setMargins(dp(20), dp(12), dp(20), dp(20));
    root.addView(add, place);
    loading = new ProgressBar(this);
    root.addView(loading, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
    install(root);
    if (state == null) receive(getIntent());
    else if (state.containsKey("query")) {
      toggleSearch();
      search.setText(state.getString("query"));
    }
  }

  private LinearLayout header() {
    LinearLayout header = stack(), panel = row();
    panel.setBackground(shape(tile, 24));
    pad(panel, 0, 19);
    for (int i = 0; i < 2; i++) {
      if (i != 0) {
        View divider = new View(this);
        divider.setBackgroundColor(0x35FFFFFF);
        panel.addView(divider, dp(1), dp(62));
      }
      LinearLayout col = stack();
      pad(col, 19, 0);
      int color = i == 0 ? 0xFF87E9CB : 0xFFA8D6FF;
      TextView label = text(i == 0 ? "Download" : "Upload", 13, 0xFFE0F4ED, true);
      label.setCompoundDrawablesRelative(
          icon(i == 0 ? R.drawable.download : R.drawable.upload, color, 17), null, null, null);
      label.setCompoundDrawablePadding(dp(6));
      col.addView(label);
      gap(col, 8);
      rates[i] = text("0 B/s", 23, 0xFFFFFFFF, true);
      limit(rates[i], 1);
      rates[i].setAutoSizeTextTypeUniformWithConfiguration(
          12, 23, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      col.addView(rates[i], MATCH_PARENT, dp(31));
      gap(col, 4);
      traces[i] = new Trace(color);
      col.addView(traces[i], MATCH_PARENT, dp(20));
      panel.addView(col, flex());
    }
    header.addView(panel, fill());
    gap(header, 16);
    LinearLayout filters = row();
    filters.setBackground(shape(line, 16));
    pad(filters, 4, 4);
    String[] labels = {"All", "Active", "Paused", "Done"};
    for (int i = 0; i < 4; i++) {
      int idx = i;
      TextView tab = text(labels[i], 14, muted, true);
      tab.setGravity(Gravity.CENTER);
      tab.setMinHeight(dp(42));
      tab.setFocusable(true);
      tab.setOnClickListener(
          v -> {
            filter = idx;
            filterRows();
          });
      tabs[i] = tab;
      filters.addView(tab, flex());
    }
    header.addView(filters, fill());
    gap(header, 14);
    return header;
  }

  private void toggleSearch() {
    boolean open = search.getVisibility() != View.VISIBLE;
    search.setVisibility(open ? View.VISIBLE : View.GONE);
    searchIcon.setContentDescription(open ? "Close search" : "Search");
    searchIcon.setImageDrawable(icon(open ? R.drawable.close : R.drawable.search, ink, 24));
    InputMethodManager ime = getSystemService(InputMethodManager.class);
    if (open) {
      search.requestFocus();
      search.post(() -> ime.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT));
    } else {
      search.setText("");
      ime.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }
  }

  private void bulk(View anchor) {
    PopupMenu popup = new PopupMenu(this, anchor);
    popup
        .getMenu()
        .add("Resume downloads")
        .setOnMenuItemClickListener(
            i -> {
              start(e -> e.all(true));
              return true;
            });
    popup
        .getMenu()
        .add("Pause all")
        .setOnMenuItemClickListener(
            i -> {
              app.command(false, e -> e.all(false));
              return true;
            });
    popup
        .getMenu()
        .add("Open .torrent file")
        .setOnMenuItemClickListener(
            i -> {
              browse();
              return true;
            });
    popup.show();
  }

  @Override
  protected void onStart() {
    super.onStart();
    restoreActive = true;
    app.observe(this);
  }

  @Override
  protected void onStop() {
    app.forget(this);
    super.onStop();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("filter", filter);
    state.putString("export", exportId);
    state.putString("detail", detailId);
    if (search.getVisibility() == View.VISIBLE)
      state.putString("query", search.getText().toString());
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    receive(intent);
  }

  private void receive(Intent intent) {
    if (intent == null) return;
    if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
      Uri uri = intent.getData();
      if ("magnet".equalsIgnoreCase(uri.getScheme())) addDialog(uri.toString());
      else if ("content".equals(uri.getScheme())) previewFile(uri);
    } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
      Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
      if (stream instanceof Uri) previewFile((Uri) stream);
      else {
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text != null) {
          String value = text.toString().trim();
          int pos = value.toLowerCase(Locale.ROOT).indexOf("magnet:?");
          addDialog(pos < 0 ? value : value.substring(pos).split("\\s+", 2)[0]);
        }
      }
    }
  }

  @Override
  public void render(List<Transfer> jobs) {
    if (isDestroyed()) return;
    loading.setVisibility(View.GONE);
    all = jobs;
    long down = 0, up = 0;
    boolean active = false;
    for (Transfer t : jobs) {
      down += t.down;
      up += t.up;
      active |= t.active;
    }
    if (restoreActive && active && !app.running()) app.launch();
    restoreActive = false;
    rates[0].setText(Transfer.rate(down));
    rates[1].setText(Transfer.rate(up));
    traces[0].sample(down);
    traces[1].sample(up);
    filterRows();
    updateDetail(jobs);
  }

  @Override
  void showAll() {
    if (search.getVisibility() == View.VISIBLE) toggleSearch();
    filter = 0;
    filterRows();
    list.setSelection(0);
  }

  private void filterRows() {
    if (rows == null) return;
    String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
    displayed.clear();
    for (Transfer t : all) {
      if (filter == 1 && !t.active) continue;
      if (filter == 2 && (t.active || t.complete && t.error.isEmpty())) continue;
      if (filter == 3 && !t.complete) continue;
      if (t.title.toLowerCase(Locale.ROOT).contains(query) || t.hash().contains(query))
        displayed.add(t);
    }
    for (int i = 0; i < 4; i++) {
      tabs[i].setSelected(i == filter);
      tabs[i].setTextColor(i == filter ? accent : muted);
      tabs[i].setBackground(ripple(i == filter ? surface : 0, 13));
    }
    rows.notifyDataSetChanged();
  }

  private final class Rows extends BaseAdapter {
    @Override
    public int getCount() {
      return Math.max(1, displayed.size());
    }

    @Override
    public Transfer getItem(int i) {
      return displayed.isEmpty() ? null : displayed.get(i);
    }

    @Override
    public long getItemId(int i) {
      return i;
    }

    @Override
    public int getViewTypeCount() {
      return 2;
    }

    @Override
    public int getItemViewType(int i) {
      return displayed.isEmpty() ? 1 : 0;
    }

    @Override
    public View getView(int pos, View old, ViewGroup parent) {
      Transfer t = getItem(pos);
      if (t == null) {
        LinearLayout empty = stack();
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        gap(empty, 36);
        ImageView art = new ImageView(MainActivity.this);
        art.setImageResource(R.drawable.inbox);
        empty.addView(art, dp(156), dp(116));
        gap(empty, 14);
        boolean fresh = all.isEmpty() && filter == 0 && search.getText().length() == 0;
        empty.addView(text(fresh ? "No transfers yet" : "No matching transfers", 21, ink, true));
        gap(empty, 8);
        TextView caption =
            text(
                fresh
                    ? "Add a magnet link or open a .torrent\nfile to start downloading."
                    : "Try a different filter or search.",
                15,
                muted,
                false);
        caption.setGravity(Gravity.CENTER);
        caption.setLineSpacing(dp(4), 1);
        empty.addView(caption);
        if (!fresh) {
          gap(empty, 16);
          empty.addView(action("Clear filters", 0, false, v -> showAll()));
        }
        return empty;
      }
      Card card = old == null ? new Card() : (Card) old.getTag();
      card.bind(t);
      return card.outer;
    }
  }

  private final class Card {
    final LinearLayout outer = stack(), card = stack();
    final TextView title = text("", 17, ink, true), status = text("", 13, accent, true);
    final TextView bytes = text("", 13, muted, false),
        percent = text("", 14, ink, true),
        info = text("", 13, muted, false);
    final ImageButton button = tool(R.drawable.play, "Resume", v -> {});
    final Meter meter = new Meter();

    Card() {
      outer.setTag(this);
      outer.addView(card, fill());
      gap(outer, 10);
      card.setPadding(dp(17), dp(14), dp(16), dp(15));
      card.setBackground(ripple(surface, 20));
      card.setFocusable(true);
      LinearLayout top = row(), names = stack();
      limit(title, 2);
      names.addView(title);
      gap(names, 5);
      names.addView(status);
      top.addView(names, flex());
      gap(top, 10);
      button.setBackground(ripple(tint, 22));
      top.addView(button, dp(48), dp(48));
      card.addView(top);
      gap(card, 13);
      card.addView(meter, MATCH_PARENT, dp(6));
      gap(card, 9);
      LinearLayout stats = row();
      stats.addView(bytes, flex());
      stats.addView(percent);
      card.addView(stats);
      card.addView(info);
    }

    void bind(Transfer t) {
      title.setText(t.title);
      status.setText(t.status());
      status.setTextColor(t.error.isEmpty() ? accent : red);
      meter.set(t.percent());
      meter.setVisibility(t.total == 0 ? View.GONE : View.VISIBLE);
      bytes.setText(
          t.total == 0 ? "Size unknown" : Transfer.bytes(t.done) + " / " + Transfer.bytes(t.total));
      percent.setText(t.total == 0 ? "" : t.percent() + "%");
      String desc = t.error;
      if (t.active && desc.isEmpty())
        desc =
            "↓ "
                + Transfer.rate(t.down)
                + "    ↑ "
                + Transfer.rate(t.up)
                + "    "
                + (t.down > 0 && !t.complete
                    ? t.eta() + " left"
                    : getResources().getQuantityString(R.plurals.peers, t.peers, t.peers));
      info.setText(desc);
      info.setPadding(0, dp(6), 0, 0);
      info.setVisibility(desc.isEmpty() ? View.GONE : View.VISIBLE);
      info.setTextColor(t.error.isEmpty() ? muted : red);
      int res =
          t.waiting()
              ? R.drawable.file
              : t.active ? R.drawable.pause : t.complete ? R.drawable.folder : R.drawable.play;
      String label =
          t.waiting()
              ? "Choose files"
              : t.active
                  ? "Pause"
                  : t.complete ? "View files" : !t.error.isEmpty() ? "Retry" : "Resume";
      button.setImageDrawable(icon(res, accent, 22));
      button.setContentDescription(label + " " + t.title);
      button.setTooltipText(label);
      button.setOnClickListener(
          v -> {
            if (!t.active && t.complete) details(t);
            else toggleJob(t);
          });
      card.setOnClickListener(v -> details(t));
    }
  }
}
