package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.widget.RemoteViews;

import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * Builds the widget's root RemoteViews: header, state banner and the scrollable activity
 * list. The rows themselves are bound by {@link WidgetService}'s factory so the list can
 * scroll and always shows the freshest settled state.
 *
 * <p>The header (and the waiting banner) host a <b>launcher-rendered Chronometer</b>: the
 * countdown ticks second by second on the home screen WITHOUT waking this app, so the
 * display never sits dead between minute refreshes — not even in deep idle. Tapping the
 * header (or its refresh glyph, or the banner) forces a full settle + repaint on demand.
 *
 * Every render writes ALL dynamic fields so no stale attribute can survive an update.
 */
public final class WidgetRenderer {

  // Activity colours (match res/values/colors.xml).
  static final int[] COLOR = {
      0xFFF5B942, // Walk   amber
      0xFFF06470, // Study  coral red
      0xFF36B779, // Eat    emerald
      0xFFA78BFA, // Sleep  lavender
      0xFF94A3B8, // Other  slate grey
  };

  private static final int TEXT_PRIMARY = 0xFFF1F5F9;
  private static final int TEXT_SECONDARY = 0xFF94A3B8;
  private static final int TEXT_TERTIARY = 0xFF8A94AB;
  private static final int CORAL = 0xFFF06470;

  private static final int[] DOT_RES = {
      R.drawable.dot_walk, R.drawable.dot_study, R.drawable.dot_eat,
      R.drawable.dot_sleep, R.drawable.dot_other};

  private WidgetRenderer() {}

  /**
   * @param preview when true the scrollable list is hidden and an inline container is
   *                shown instead, into which MainActivity applies the real row views.
   */
  public static RemoteViews build(Context c, State s, boolean preview) {
    RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_root);
    long now = System.currentTimeMillis();
    long elapsed = SystemClock.elapsedRealtime();

    // Header dot + status
    boolean hasActive = s.phase == Phase.TRACKING && s.active >= 0
        && s.active < TrackerEngine.COUNT;
    rv.setInt(R.id.header_dot, "setBackgroundResource",
        hasActive ? DOT_RES[s.active] : R.drawable.dot_grey);

    int statusColor;
    if (s.phase == Phase.WAITING) {
      statusColor = TEXT_SECONDARY;
    } else if (hasActive) {
      statusColor = COLOR[s.active];
    } else {
      statusColor = CORAL;
    }

    if (hasActive) {
      // Live, second-by-second countdown of the running activity's remaining time.
      // The launcher process renders the ticks itself, so this stays accurate even
      // while the phone is in deep idle and this app cannot run.
      long remaining = TrackerEngine.remainingOf(s, s.active);
      int act = s.active;
      rv.setTextColor(R.id.header_status, statusColor);
      rv.setChronometerCountDown(R.id.header_status, true);
      rv.setChronometer(R.id.header_status, elapsed + remaining,
          TrackerEngine.NAMES[act] + " · %s left", true);
      rv.setChronometerCountDown(R.id.header_status, true); // re-render with the countdown text
    } else {
      rv.setChronometerCountDown(R.id.header_status, false);
      rv.setChronometer(R.id.header_status, elapsed, null, false); // stop the ticker
      rv.setTextColor(R.id.header_status, statusColor);
      rv.setTextViewText(R.id.header_status,
          s.phase == Phase.WAITING ? "Waiting" : "User Left ❌");
    }

    // Tap-to-refresh: the whole header (and the refresh glyph on it) re-settles the
    // engine against the system clock and repaints the widget on demand.
    android.app.PendingIntent refresh = Tracker.refreshPendingIntent(c);
    rv.setOnClickPendingIntent(R.id.header_root, refresh);
    rv.setOnClickPendingIntent(R.id.header_refresh, refresh);

    // State banner
    if (s.phase == Phase.WAITING) {
      rv.setViewVisibility(R.id.banner, android.view.View.VISIBLE);
      rv.setOnClickPendingIntent(R.id.banner, refresh);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner);
      rv.setTextViewText(R.id.banner_left, "Starts at 00:00");
      rv.setTextColor(R.id.banner_left, TEXT_PRIMARY);
      // Live countdown to midnight, ticking every second in the launcher.
      rv.setTextColor(R.id.banner_right, TEXT_SECONDARY);
      rv.setChronometerCountDown(R.id.banner_right, true);
      rv.setChronometer(R.id.banner_right, elapsed + Math.max(0L, s.nextMidnight - now),
          "Starts in %s", true);
      rv.setChronometerCountDown(R.id.banner_right, true);
    } else if (s.phase == Phase.USER_LEFT) {
      rv.setViewVisibility(R.id.banner, android.view.View.VISIBLE);
      rv.setOnClickPendingIntent(R.id.banner, refresh);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner_red);
      rv.setTextViewText(R.id.banner_left, "User Left ❌");
      rv.setTextColor(R.id.banner_left, CORAL);
      rv.setChronometerCountDown(R.id.banner_right, false);
      rv.setChronometer(R.id.banner_right, elapsed, null, false); // stop the ticker
      rv.setTextViewText(R.id.banner_right, "Resets at 00:00");
      rv.setTextColor(R.id.banner_right, TEXT_TERTIARY);
    } else {
      rv.setViewVisibility(R.id.banner, android.view.View.GONE);
      rv.setChronometerCountDown(R.id.banner_right, false);
      rv.setChronometer(R.id.banner_right, elapsed, null, false); // hidden: stop the ticker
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
