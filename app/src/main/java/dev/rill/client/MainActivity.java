package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.IntentCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.textfield.TextInputLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Main transfer list activity with live throughput header, search bar, and filter chips. */
public final class MainActivity extends Panels implements Rill.Observer {
  private static final int FILTER_COUNT = 4;
  private static final String[] FILTER_LABELS = {"All", "Active", "Paused", "Done"};

  private List<Transfer> all = Collections.emptyList();
  private final TextView[] rates = new TextView[2];
  private final Trace[] traces = new Trace[2];
  private final Chip[] filterChips = new Chip[FILTER_COUNT];
  private TextInputLayout searchLayout;
  private EditText search;
  private ImageButton searchIcon;
  private int filter;
  private RecyclerView list;
  private TransferAdapter adapter;
  private LinearLayout emptyState;
  private TextView emptyTitle;
  private TextView emptyCaption;
  private View clearFiltersBtn;
  private View loading;
  private ExtendedFloatingActionButton fab;
  private boolean restoreActive;

  private final OnBackPressedCallback searchBackCallback =
      new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
          if (searchLayout.getVisibility() == View.VISIBLE) {
            toggleSearch();
          }
        }
      };

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (state != null) {
      filter = state.getInt("filter");
      exportId = state.getString("export");
      pendingDetail = state.getString("detail");
    }
    getOnBackPressedDispatcher().addCallback(this, searchBackCallback);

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
    bar.addView(text("Rill", 28, ink, true), flex());
    searchIcon = tool(R.drawable.search, "Search", v -> toggleSearch());
    bar.addView(searchIcon);
    bar.addView(tool(R.drawable.options, "Settings", v -> settings()));
    bar.addView(tool(R.drawable.more, "Transfer actions", this::bulk));
    column.addView(bar);

    searchLayout = textInput("Search transfers or info hash", "");
    searchLayout.setVisibility(View.GONE);
    search = searchLayout.getEditText();
    if (search != null) {
      search.setSingleLine();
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
    }
    LinearLayout.LayoutParams searchParams = fill();
    searchParams.setMargins(dp(16), 0, dp(16), dp(10));
    column.addView(searchLayout, searchParams);

    column.addView(buildHeader(), fill());

    FrameLayout contentArea = new FrameLayout(this);
    list = new RecyclerView(this);
    list.setLayoutManager(new LinearLayoutManager(this));
    list.setClipToPadding(false);
    list.setPadding(dp(16), dp(6), dp(16), dp(104));
    adapter =
        new TransferAdapter(
            this,
            new TransferAdapter.Listener() {
              @Override
              public void onCardClick(Transfer t) {
                details(t);
              }

              @Override
              public void onActionClick(Transfer t) {
                toggleJob(t);
              }
            });
    list.setAdapter(adapter);
    list.addOnScrollListener(
        new RecyclerView.OnScrollListener() {
          @Override
          public void onScrolled(RecyclerView rv, int dx, int dy) {
            if (dy > 8 && fab.isExtended()) {
              fab.shrink();
            } else if (dy < -8 && !fab.isExtended()) {
              fab.extend();
            }
          }
        });
    contentArea.addView(list, MATCH_PARENT, MATCH_PARENT);

    emptyState = buildEmptyState();
    emptyState.setVisibility(View.GONE);
    contentArea.addView(emptyState, MATCH_PARENT, MATCH_PARENT);

    column.addView(contentArea, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));

    fab = new ExtendedFloatingActionButton(this);
    fab.setText("Add torrent");
    fab.setIcon(getDrawable(R.drawable.add));
    fab.setIconTint(ColorStateList.valueOf(0xFFFFFFFF));
    fab.setTextColor(0xFFFFFFFF);
    fab.setBackgroundTintList(ColorStateList.valueOf(0xFF006A59));
    fab.setOnClickListener(v -> addDialog(""));
    FrameLayout.LayoutParams place =
        new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
    place.setMargins(dp(20), dp(12), dp(20), dp(20));
    root.addView(fab, place);

    loading = new ProgressBar(this);
    root.addView(loading, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
    install(root);

    if (state == null) {
      receive(getIntent());
    } else if (state.containsKey("query")) {
      toggleSearch();
      if (search != null) {
        search.setText(state.getString("query"));
      }
    }
  }

  private LinearLayout buildHeader() {
    LinearLayout header = stack();
    header.setPadding(dp(16), dp(4), dp(16), dp(8));

    LinearLayout panel = row();
    panel.setBackground(shape(tile, 24));
    pad(panel, 0, 18);
    for (int i = 0; i < 2; i++) {
      if (i != 0) {
        View divider = new View(this);
        divider.setBackgroundColor(0x35FFFFFF);
        panel.addView(divider, dp(1), dp(60));
      }
      LinearLayout col = stack();
      pad(col, 18, 0);
      int color = i == 0 ? 0xFF87E9CB : 0xFFA8D6FF;
      TextView label = text(i == 0 ? "Download" : "Upload", 13, 0xFFE0F4ED, true);
      label.setCompoundDrawablesRelative(
          icon(i == 0 ? R.drawable.download : R.drawable.upload, color, 17), null, null, null);
      label.setCompoundDrawablePadding(dp(6));
      col.addView(label);
      gap(col, 6);
      rates[i] = text("0 B/s", 22, 0xFFFFFFFF, true);
      limit(rates[i], 1);
      rates[i].setAutoSizeTextTypeUniformWithConfiguration(
          12, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      col.addView(rates[i], MATCH_PARENT, dp(30));
      gap(col, 4);
      traces[i] = new Trace(color);
      col.addView(traces[i], MATCH_PARENT, dp(20));
      panel.addView(col, flex());
    }
    header.addView(panel, fill());
    gap(header, 12);

    ChipGroup filters = new ChipGroup(this);
    filters.setSingleSelection(true);
    filters.setSelectionRequired(true);
    for (int i = 0; i < FILTER_COUNT; i++) {
      int idx = i;
      Chip chip = new Chip(this);
      chip.setText(FILTER_LABELS[i]);
      chip.setCheckable(true);
      chip.setChecked(i == filter);
      chip.setCheckedIconVisible(false);
      chip.setChipBackgroundColor(
          new ColorStateList(
              new int[][] {{android.R.attr.state_checked}, {}}, new int[] {tint, surface}));
      chip.setTextColor(
          new ColorStateList(
              new int[][] {{android.R.attr.state_checked}, {}}, new int[] {accent, muted}));
      chip.setChipStrokeColor(ColorStateList.valueOf(line));
      chip.setChipStrokeWidth(dp(1));
      chip.setOnClickListener(
          v -> {
            filter = idx;
            filterRows();
          });
      filterChips[i] = chip;
      filters.addView(chip);
    }
    header.addView(filters, fill());
    return header;
  }

  private LinearLayout buildEmptyState() {
    LinearLayout empty = stack();
    empty.setGravity(Gravity.CENTER);
    pad(empty, 24, 24);
    ImageView art = new ImageView(this);
    art.setImageResource(R.drawable.inbox);
    empty.addView(art, dp(156), dp(116));
    gap(empty, 14);
    emptyTitle = text("", 21, ink, true);
    empty.addView(emptyTitle);
    gap(empty, 8);
    emptyCaption = text("", 15, muted, false);
    emptyCaption.setGravity(Gravity.CENTER);
    emptyCaption.setLineSpacing(dp(4), 1);
    empty.addView(emptyCaption);
    gap(empty, 16);
    clearFiltersBtn = tonalButton("Clear filters", 0, v -> showAll());
    empty.addView(clearFiltersBtn);
    return empty;
  }

  private void toggleSearch() {
    boolean open = searchLayout.getVisibility() != View.VISIBLE;
    searchLayout.setVisibility(open ? View.VISIBLE : View.GONE);
    searchBackCallback.setEnabled(open);
    searchIcon.setContentDescription(open ? "Close search" : "Search");
    searchIcon.setImageDrawable(icon(open ? R.drawable.close : R.drawable.search, ink, 24));
    InputMethodManager ime = getSystemService(InputMethodManager.class);
    if (open && search != null) {
      search.requestFocus();
      if (ime != null) {
        search.post(() -> ime.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT));
      }
    } else if (search != null) {
      search.setText("");
      if (ime != null) {
        ime.hideSoftInputFromWindow(search.getWindowToken(), 0);
      }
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
    if (searchLayout.getVisibility() == View.VISIBLE && search != null) {
      state.putString("query", search.getText().toString());
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    receive(intent);
  }

  private void receive(Intent intent) {
    if (intent == null) {
      return;
    }
    if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
      Uri uri = intent.getData();
      if ("magnet".equalsIgnoreCase(uri.getScheme())) {
        addDialog(uri.toString());
      } else if ("content".equals(uri.getScheme())) {
        previewFile(uri);
      }
    } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
      Uri stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri.class);
      if (stream != null) {
        previewFile(stream);
      } else {
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text != null) {
          String value = text.toString().trim();
          int pos = value.toLowerCase(Locale.ROOT).indexOf("magnet:?");
          addDialog(pos < 0 ? value : value.substring(pos).split("\\s+", 2)[0]);
        }
      }
    }
  }

  /** Updates live throughput rates, sparklines, filter chip counts, and the active detail sheet. */
  @Override
  public void render(List<Transfer> jobs) {
    if (isDestroyed()) {
      return;
    }
    loading.setVisibility(View.GONE);
    all = jobs;
    long down = 0;
    long up = 0;
    boolean active = false;
    for (Transfer t : jobs) {
      down += t.down;
      up += t.up;
      active |= t.active;
    }
    if (restoreActive && active && !app.running()) {
      app.launch();
    }
    restoreActive = false;
    rates[0].setText(Transfer.rate(down));
    rates[1].setText(Transfer.rate(up));
    traces[0].sample(down);
    traces[1].sample(up);
    filterRows();
    updateDetail(jobs);
  }

  /** Clears search and filter selections and scrolls back to the top of the transfer list. */
  @Override
  void showAll() {
    if (searchLayout.getVisibility() == View.VISIBLE) {
      toggleSearch();
    }
    filter = 0;
    filterChips[0].setChecked(true);
    filterRows();
    list.scrollToPosition(0);
  }

  private void filterRows() {
    if (adapter == null) {
      return;
    }
    String query =
        search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
    List<Transfer> displayed = new ArrayList<>();
    int activeCount = 0;
    int pausedCount = 0;
    int doneCount = 0;
    for (Transfer t : all) {
      if (t.active) {
        activeCount++;
      } else if (t.complete && t.error.isEmpty()) {
        doneCount++;
      } else {
        pausedCount++;
      }
      if (filter == 1 && !t.active) {
        continue;
      }
      if (filter == 2 && (t.active || t.complete && t.error.isEmpty())) {
        continue;
      }
      if (filter == 3 && !t.complete) {
        continue;
      }
      if (t.title.toLowerCase(Locale.ROOT).contains(query) || t.hash().contains(query)) {
        displayed.add(t);
      }
    }
    filterChips[0].setText(FILTER_LABELS[0] + " (" + all.size() + ")");
    filterChips[1].setText(FILTER_LABELS[1] + " (" + activeCount + ")");
    filterChips[2].setText(FILTER_LABELS[2] + " (" + pausedCount + ")");
    filterChips[3].setText(FILTER_LABELS[3] + " (" + doneCount + ")");
    filterChips[filter].setChecked(true);

    adapter.submitList(displayed);
    boolean isEmpty = displayed.isEmpty();
    emptyState.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
    list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    if (isEmpty) {
      boolean fresh = all.isEmpty() && filter == 0 && query.isEmpty();
      emptyTitle.setText(fresh ? R.string.empty_fresh_title : R.string.empty_filter_title);
      emptyCaption.setText(fresh ? R.string.empty_fresh_caption : R.string.empty_filter_caption);
      clearFiltersBtn.setVisibility(fresh ? View.GONE : View.VISIBLE);
    }
  }
}
