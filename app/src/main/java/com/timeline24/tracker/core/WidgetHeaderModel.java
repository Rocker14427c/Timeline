package com.timeline24.tracker.core;

/**
 * Pure, JVM-testable model of the widget header and banner for the four phases.
 * {@code com.timeline24.tracker.WidgetRenderer} binds the returned values to RemoteViews.
 */
public final class WidgetHeaderModel {

  public enum BannerKind { NONE, STARTS_AT, USER_LEFT }

  /** Everything the widget header shows for one moment in time. */
  public static final class Header {
    /** Dot/icon colour index (task icon index, or -1 for the neutral dot). */
    public final int iconIndex;
    /** Status line text (task name + bullet while tracking). */
    public final String status;
    /** Status line colour (0xAARRGGBB). */
    public final int statusColor;
    /** Whether the live countdown Chronometer is shown. */
    public final boolean showCountdown;
    /** Chronometer base (elapsedRealtime ms) for the countdown, or 0 when unused. */
    public final long countdownBaseElapsed;
    /** Chronometer format string ("%s left" while tracking). */
    public final String countdownFormat;
    /** Countdown line colour. */
    public final int countdownColor;

    public Header(int iconIndex, String status, int statusColor, boolean showCountdown,
        long countdownBaseElapsed, String countdownFormat, int countdownColor) {
      this.iconIndex = iconIndex; this.status = status; this.statusColor = statusColor;
      this.showCountdown = showCountdown; this.countdownBaseElapsed = countdownBaseElapsed;
      this.countdownFormat = countdownFormat; this.countdownColor = countdownColor;
    }
  }

  /** Everything the widget banner shows (below the header). */
  public static final class Banner {
    public final BannerKind kind;
    public final String left;
    public final int leftColor;
    public final String right;
    public final int rightColor;
    /** Chronometer base for the right-hand countdown (STARTS_AT only), else 0. */
    public final long rightBaseElapsed;
    public final String rightFormat;

    public Banner(BannerKind kind, String left, int leftColor, String right, int rightColor,
        long rightBaseElapsed, String rightFormat) {
      this.kind = kind; this.left = left; this.leftColor = leftColor; this.right = right;
      this.rightColor = rightColor; this.rightBaseElapsed = rightBaseElapsed;
      this.rightFormat = rightFormat;
    }
  }

  // Palette mirrored from the widget resources (kept here so the model is testable).
  public static final int COLOR_AMBER = 0xFFF5B942;
  public static final int COLOR_CORAL = 0xFFF06470;
  public static final int COLOR_EMERALD = 0xFF36B779;
  public static final int COLOR_LAVENDER = 0xFFA78BFA;
  public static final int COLOR_SLATE = 0xFF94A3B8;
  public static final int[] TASK_COLORS = {
      COLOR_AMBER, COLOR_CORAL, COLOR_EMERALD, COLOR_LAVENDER, COLOR_SLATE
  };
  public static final int TEXT_PRIMARY = 0xFFF1F5F9;
  public static final int TEXT_SECONDARY = 0xFF94A3B8;

  private WidgetHeaderModel() {}

  /**
   * Header state. While TRACKING the header must show the active task name and the live
   * countdown (regression test: WidgetHeaderModelTest.trackingHeaderShowsTaskAndCountdown —
   * the fix for the v1.3 bug where the trailing phase if/else chain overwrote the tracking
   * text with "User Left" and hid the countdown).
   */
  public static Header header(RoutineEngine.Data data, long now, long elapsedNow) {
    if (data == null || data.state == null) {
      return new Header(-1, "", TEXT_SECONDARY, false, 0L, "", TEXT_SECONDARY);
    }
    RoutineEngine.State state = data.state;
    RoutineEngine.Task active = data.schedule.find(state.activeId);
    boolean tracking = state.phase == RoutineEngine.Phase.TRACKING && active != null;
    if (tracking) {
      int icon = Math.max(0, Math.min(4, active.icon));
      long remaining = RoutineEngine.liveRemainingMs(data, now);
      return new Header(icon, active.name + " •", TASK_COLORS[icon], true,
          elapsedNow + Math.max(0L, remaining), "%s left", TEXT_SECONDARY);
    }
    switch (state.phase) {
      case WAITING:
        return new Header(-1, "Waiting", TEXT_SECONDARY, false, 0L, "", TEXT_SECONDARY);
      case COMPLETED:
        return new Header(-1, "Day complete ✓", TEXT_SECONDARY, false, 0L, "", TEXT_SECONDARY);
      case USER_LEFT:
      default:
        // The default branch keeps the model total: an unknown phase must not pretend
        // to track. (This was the v1.3 fall-through that clobbered TRACKING.)
        return new Header(-1, "User Left", COLOR_CORAL, false, 0L, "", TEXT_SECONDARY);
    }
  }

  public static Banner banner(RoutineEngine.Data data, long now, long elapsedNow) {
    if (data == null || data.state == null) return new Banner(BannerKind.NONE, "", 0, "", 0, 0L, "");
    RoutineEngine.State state = data.state;
    if (state.phase == RoutineEngine.Phase.WAITING) {
      long delay = Math.max(0L, state.nextMidnight - now);
      return new Banner(BannerKind.STARTS_AT, "Starts at " + startsAtLabel(data), TEXT_PRIMARY,
          "", TEXT_SECONDARY, elapsedNow + delay, "Starts in %s");
    }
    if (state.phase == RoutineEngine.Phase.USER_LEFT) {
      return new Banner(BannerKind.USER_LEFT, "User Left", COLOR_CORAL,
          "Resets at " + startsAtLabel(data), TEXT_SECONDARY, 0L, "");
    }
    return new Banner(BannerKind.NONE, "", 0, "", 0, 0L, "");
  }

  /** Human label of the configured day start ("00:00" by default). */
  public static String startsAtLabel(RoutineEngine.Data data) {
    int minutes = data == null || data.settings == null ? 0 : data.settings.dayStartMinutes;
    minutes = Math.max(0, Math.min(1439, minutes));
    return String.format(java.util.Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
  }
}
