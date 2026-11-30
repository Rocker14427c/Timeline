package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * Binds the widget's scrollable activity list. The factory re-settles the engine on every
 * data change (so even a launcher-initiated rebind shows exact, current times) and emits
 * one row RemoteViews per task in the current plan. Row taps use fill-in intents merged into
 * the pending-intent template set by the renderer.
 */
public class WidgetService extends RemoteViewsService {

  @Override
  public RemoteViewsFactory onGetViewFactory(Intent intent) {
    return new RowFactory(this);
  }

  private static final int TEXT_PRIMARY = 0xFFF1F5F9;
  private static final int TEXT_SECONDARY = 0xFF94A3B8;
  private static final int TEXT_TERTIARY = 0xFF8A94AB;
  private static final int TEXT_MUTED = 0xFF5A6478;
  private static final int TEXT_USED = 0xFFE6EBF4;

  static final int[] BAR_RES = {
      R.id.bar_walk, R.id.bar_study, R.id.bar_eat, R.id.bar_sleep, R.id.bar_other};

  /** Resolve "<prefix><key><suffix>" to a drawable id, falling back to key "other". */
  private static int res(Context c, String prefix, String key, String suffix) {
    String base = (key == null || key.trim().isEmpty()) ? "other" : key;
    int id = c.getResources().getIdentifier(prefix + base + suffix, "drawable",
        c.getPackageName());
    if (id == 0 && !"other".equals(base)) {
      id = c.getResources().getIdentifier(prefix + "other" + suffix, "drawable",
          c.getPackageName());
    }
    return id;
  }

  /** Style key → the row's ProgressBar id (rows host one bar per shipped colour). */
  static int barResFor(String style) {
    for (int i = 0; i < WidgetRenderer.STYLES.length; i++) {
      if (WidgetRenderer.STYLES[i].equals(style)) return BAR_RES[i];
    }
    return R.id.bar_other;
  }

  /** Builds the RemoteViews for one task row. */
  static RemoteViews buildRow(Context c, State s, Plan plan, int i) {
    RemoteViews row = new RemoteViews(c.getPackageName(), R.layout.widget_row);
    boolean active = TrackerEngine.isActive(s, i);
    boolean complete = TrackerEngine.isComplete(s, plan, i);
    boolean locked = s.phase != TrackerEngine.Phase.TRACKING;
    String style = plan.style[i];
    int color = WidgetRenderer.colorFor(style);

    // Card surface: subtly lifted while active, dimmed when locked/completed.
    row.setInt(R.id.row_card, "setBackgroundResource",
        active ? R.drawable.bg_row_active
            : (complete || locked) ? R.drawable.bg_row_dim
            : R.drawable.bg_row);

    // Icon button: glow ring, coloured circle, glyph, completion badge.
    row.setInt(R.id.glow, "setBackgroundResource", res(c, "icbg_", style, "_glow"));
    row.setViewVisibility(R.id.glow, active ? View.VISIBLE : View.GONE);
    row.setInt(R.id.icbg, "setBackgroundResource",
        locked ? R.drawable.icbg_locked
            : complete ? res(c, "icbg_", style, "_done")
            : res(c, "icbg_", style, ""));
    row.setImageViewResource(R.id.ico, WidgetRenderer.iconRes(c, plan.icon[i]));
    row.setInt(R.id.ico, "setImageAlpha", locked ? 110 : complete ? 150 : 255);
    row.setViewVisibility(R.id.badge, complete ? View.VISIBLE : View.GONE);

    // Name + ACTIVE pill.
    row.setTextViewText(R.id.name, plan.name[i]);
    row.setTextColor(R.id.name, (complete && !active) ? TEXT_TERTIARY : TEXT_PRIMARY);
    row.setInt(R.id.pill, "setBackgroundResource", res(c, "pill_", style, ""));
    row.setTextColor(R.id.pill, color);
    row.setViewVisibility(R.id.pill, active ? View.VISIBLE : View.GONE);

    // Progress bars: the row hosts one bar per shipped colour; only this row's is visible,
    // so the filled portion always uses exactly the task's colour.
    int mine = barResFor(style);
    for (int j = 0; j < BAR_RES.length; j++) {
      row.setInt(BAR_RES[j], "setMax", 1000);
      row.setInt(BAR_RES[j], "setProgress", TrackerEngine.progressOf(s, plan, i));
      row.setViewVisibility(BAR_RES[j], BAR_RES[j] == mine ? View.VISIBLE : View.GONE);
    }

    // Split-part segments: ----|----|---- (shown only for split tasks).
    String segs = WidgetRenderer.splitSegments(s, plan, i);
    if (segs.isEmpty()) {
      row.setViewVisibility(R.id.segments, View.GONE);
    } else {
      row.setTextViewText(R.id.segments, segs);
      row.setTextColor(R.id.segments, color);
      row.setViewVisibility(R.id.segments, View.VISIBLE);
    }

    // Times.
    row.setTextViewText(R.id.used, Fmt.used(s.consumed[i], plan.limit[i]));
    row.setTextColor(R.id.used, locked ? TEXT_MUTED : complete ? TEXT_SECONDARY : TEXT_USED);
    String remText;
    int remColor;
    if (complete) {
      remText = "Completed ✓";
      remColor = color;
    } else if (locked) {
      remText = "Locked";
      remColor = TEXT_MUTED;
    } else {
      remText = Fmt.remaining(TrackerEngine.remainingOf(s, plan, i));
      remColor = TEXT_TERTIARY;
    }
    row.setTextViewText(R.id.rem, remText);
    row.setTextColor(R.id.rem, remColor);

    // Whole row tappable: fill-in extras merge into the template on tap.
    row.setOnClickFillInIntent(R.id.item_root,
        new Intent().putExtra("id", i));
    return row;
  }

  static final class RowFactory implements RemoteViewsFactory {
    private final Context ctx;
    private State state;
    private Plan plan;

    RowFactory(Context ctx) {
      this.ctx = ctx;
    }

    @Override
    public void onCreate() {
      plan = Tracker.loadPlan(ctx);
      state = Tracker.load(ctx);
    }

    @Override
    public void onDataSetChanged() {
      // Settle first so even a launcher-initiated rebind shows exact current times.
      Tracker.syncQuiet(ctx);
      plan = Tracker.loadPlan(ctx);
      state = Tracker.load(ctx);
    }

    @Override
    public void onDestroy() {
    }

    @Override
    public int getCount() {
      if (plan == null) {
        plan = Tracker.loadPlan(ctx);
      }
      return plan.count();
    }

    @Override
    public RemoteViews getViewAt(int position) {
      if (plan == null) {
        plan = Tracker.loadPlan(ctx);
      }
      if (state == null) {
        state = Tracker.load(ctx);
      }
      if (state == null) {
        state = new State();
        com.timeline24.tracker.core.TrackerEngine.freshInstall(
            state, plan, System.currentTimeMillis(), java.util.TimeZone.getDefault());
      }
      if (position < 0 || position >= plan.count()) {
        return null;
      }
      return buildRow(ctx, state, plan, position);
    }

    @Override
    public RemoteViews getLoadingView() {
      return null; // system default loading view
    }

    @Override
    public int getViewTypeCount() {
      return 1;
    }

    @Override
    public long getItemId(int position) {
      return position;
    }

    @Override
    public boolean hasStableIds() {
      return true;
    }
  }
}
