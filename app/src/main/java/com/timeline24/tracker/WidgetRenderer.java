package com.timeline24.tracker;

import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * Builds the widget's RemoteViews. Every render writes ALL dynamic fields so no stale
 * attribute can survive from a previous update.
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
  private static final int TEXT_MUTED = 0xFF5A6478;
  private static final int TEXT_USED = 0xFFE6EBF4;
  private static final int CORAL = 0xFFF06470;

  private static final int[] ROW = {
      R.id.row_walk, R.id.row_study, R.id.row_eat, R.id.row_sleep, R.id.row_other};
  private static final int[] ICON_BTN = {
      R.id.iconbtn_walk, R.id.iconbtn_study, R.id.iconbtn_eat, R.id.iconbtn_sleep, R.id.iconbtn_other};
  private static final int[] GLOW = {
      R.id.glow_walk, R.id.glow_study, R.id.glow_eat, R.id.glow_sleep, R.id.glow_other};
  private static final int[] ICON_BG = {
      R.id.icbg_walk, R.id.icbg_study, R.id.icbg_eat, R.id.icbg_sleep, R.id.icbg_other};
  private static final int[] ICON = {
      R.id.ico_walk, R.id.ico_study, R.id.ico_eat, R.id.ico_sleep, R.id.ico_other};
  private static final int[] BADGE = {
      R.id.badge_walk, R.id.badge_study, R.id.badge_eat, R.id.badge_sleep, R.id.badge_other};
  private static final int[] NAME = {
      R.id.name_walk, R.id.name_study, R.id.name_eat, R.id.name_sleep, R.id.name_other};
  private static final int[] PILL = {
      R.id.pill_walk, R.id.pill_study, R.id.pill_eat, R.id.pill_sleep, R.id.pill_other};
  private static final int[] BAR = {
      R.id.bar_walk, R.id.bar_study, R.id.bar_eat, R.id.bar_sleep, R.id.bar_other};
  private static final int[] USED = {
      R.id.used_walk, R.id.used_study, R.id.used_eat, R.id.used_sleep, R.id.used_other};
  private static final int[] REM = {
      R.id.rem_walk, R.id.rem_study, R.id.rem_eat, R.id.rem_sleep, R.id.rem_other};

  private static final int[] ICON_RES = {
      R.drawable.ic_walk, R.drawable.ic_study, R.drawable.ic_eat,
      R.drawable.ic_sleep, R.drawable.ic_other};
  private static final int[] BG_NORMAL = {
      R.drawable.icbg_walk, R.drawable.icbg_study, R.drawable.icbg_eat,
      R.drawable.icbg_sleep, R.drawable.icbg_other};
  private static final int[] BG_DONE = {
      R.drawable.icbg_walk_done, R.drawable.icbg_study_done, R.drawable.icbg_eat_done,
      R.drawable.icbg_sleep_done, R.drawable.icbg_other_done};
  private static final int[] DOT_RES = {
      R.drawable.dot_walk, R.drawable.dot_study, R.drawable.dot_eat,
      R.drawable.dot_sleep, R.drawable.dot_other};

  private WidgetRenderer() {}

  public static RemoteViews build(Context c, State s) {
    RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_root);
    long now = System.currentTimeMillis();
    boolean locked = s.phase != Phase.TRACKING;

    for (int i = 0; i < TrackerEngine.COUNT; i++) {
      boolean active = TrackerEngine.isActive(s, i);
      boolean complete = TrackerEngine.isComplete(s, i);

      // Row container
      rv.setInt(ROW[i], "setBackgroundResource",
          active ? R.drawable.bg_row_active
              : (complete || locked) ? R.drawable.bg_row_dim
              : R.drawable.bg_row);

      // Icon button: glow ring, circle background, glyph, completion badge
      rv.setViewVisibility(GLOW[i], active ? View.VISIBLE : View.GONE);
      rv.setInt(ICON_BG[i], "setBackgroundResource",
          active ? BG_NORMAL[i]
              : locked ? R.drawable.icbg_locked
              : complete ? BG_DONE[i]
              : BG_NORMAL[i]);
      rv.setImageViewResource(ICON[i], ICON_RES[i]);
      rv.setInt(ICON[i], "setImageAlpha", locked ? 110 : complete ? 150 : 255);
      rv.setViewVisibility(BADGE[i], complete ? View.VISIBLE : View.GONE);

      // Name + ACTIVE pill
      rv.setTextViewText(NAME[i], TrackerEngine.NAMES[i]);
      rv.setTextColor(NAME[i], (complete && !active) ? TEXT_TERTIARY : TEXT_PRIMARY);
      rv.setViewVisibility(PILL[i], active ? View.VISIBLE : View.GONE);

      // Progress bar: filled portion always uses the activity's own colour (from XML drawable)
      rv.setInt(BAR[i], "setMax", 1000);
      rv.setInt(BAR[i], "setProgress", TrackerEngine.progressOf(s, i));

      // Times
      rv.setTextViewText(USED[i], Fmt.used(s.consumed[i], TrackerEngine.LIMITS[i]));
      rv.setTextColor(USED[i], locked ? TEXT_MUTED : complete ? TEXT_SECONDARY : TEXT_USED);

      String remText;
      int remColor;
      if (locked && complete) {
        remText = "Completed ✓";
        remColor = COLOR[i];
      } else if (locked) {
        remText = s.phase == Phase.WAITING ? "Locked" : "Locked";
        remColor = TEXT_MUTED;
      } else if (complete) {
        remText = "Completed ✓";
        remColor = COLOR[i];
      } else {
        remText = Fmt.remaining(TrackerEngine.remainingOf(s, i));
        remColor = TEXT_TERTIARY;
      }
      rv.setTextViewText(REM[i], remText);
      rv.setTextColor(REM[i], remColor);

      // Tap target (receiver validates state, so stale taps are always safe)
      rv.setOnClickPendingIntent(ICON_BTN[i], Tracker.tapIntent(c, i));
    }

    // Header dot + status
    boolean hasActive = s.phase == Phase.TRACKING && s.active >= 0;
    rv.setInt(R.id.header_dot, "setBackgroundResource",
        hasActive ? DOT_RES[s.active] : R.drawable.dot_grey);
    String status;
    int statusColor;
    if (s.phase == Phase.WAITING) {
      status = "Waiting";
      statusColor = TEXT_SECONDARY;
    } else if (s.phase == Phase.TRACKING && hasActive) {
      status = TrackerEngine.NAMES[s.active] + " active";
      statusColor = COLOR[s.active];
    } else {
      status = "User Left ❌";
      statusColor = CORAL;
    }
    rv.setTextViewText(R.id.header_status, status);
    rv.setTextColor(R.id.header_status, statusColor);

    // State banner
    if (s.phase == Phase.WAITING) {
      rv.setViewVisibility(R.id.banner, View.VISIBLE);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner);
      rv.setTextViewText(R.id.banner_left, "Starts at 00:00");
      rv.setTextColor(R.id.banner_left, TEXT_PRIMARY);
      rv.setTextViewText(R.id.banner_right, Fmt.countdown(s.nextMidnight - now));
      rv.setTextColor(R.id.banner_right, TEXT_SECONDARY);
    } else if (s.phase == Phase.USER_LEFT) {
      rv.setViewVisibility(R.id.banner, View.VISIBLE);
      rv.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner_red);
      rv.setTextViewText(R.id.banner_left, "User Left ❌");
      rv.setTextColor(R.id.banner_left, CORAL);
      rv.setTextViewText(R.id.banner_right, "Resets at 00:00");
      rv.setTextColor(R.id.banner_right, TEXT_TERTIARY);
    } else {
      rv.setViewVisibility(R.id.banner, View.GONE);
    }

    return rv;
  }
}
