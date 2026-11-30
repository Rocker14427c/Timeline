package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.widget.RemoteViews;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * Builds the widget's root RemoteViews: header, state banner and the scrollable activity
 * list. The rows themselves are bound by {@link WidgetService}'s factory so the list can
 * scroll and always shows the freshest settled state.
 *
 * <p><b>Live countdown:</b> the header countdown is anchored to the remaining wall-clock
 * duration whenever the view is rebound; a native {@link android.widget.Chronometer} then
 * ticks second-by-second in the launcher process between app updates. Automatic alarms still
 * settle the engine and repaint at task/part boundaries. Every render writes ALL dynamic
 * fields so no stale attribute can survive an update.
 *
 * <p><b>Split parts:</b> split tasks render their parts as segments inside the row —
 * {@code ----|----|----} — with completed parts filled in. Tapping a split task runs the
 * next incomplete part; when a part fills, the task stops and the catch-all takes over.
 */
public final class WidgetRenderer {

  // Colour palettes keyed by task style.
  public static final String[] STYLES = {"walk", "study", "eat", "sleep", "other"};

  public static final String[] STYLE_COLORS_HEX = {
      "#F5B942", "#F06470", "#36B779", "#A78BFA", "#94A3B8"};

  /** Icon glyph keys, in picker order (the five built-ins first). */
  public static final String[] ICONS = {
      "walk", "study", "eat", "sleep", "other",
      "briefcase", "book", "coffee", "music", "dumbbell",
      "drop", "heart", "star", "leaf", "phone"};

  private static final int TEXT_PRIMARY = 0xFFF1F5F9;
  private static final int TEXT_SECONDARY = 0xFF94A3B8;
  private static final int TEXT_TERTIARY = 0xFF8A94AB;
  private static final int CORAL = 0xFFF06470;

  private WidgetRenderer() {}

  /** 0xFFRRGGBB for a style key; slate grey for unknown keys. */
  public static int colorFor(String style) {
    if (style != null) {
      for (int i = 0; i < STYLES.length; i++) {
        if (STYLES[i].equals(style)) {
          return (0xFF000000 | Integer.parseInt(STYLE_COLORS_HEX[i].substring(1), 16));
        }
      }
    }
    return 0xFF94A3B8;
  }

  /** Drawable id for an icon glyph key; falls back to the generic "other" glyph. */
  public static int iconRes(Context c, String iconKey) {
    if (iconKey == null || iconKey.trim().isEmpty()) iconKey = "other";
    int id = c.getResources().getIdentifier("ic_" + iconKey, "drawable", c.getPackageName());
    if (id == 0) {
      id = c.getResources().getIdentifier("ic_other", "drawable", c.getPackageName());
    }
    return id;
  }

  private static int dotRes(Context c, String style) {
    int id = 0;
    if (style != null) {
      id = c.getResources().getIdentifier("dot_" + style, "drawable", c.getPackageName());
    }
    if (id == 0) {
      id = c.getResources().getIdentifier("dot_grey", "drawable", c.getPackageName());
    }
    return id;
  }

  /**
   * Builds the split-parts segment string for a row: {@code ----|----|----}
   * where each {@code -} block is a part and {@code |} is a part boundary.
   * Completed parts are shown filled ({@code ####}), pending parts as dashes.
   */
  public static String splitSegments(State s, Plan p, int i) {
    if (!p.isSplit(i)) return "";
    StringBuilder b = new StringBuilder();
    int total = p.partCount[i];
    int cp = TrackerEngine.currentPart(s, i);
    boolean running = s.phase == Phase.TRACKING && s.active == i;
    for (int j = 0; j < total; j++) {
      boolean done = s.partDone[i][j];
      boolean cur = running && cp == j;
      if (done) {
        b.append("####");
      } else if (cur) {
        b.append(">>>>");
      } else {
        b.append("----");
      }
      if (j < total - 1) b.append("|");
    }
    return b.toString();
  }

  public static RemoteViews build(Context c, State s, Plan plan) {
    RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_root);
    long now = System.currentTimeMillis();

    // Header dot + status.
    boolean hasActive = s.phase == Phase.TRACKING && s.active >= 0 && s.active < plan.count();
    rv.setInt(R.id.header_dot, "setBackgroundResource",
        hasActive ? dotRes(c, plan.style[s.active]) : R.drawable.dot_grey);

    int statusColor;
    if (s.phase == Phase.WAITING) {
      statusColor = TEXT_SECONDARY;
    } else if (hasActive) {
      statusColor = colorFor(plan.style[s.active]);
    } else {
      statusColor = CORAL;
    }

    rv.setTextColor(R.id.header_status, statusColor);
    if (hasActive) {
      rv.setTextViewText(R.id.header_status, plan.name[s.active]);
    } else {
      rv.setTextViewText(R.id.header_status,
          s.phase == Phase.WAITING ? "Waiting" : "User Left ❌");
    }

    // Keep the top-right countdown live even if AlarmManager coalesces a background tick.
    // Chronometer uses elapsedRealtime, so a wall-clock correction cannot make it jump.
    boolean hasCountdown = hasActive || s.phase == Phase.WAITING || s.phase == Phase.USER_LEFT;
    if (hasCountdown) {
      long liveRemaining;
      if (hasActive) {
        long settledRemaining = TrackerEngine.currentPartRemaining(s, plan, s.active);
        long wallElapsed = Math.max(0L, now - s.lastSettleWall);
        liveRemaining = Math.max(0L, settledRemaining - wallElapsed);
      } else {
        // This is already an absolute wall-clock difference; do not subtract the settle gap
        // a second time for WAITING or USER_LEFT.
        liveRemaining = Math.max(0L, s.nextMidnight - now);
      }
      long base = SystemClock.elapsedRealtime() + liveRemaining;
      rv.setChronometerCountDown(R.id.header_countdown, true);
      rv.setChronometer(R.id.header_countdown, base, "%s", true);
      rv.setTextColor(R.id.header_countdown, statusColor);
      rv.setViewVisibility(R.id.header_countdown, android.view.View.VISIBLE);
    } else {
      rv.setChronometerCountDown(R.id.header_countdown, false);
      rv.setChronometer(R.id.header_countdown, SystemClock.elapsedRealtime(), "%s", false);
      rv.setViewVisibility(R.id.header_countdown, android.view.View.GONE);
    }

    // Streak chip on the header (shown when streak >= 3).
    if (s.streak >= 3) {
      rv.setViewVisibility(R.id.header_streak, android.view.View.VISIBLE);
      rv.setTextViewText(R.id.header_streak, "🔥 " + s.streak + "d");
      rv.setTextColor(R.id.header_streak, 0xFFF5B942);
    } else {
      rv.setViewVisibility(R.id.header_streak, android.view.View.GONE);
    }

    String boundary = Fmt.minuteOfDay(plan.boundaryMinute);
    if (s.phase == Phase.WAITING) {
      rv.setViewVisibility(R.id.banner, android.view.View.VISIBLE);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner);
      rv.setTextViewText(R.id.banner_left, "Starts at " + boundary);
      rv.setTextColor(R.id.banner_left, TEXT_PRIMARY);
      rv.setTextViewText(R.id.banner_right,
          Fmt.countdown(Math.max(0L, s.nextMidnight - now)));
      rv.setTextColor(R.id.banner_right, TEXT_SECONDARY);
    } else if (s.phase == Phase.USER_LEFT) {
      rv.setViewVisibility(R.id.banner, android.view.View.VISIBLE);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner_red);
      rv.setTextViewText(R.id.banner_left, "User Left ❌");
      rv.setTextColor(R.id.banner_left, CORAL);
      // Live countdown to reset.
      long toReset = Math.max(0L, s.nextMidnight - now);
      rv.setTextViewText(R.id.banner_right, "Resets in " + Fmt.hms(toReset));
      rv.setTextColor(R.id.banner_right, TEXT_TERTIARY);
    } else {
      rv.setViewVisibility(R.id.banner, android.view.View.GONE);
    }

    // Scrollable activity list (rows bound by WidgetService from the freshest state).
    rv.setRemoteAdapter(R.id.list, new Intent(c, WidgetService.class));
    rv.setEmptyView(R.id.list, R.id.list_loading);
    rv.setPendingIntentTemplate(R.id.list, Tracker.listTapTemplate(c));

    return rv;
  }
}
