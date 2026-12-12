package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Task;
import com.timeline24.tracker.ui.TimeFmt;

/** Root RemoteViews builder. The launcher-owned Chronometer is the live, low-power ticker. */
public final class WidgetRenderer {
  static final int[] COLOR = {
      0xFFF5B942, 0xFFF06470, 0xFF36B779, 0xFFA78BFA, 0xFF94A3B8
  };
  static final int[] DOT_RES = {
      R.drawable.dot_walk, R.drawable.dot_study, R.drawable.dot_eat,
      R.drawable.dot_sleep, R.drawable.dot_other
  };
  private static final int TEXT_PRIMARY = 0xFFF1F5F9;
  private static final int TEXT_SECONDARY = 0xFF94A3B8;
  private static final int CORAL = 0xFFF06470;

  private WidgetRenderer() {}

  /** @param preview use an inline row host instead of the launcher collection adapter. */
  public static RemoteViews build(Context context, Data data, boolean preview) {
    RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_root);
    views.setOnClickPendingIntent(R.id.header_refresh, Tracker.refreshIntent(context));
    if (data == null || data.state == null) return views;
    long now = System.currentTimeMillis();
    long elapsedNow = SystemClock.elapsedRealtime();
    RoutineEngine.State state = data.state;
    Task active = data.schedule.find(state.activeId);
    boolean tracking = state.phase == Phase.TRACKING && active != null;
    int icon = active == null ? RoutineEngine.ICON_OTHER : Math.max(0, Math.min(4, active.icon));

    views.setInt(R.id.header_dot, "setBackgroundResource",
        tracking ? DOT_RES[icon] : R.drawable.dot_grey);
    views.setTextColor(R.id.header_status, tracking ? COLOR[icon]
        : state.phase == Phase.USER_LEFT ? CORAL : TEXT_SECONDARY);
    views.setViewVisibility(R.id.header_countdown, tracking ? View.VISIBLE : View.GONE);
    if (tracking) {
      long remaining = RoutineEngine.liveRemainingMs(data, now);
      views.setTextViewText(R.id.header_status, active.name + " •");
      views.setChronometer(R.id.header_countdown, elapsedNow + Math.max(0L, remaining),
          context.getString(R.string.remaining_short), true);
      views.setChronometerCountDown(R.id.header_countdown, true);
      views.setTextColor(R.id.header_countdown, TEXT_SECONDARY);
    } else {
      // RemoteViews updates reuse the launcher's Chronometer instance. Stop its previous
      // countdown when the tracker leaves a live state so hidden timers cannot keep ticking.
      views.setChronometer(R.id.header_countdown, elapsedNow, "", false);
    }
    if (state.phase == Phase.WAITING) {
      views.setTextViewText(R.id.header_status, context.getString(R.string.hero_waiting));
      views.setViewVisibility(R.id.header_countdown, View.GONE);
    } else if (state.phase == Phase.COMPLETED) {
      views.setTextViewText(R.id.header_status,
          context.getString(R.string.widget_state_completed));
      views.setViewVisibility(R.id.header_countdown, View.GONE);
    } else {
      views.setTextViewText(R.id.header_status,
          context.getString(R.string.widget_state_user_left));
      views.setViewVisibility(R.id.header_countdown, View.GONE);
    }

    if (state.phase != Phase.WAITING) {
      // Stop the previous waiting countdown before reusing this Chronometer for static text.
      views.setChronometer(R.id.banner_right, elapsedNow, "", false);
    }
    if (state.phase == Phase.WAITING) {
      views.setViewVisibility(R.id.banner, View.VISIBLE);
      views.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner);
      views.setTextViewText(R.id.banner_left, context.getString(R.string.widget_state_waiting,
          TimeFmt.clock(context, state.nextMidnight)));
      views.setTextColor(R.id.banner_left, TEXT_PRIMARY);
      long delay = Math.max(0L, state.nextMidnight - now);
      views.setChronometer(R.id.banner_right, elapsedNow + delay,
          context.getString(R.string.hero_starts_in), true);
      views.setChronometerCountDown(R.id.banner_right, true);
      views.setTextColor(R.id.banner_right, TEXT_SECONDARY);
    } else if (state.phase == Phase.USER_LEFT) {
      views.setViewVisibility(R.id.banner, View.VISIBLE);
      views.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner_red);
      views.setTextViewText(R.id.banner_left,
          context.getString(R.string.widget_state_user_left));
      views.setTextColor(R.id.banner_left, CORAL);
      views.setTextViewText(R.id.banner_right, context.getString(R.string.widget_resets,
          TimeFmt.clock(context, state.nextMidnight)));
      views.setTextColor(R.id.banner_right, TEXT_SECONDARY);
    } else {
      views.setViewVisibility(R.id.banner, View.GONE);
    }

    views.setViewVisibility(R.id.list, preview ? View.GONE : View.VISIBLE);
    views.setViewVisibility(R.id.preview_row_host, preview ? View.VISIBLE : View.GONE);
    if (!preview) {
      views.setRemoteAdapter(R.id.list, new Intent(context, WidgetService.class));
      views.setEmptyView(R.id.list, R.id.list_loading);
      views.setPendingIntentTemplate(R.id.list, Tracker.listTapTemplate(context));
    }
    return views;
  }
}
