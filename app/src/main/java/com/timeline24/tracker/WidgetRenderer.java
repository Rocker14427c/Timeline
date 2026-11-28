package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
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
 * <p>The header (and the waiting banner) render their countdown as plain TextViews that are
 * <b>rebuilt by the app on every repaint</b> — the minute tick (and every tap) rewrites the
 * whole line, so a stale task name can never survive an update. (v1.2 used a
 * launcher-rendered Chronometer for second-by-second ticks; on some launchers the running
 * chronometer kept showing the previous task's name and countdown after an activity switch,
 * because the per-second ticking state never made it onto the recycled view tree. Rebinding
 * the text through the same path as every other widget field fixes that class of bug.)
 *
 * Tapping the header (or its refresh glyph, or the banner) forces a full settle + repaint
 * on demand. Every render writes ALL dynamic fields so no stale attribute can survive an
 * update.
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
   * @param preview when true the scrollable list is hidden and an inline container is
   *                shown instead, into which MainActivity applies the real row views.
   */
  public static RemoteViews build(Context c, State s, Plan plan, boolean preview) {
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
      // "Sleep · 5:58:14 left" — rebuilt on every repaint (minute tick + every tap).
      rv.setTextViewText(R.id.header_status,
          plan.name[s.active] + " · " + Fmt.hms(TrackerEngine.remainingOf(s, plan, s.active))
              + " left");
    } else {
      rv.setTextViewText(R.id.header_status,
          s.phase == Phase.WAITING ? "Waiting" : "User Left ❌");
    }

    // Tap-to-refresh: the whole header (and the refresh glyph on it) re-settles the
    // engine against the system clock and repaints the widget on demand.
    android.app.PendingIntent refresh = Tracker.refreshPendingIntent(c);
    rv.setOnClickPendingIntent(R.id.header_root, refresh);
    rv.setOnClickPendingIntent(R.id.header_refresh, refresh);

    String boundary = Fmt.minuteOfDay(plan.boundaryMinute);
    if (s.phase == Phase.WAITING) {
      rv.setViewVisibility(R.id.banner, android.view.View.VISIBLE);
      rv.setOnClickPendingIntent(R.id.banner, refresh);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner);
      rv.setTextViewText(R.id.banner_left, "Starts at " + boundary);
      rv.setTextColor(R.id.banner_left, TEXT_PRIMARY);
      rv.setTextViewText(R.id.banner_right,
          Fmt.countdown(Math.max(0L, s.nextMidnight - now)));
      rv.setTextColor(R.id.banner_right, TEXT_SECONDARY);
    } else if (s.phase == Phase.USER_LEFT) {
      rv.setViewVisibility(R.id.banner, android.view.View.VISIBLE);
      rv.setOnClickPendingIntent(R.id.banner, refresh);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner_red);
      rv.setTextViewText(R.id.banner_left, "User Left ❌");
      rv.setTextColor(R.id.banner_left, CORAL);
      rv.setTextViewText(R.id.banner_right, "Resets at " + boundary);
      rv.setTextColor(R.id.banner_right, TEXT_TERTIARY);
    } else {
      rv.setViewVisibility(R.id.banner, android.view.View.GONE);
    }

    // Scrollable activity list (rows bound by WidgetService from the freshest state).
    rv.setViewVisibility(R.id.list, preview ? android.view.View.GONE : android.view.View.VISIBLE);
    rv.setViewVisibility(R.id.preview_row_host, preview
        ? android.view.View.VISIBLE : android.view.View.GONE);
    if (!preview) {
      rv.setRemoteAdapter(R.id.list, new Intent(c, WidgetService.class));
      rv.setEmptyView(R.id.list, R.id.list_loading);
      rv.setPendingIntentTemplate(R.id.list, Tracker.listTapTemplate(c));
    }

    return rv;
  }
}
