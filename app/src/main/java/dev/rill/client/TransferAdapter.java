package dev.rill.client;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.res.ColorStateList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import java.util.Objects;

/** {@link ListAdapter} rendering transfer cards with {@link DiffUtil} updates. */
final class TransferAdapter extends ListAdapter<Transfer, TransferAdapter.CardHolder> {
  /** Card tap and primary action button callbacks. */
  interface Listener {
    void onCardClick(Transfer t);

    void onActionClick(Transfer t);
  }

  private static final DiffUtil.ItemCallback<Transfer> DIFF =
      new DiffUtil.ItemCallback<Transfer>() {
        @Override
        public boolean areItemsTheSame(Transfer a, Transfer b) {
          return a.id.equals(b.id);
        }

        @Override
        public boolean areContentsTheSame(Transfer a, Transfer b) {
          return a.title.equals(b.title)
              && a.status().equals(b.status())
              && a.error.equals(b.error)
              && a.done == b.done
              && a.total == b.total
              && a.down == b.down
              && a.up == b.up
              && a.peers == b.peers
              && a.active == b.active
              && a.complete == b.complete
              && a.choose == b.choose
              && a.blockedCount() == b.blockedCount()
              && a.suspiciousCount() == b.suspiciousCount();
        }
      };

  private final Ui ui;
  private final Listener listener;

  TransferAdapter(Ui ui, Listener listener) {
    super(DIFF);
    this.ui = ui;
    this.listener = listener;
  }

  @Override
  public CardHolder onCreateViewHolder(ViewGroup parent, int viewType) {
    MaterialCardView card = new MaterialCardView(ui);
    RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
    lp.setMargins(0, 0, 0, ui.dp(10));
    card.setLayoutParams(lp);
    card.setCardBackgroundColor(ui.surface);
    card.setStrokeColor(ColorStateList.valueOf(ui.line));
    card.setStrokeWidth(ui.dp(1));
    card.setRadius(ui.dp(20));
    card.setCardElevation(0);

    LinearLayout inner = ui.stack();
    ui.pad(inner, 16, 14);
    card.addView(inner, MATCH_PARENT, WRAP_CONTENT);

    LinearLayout top = ui.row();
    LinearLayout names = ui.stack();
    TextView title = ui.text("", 16, ui.ink, true);
    ui.limit(title, 2);
    TextView status = ui.text("", 13, ui.accent, true);
    names.addView(title);
    ui.gap(names, 4);
    names.addView(status);
    top.addView(names, ui.flex());
    ui.gap(top, 10);

    ImageButton action = ui.tool(R.drawable.play, "Resume", v -> {});
    action.setBackground(ui.ripple(ui.tint, 22));
    top.addView(action, ui.dp(48), ui.dp(48));
    inner.addView(top, ui.fill());

    TextView securityBadge = ui.badge("", ui.red, ui.redTint);
    securityBadge.setVisibility(View.GONE);
    LinearLayout.LayoutParams badgeLp = ui.fill();
    badgeLp.width = WRAP_CONTENT;
    badgeLp.topMargin = ui.dp(8);
    inner.addView(securityBadge, badgeLp);

    ui.gap(inner, 12);
    LinearProgressIndicator meter = ui.progressBar();
    inner.addView(meter, MATCH_PARENT, WRAP_CONTENT);
    ui.gap(inner, 8);

    LinearLayout stats = ui.row();
    TextView bytes = ui.text("", 13, ui.muted, false);
    TextView percent = ui.text("", 13, ui.ink, true);
    stats.addView(bytes, ui.flex());
    stats.addView(percent);
    inner.addView(stats, ui.fill());

    TextView info = ui.text("", 13, ui.muted, false);
    info.setPadding(0, ui.dp(6), 0, 0);
    inner.addView(info, ui.fill());

    return new CardHolder(card, title, status, securityBadge, meter, bytes, percent, info, action);
  }

  @Override
  public void onBindViewHolder(CardHolder h, int position) {
    Transfer t = getItem(position);
    h.title.setText(t.title);
    h.status.setText(t.status());
    h.status.setTextColor(t.error.isEmpty() ? ui.accent : ui.red);

    int blocked = t.blockedCount();
    int suspicious = t.suspiciousCount();
    if (blocked > 0) {
      h.securityBadge.setVisibility(View.VISIBLE);
      h.securityBadge.setText(blocked + " blocked file(s)");
      h.securityBadge.setTextColor(ui.red);
      h.securityBadge.setBackground(ui.shape(ui.redTint, 8));
    } else if (suspicious > 0) {
      h.securityBadge.setVisibility(View.VISIBLE);
      h.securityBadge.setText(suspicious + " suspicious file(s)");
      h.securityBadge.setTextColor(ui.warning);
      h.securityBadge.setBackground(ui.shape(ui.warningTint, 8));
    } else {
      h.securityBadge.setVisibility(View.GONE);
    }

    if (t.active && t.total == 0) {
      h.meter.setVisibility(View.VISIBLE);
      h.meter.setIndeterminate(true);
    } else if (t.total == 0) {
      h.meter.setVisibility(View.GONE);
    } else {
      h.meter.setVisibility(View.VISIBLE);
      h.meter.setIndeterminate(false);
      h.meter.setProgress(t.percent(), true);
    }

    h.bytes.setText(
        t.total == 0 ? "Size unknown" : Transfer.bytes(t.done) + " / " + Transfer.bytes(t.total));
    h.percent.setText(t.total == 0 ? "" : t.percent() + "%");

    String desc = t.error;
    if (t.active && desc.isEmpty()) {
      desc =
          "↓ "
              + Transfer.rate(t.down)
              + "    ↑ "
              + Transfer.rate(t.up)
              + "    "
              + (t.down > 0 && !t.complete
                  ? t.eta() + " left"
                  : ui.getResources().getQuantityString(R.plurals.peers, t.peers, t.peers));
    }
    h.info.setText(desc);
    h.info.setVisibility(desc.isEmpty() ? View.GONE : View.VISIBLE);
    h.info.setTextColor(t.error.isEmpty() ? ui.muted : ui.red);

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
    h.action.setImageDrawable(ui.icon(res, ui.accent, 22));
    h.action.setContentDescription(label + " " + t.title);
    h.action.setTooltipText(label);
    h.action.setOnClickListener(
        v -> {
          if (!t.active && t.complete) {
            listener.onCardClick(t);
          } else {
            listener.onActionClick(t);
          }
        });
    h.card.setOnClickListener(v -> listener.onCardClick(t));
  }

  /** View holder binding a single Material transfer card. */
  static final class CardHolder extends RecyclerView.ViewHolder {
    final MaterialCardView card;
    final TextView title;
    final TextView status;
    final TextView securityBadge;
    final LinearProgressIndicator meter;
    final TextView bytes;
    final TextView percent;
    final TextView info;
    final ImageButton action;

    CardHolder(
        MaterialCardView card,
        TextView title,
        TextView status,
        TextView securityBadge,
        LinearProgressIndicator meter,
        TextView bytes,
        TextView percent,
        TextView info,
        ImageButton action) {
      super(card);
      this.card = Objects.requireNonNull(card);
      this.title = title;
      this.status = status;
      this.securityBadge = securityBadge;
      this.meter = meter;
      this.bytes = bytes;
      this.percent = percent;
      this.info = info;
      this.action = action;
    }
  }
}
