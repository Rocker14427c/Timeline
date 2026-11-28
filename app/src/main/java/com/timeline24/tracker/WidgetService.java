package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * Binds the widget's scrollable activity list. The factory re-settles the engine on every
 * data change (so even a launcher-initiated rebind shows exact, current times) and emits
 * one row RemoteViews per activity. Row taps use fill-in intents merged into the
 * pending-intent template set by the renderer.
 */
public class WidgetService extends RemoteViewsService {

  @Override
  public RemoteViewsFactory onGetViewFactory(Intent intent) {
    return new RowFactory(this);
  }

  static final int[] ICON_RES = {
      R.drawable.ic_walk, R.drawable.ic_study, R.drawable.ic_eat,
      R.drawable.ic_sleep, R.drawable.ic_other};
  static final int[] GLOW_RES = {
      R.drawable.icbg_walk_glow, R.drawable.icbg_study_glow, R.drawable.icbg_eat_glow,
      R.drawable.icbg_sleep_glow, R.drawable.icbg_other_glow};
  static final int[] BG_NORMAL_RES = {
      R.drawable.icbg_walk, R.drawable.icbg_study, R.drawable.icbg_eat,
      R.drawable.icbg_sleep, R.drawable.icbg_other};
  static final int[] BG_DONE_RES = {
      R.drawable.icbg_walk_done, R.drawable.icbg_study_done, R.drawable.icbg_eat_done,
      R.drawable.icbg_sleep_done, R.drawable.icbg_other_done};
  static final int[] PILL_RES = {
      R.drawable.pill_walk, R.drawable.pill_study, R.drawable.pill_eat,
      R.drawable.pill_sleep, R.drawable.pill_other};
  static final int[] BAR_RES = {
      R.id.bar_walk, R.id.bar_study, R.id.bar_eat, R.id.bar_sleep, R.id.bar_other};

  private static final int TEXT_PRIMARY = 0xFFF1F5F9;
  private static final int TEXT_SECONDARY = 0xFF94A3B8;
  private static final int TEXT_TERTIARY = 0xFF8A94AB;
  private static final int TEXT_MUTED = 0xFF5A6478;
  private static final int TEXT_USED = 0xFFE6EBF4;

  /** Builds the RemoteViews for one activity row. Shared with MainActivity's preview. */
  static RemoteViews buildRow(Context c, State s, int i) {
    RemoteViews row = new RemoteViews(c.getPackageName(), R.layout.widget_row);
    boolean active = TrackerEngine.isActive(s, i);
    boolean complete = TrackerEngine.isComplete(s, i);
    boolean locked = s.phase != TrackerEngine.Phase.TRACKING;
    int color = WidgetRenderer.COLOR[i];

    // Card surface: subtly lifted while active, dimmed when locked/completed.
    row.setInt(R.id.row_card, "setBackgroundResource",
        active ? R.drawable.bg_row_active
            : (complete || locked) ? R.drawable.bg_row_dim
            : R.drawable.bg_row);

    // Icon button: glow ring, coloured circle, glyph, completion badge.
    row.setInt(R.id.glow, "setBackgroundResource", GLOW_RES[i]);
    row.setViewVisibility(R.id.glow, active ? View.VISIBLE : View.GONE);
    row.setInt(R.id.icbg, "setBackgroundResource",
        active ? BG_NORMAL_RES[i]
            : locked ? R.drawable.icbg_locked
            : complete ? BG_DONE_RES[i]
            : BG_NORMAL_RES[i]);
    row.setImageViewResource(R.id.ico, ICON_RES[i]);
    row.setInt(R.id.ico, "setImageAlpha", locked ? 110 : complete ? 150 : 255);
    row.setViewVisibility(R.id.badge, complete ? View.VISIBLE : View.GONE);

    // Name + ACTIVE pill.
    row.setTextViewText(R.id.name, TrackerEngine.NAMES[i]);
    row.setTextColor(R.id.name, (complete && !active) ? TEXT_TERTIARY : TEXT_PRIMARY);
    row.setInt(R.id.pill, "setBackgroundResource", PILL_RES[i]);
    row.setTextColor(R.id.pill, color);
    row.setViewVisibility(R.id.pill, active ? View.VISIBLE : View.GONE);

    // Progress bars: the row hosts one bar per activity colour; only this row's is visible,
    // so the filled portion always uses exactly the activity's colour.
    for (int j = 0; j < TrackerEngine.COUNT; j++) {
      row.setInt(BAR_RES[j], "setMax", 1000);
      row.setInt(BAR_RES[j], "setProgress", TrackerEngine.progressOf(s, j));
      row.setViewVisibility(BAR_RES[j], j == i ? View.VISIBLE : View.GONE);
    }

    // Times.
    row.setTextViewText(R.id.used, Fmt.used(s.consumed[i], TrackerEngine.LIMITS[i]));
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
      remText = Fmt.remaining(TrackerEngine.remainingOf(s, i));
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

    RowFactory(Context ctx) {
      this.ctx = ctx;
    }

    @Override
    public void onCreate() {
      state = Tracker.load(ctx);
    }

    @Override
    public void onDataSetChanged() {
      // Settle first so even a launcher-initiated rebind shows exact current times.
      Tracker.syncQuiet(ctx);
      state = Tracker.load(ctx);
    }

    @Override
    public void onDestroy() {
    }

    @Override
    public int getCount() {
      return TrackerEngine.COUNT;
    }

    @Override
    public RemoteViews getViewAt(int position) {
      if (state == null) {
        state = Tracker.load(ctx);
      }
      if (state == null) {
        state = new State();
        com.timeline24.tracker.core.TrackerEngine.freshInstall(
            state, System.currentTimeMillis(), java.util.TimeZone.getDefault());
      }
      if (position < 0 || position >= TrackerEngine.COUNT) {
        return null;
      }
      return buildRow(ctx, state, position);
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
