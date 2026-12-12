package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Task;

/** Dynamic widget row binding; every card reads the same persisted active-task state. */
public class WidgetService extends RemoteViewsService {
  @Override public RemoteViewsFactory onGetViewFactory(Intent intent) { return new RowFactory(this); }

  static final int[] ICON_RES = {
      R.drawable.ic_walk, R.drawable.ic_study, R.drawable.ic_eat,
      R.drawable.ic_sleep, R.drawable.ic_other
  };
  static final int[] GLOW_RES = {
      R.drawable.icbg_walk_glow, R.drawable.icbg_study_glow, R.drawable.icbg_eat_glow,
      R.drawable.icbg_sleep_glow, R.drawable.icbg_other_glow
  };
  static final int[] BG_NORMAL_RES = {
      R.drawable.icbg_walk, R.drawable.icbg_study, R.drawable.icbg_eat,
      R.drawable.icbg_sleep, R.drawable.icbg_other
  };
  static final int[] BG_DONE_RES = {
      R.drawable.icbg_walk_done, R.drawable.icbg_study_done, R.drawable.icbg_eat_done,
      R.drawable.icbg_sleep_done, R.drawable.icbg_other_done
  };
  static final int[] PILL_RES = {
      R.drawable.pill_walk, R.drawable.pill_study, R.drawable.pill_eat,
      R.drawable.pill_sleep, R.drawable.pill_other
  };
  static final int[] BAR_RES = {
      R.id.bar_walk, R.id.bar_study, R.id.bar_eat, R.id.bar_sleep, R.id.bar_other
  };
  private static final int TEXT_PRIMARY = 0xFFF1F5F9;
  private static final int TEXT_SECONDARY = 0xFF94A3B8;
  private static final int TEXT_TERTIARY = 0xFF8A94AB;
  private static final int TEXT_MUTED = 0xFF5A6478;
  private static final int TEXT_USED = 0xFFE6EBF4;
  private static final int SPLIT_UPCOMING = 0xFF465166;
  private static final int SPLIT_SEPARATOR = 0xFF657188;

  static RemoteViews buildRow(Context context, Data data, Task task) {
    if (data == null || task == null) return null;
    RemoteViews row = new RemoteViews(context.getPackageName(), R.layout.widget_row);
    boolean active = RoutineEngine.isActive(data, task.id);
    boolean complete = RoutineEngine.isComplete(data, task.id);
    boolean locked = data.state.phase != RoutineEngine.Phase.TRACKING;
    int icon = Math.max(0, Math.min(4, task.icon));
    int color = WidgetRenderer.COLOR[icon];

    row.setInt(R.id.row_card, "setBackgroundResource",
        active ? R.drawable.bg_row_active
            : complete || locked ? R.drawable.bg_row_dim : R.drawable.bg_row);
    row.setInt(R.id.glow, "setBackgroundResource", GLOW_RES[icon]);
    row.setViewVisibility(R.id.glow, active ? View.VISIBLE : View.GONE);
    row.setInt(R.id.icbg, "setBackgroundResource",
        active ? BG_NORMAL_RES[icon]
            : locked ? R.drawable.icbg_locked
            : complete ? BG_DONE_RES[icon] : BG_NORMAL_RES[icon]);
    row.setImageViewResource(R.id.ico, ICON_RES[icon]);
    row.setInt(R.id.ico, "setImageAlpha", locked ? 110 : complete ? 150 : 255);
    row.setViewVisibility(R.id.badge, complete ? View.VISIBLE : View.GONE);

    row.setTextViewText(R.id.name, task.name);
    row.setTextColor(R.id.name, complete && !active ? TEXT_TERTIARY : TEXT_PRIMARY);
    row.setInt(R.id.pill, "setBackgroundResource", PILL_RES[icon]);
    row.setTextColor(R.id.pill, color);
    row.setViewVisibility(R.id.pill, active ? View.VISIBLE : View.GONE);

    if (task.isSplit()) {
      row.setViewVisibility(R.id.progress_container, View.GONE);
      row.setViewVisibility(R.id.split_progress, View.VISIBLE);
      row.setTextViewText(R.id.split_progress, splitProgress(data, task, color));
    } else {
      row.setViewVisibility(R.id.progress_container, View.VISIBLE);
      row.setViewVisibility(R.id.split_progress, View.GONE);
      int[] bars = BAR_RES;
      for (int i = 0; i < bars.length; i++) {
        row.setInt(bars[i], "setMax", 1000);
        row.setInt(bars[i], "setProgress", RoutineEngine.progressPermille(data, task.id));
        row.setViewVisibility(bars[i], i == icon ? View.VISIBLE : View.GONE);
      }
    }

    long used = data.state.consumed(task.id);
    long planned = task.durationMinutes * RoutineEngine.MINUTE_MS;
    row.setTextViewText(R.id.used, Fmt.used(used, planned));
    row.setTextColor(R.id.used, locked ? TEXT_MUTED : complete ? TEXT_SECONDARY : TEXT_USED);
    String remaining;
    int remainingColor;
    String state;
    if (complete) {
      remaining = context.getString(R.string.complete_tick);
      remainingColor = color;
      state = remaining;
    } else if (locked) {
      remaining = context.getString(R.string.row_locked);
      remainingColor = TEXT_MUTED;
      state = remaining;
    } else {
      remaining = Fmt.remaining(RoutineEngine.remainingMs(data, task.id));
      remainingColor = TEXT_TERTIARY;
      state = active ? context.getString(R.string.status_active) : remaining;
    }
    row.setTextViewText(R.id.rem, remaining);
    row.setTextColor(R.id.rem, remainingColor);
    // The glyphs inside the row are decorative, so TalkBack gets one summary for the whole row.
    row.setContentDescription(R.id.item_root, context.getString(R.string.cd_widget_row,
        task.name, Fmt.used(used, planned), state));
    row.setOnClickFillInIntent(R.id.item_root, new Intent().putExtra("task_id", task.id));
    return row;
  }

  private static SpannableString splitProgress(Data data, Task task, int accent) {
    String text = RoutineEngine.splitBar(data, task.id);
    SpannableString result = new SpannableString(text);
    int cursor = 0;
    for (int part = 0; part < task.partsMinutes.length; part++) {
      int color;
      int status = RoutineEngine.splitPartStatus(data, task.id, part);
      if (status == 2) color = (accent & 0x00FFFFFF) | 0xBB000000;
      else if (status == 1) color = accent;
      else color = SPLIT_UPCOMING;
      int end = Math.min(text.length(), cursor + 4);
      if (end > cursor) result.setSpan(new ForegroundColorSpan(color), cursor, end,
          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      cursor = end;
      if (part + 1 < task.partsMinutes.length && cursor < text.length()) {
        result.setSpan(new ForegroundColorSpan(SPLIT_SEPARATOR), cursor, cursor + 1,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        cursor++;
      }
    }
    return result;
  }

  private static final class RowFactory implements RemoteViewsFactory {
    private final Context context;
    private Data data;
    RowFactory(Context context) { this.context = context; }

    @Override public void onCreate() { data = Tracker.load(context); }
    @Override public void onDataSetChanged() { Tracker.syncQuiet(context); data = Tracker.load(context); }
    @Override public void onDestroy() { }
    @Override public int getCount() { return data == null ? 0 : data.schedule.tasks.size(); }

    @Override public RemoteViews getViewAt(int position) {
      if (data == null) data = Tracker.load(context);
      if (data == null) data = RoutineEngine.freshData(System.currentTimeMillis(), java.util.TimeZone.getDefault());
      if (position < 0 || position >= data.schedule.tasks.size()) return null;
      return buildRow(context, data, data.schedule.tasks.get(position));
    }

    @Override public RemoteViews getLoadingView() { return null; }
    @Override public int getViewTypeCount() { return 1; }
    @Override public long getItemId(int position) {
      if (data == null || position < 0 || position >= data.schedule.tasks.size()) return position;
      return data.schedule.tasks.get(position).id.hashCode();
    }
    @Override public boolean hasStableIds() { return true; }
  }
}
