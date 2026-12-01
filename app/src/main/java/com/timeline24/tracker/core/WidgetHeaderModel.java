package com.timeline24.tracker.core;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Settings;
import com.timeline24.tracker.core.RoutineEngine.Task;

/**
 * Android-free presentation model for the widget header and banner.
 *
 * <p>WidgetRenderer used to compute the header inline and had a bug: a TRACKING day always
 * fell into the trailing else branch, so the header lied ("User Left") and the countdown
 * Chronometer was permanently hidden. This model makes the decision table exhaustive and
 * unit-testable on the JVM; the renderer only maps enum decisions onto RemoteViews calls.
 */
public final class WidgetHeaderModel {

  public enum Mode {
    /** A task is accumulating time; the countdown shows time to the next transition. */
    TRACKING,
    /** Pre-first-day state from legacy v1.2 payloads (new installs track immediately). */
    WAITING,
    /** Budgets exhausted while unfinished; the day is closed until the next boundary. */
    USER_LEFT,
    /** Every task finished its target; the day is done. */
    COMPLETED
  }

  public enum Tone { TASK, CORAL, SECONDARY, PRIMARY }

  public enum BannerMode {
    HIDDEN,
    /** Neutral banner with a countdown to the next day boundary. */
    WAITING_COUNTDOWN,
    /** Red banner explaining the User Left state. */
    USER_LEFT
  }

  /** Header dot: a task icon index (0-4) for TRACKING, or -1 for the grey dot. */
  public final int dotIcon;
  public final Mode mode;
  public final String statusText;
  public final Tone statusTone;
  public final boolean countdownVisible;
  /** Base for the launcher Chronometer (elapsedRealtime-based), only when countdownVisible. */
  public final long countdownBaseMs;
  public final boolean countdownDown;
  public final String countdownFormat;
  public final Tone countdownTone;

  public final BannerMode bannerMode;
  public final String bannerLeft;
  public final Tone bannerLeftTone;
  public final String bannerRight;
  public final Tone bannerRightTone;
  /** When true, bannerRight is a countdown Chronometer with the given base, not static text. */
  public final boolean bannerRightCountdown;
  public final long bannerRightBaseMs;
  public final String bannerRightFormat;
  /** Neutral or red background resource selector for the launcher side. */
  public final boolean bannerRed;

  private WidgetHeaderModel(int dotIcon, Mode mode, String statusText, Tone statusTone,
      boolean countdownVisible, long countdownBaseMs, boolean countdownDown,
      String countdownFormat, Tone countdownTone,
      BannerMode bannerMode, String bannerLeft, Tone bannerLeftTone,
      String bannerRight, Tone bannerRightTone,
      boolean bannerRightCountdown, long bannerRightBaseMs, String bannerRightFormat,
      boolean bannerRed) {
    this.dotIcon = dotIcon; this.mode = mode; this.statusText = statusText;
    this.statusTone = statusTone;
    this.countdownVisible = countdownVisible; this.countdownBaseMs = countdownBaseMs;
    this.countdownDown = countdownDown; this.countdownFormat = countdownFormat;
    this.countdownTone = countdownTone;
    this.bannerMode = bannerMode; this.bannerLeft = bannerLeft; this.bannerLeftTone = bannerLeftTone;
    this.bannerRight = bannerRight; this.bannerRightTone = bannerRightTone;
    this.bannerRightCountdown = bannerRightCountdown; this.bannerRightBaseMs = bannerRightBaseMs;
    this.bannerRightFormat = bannerRightFormat; this.bannerRed = bannerRed;
  }

  /**
   * Computes the header for {@code data} at wall-clock {@code now}. {@code elapsedNow} is
   * SystemClock.elapsedRealtime() at the call site (injected for JVM tests).
   */
  public static WidgetHeaderModel from(Data data, long now, long elapsedNow) {
    Phase phase = data.state == null ? Phase.WAITING : data.state.phase;
    Task active = data.schedule == null ? null : data.schedule.find(data.state.activeId);
    int dayStartMinutes = data.settings == null ? 0 : data.settings.dayStartMinutes;
    String boundaryClock = boundaryClock(dayStartMinutes);

    if (phase == Phase.TRACKING && active != null) {
      long remaining = Math.max(0L, RoutineEngine.liveRemainingMs(data, now));
      int icon = Math.max(0, Math.min(4, active.icon));
      return new WidgetHeaderModel(icon, Mode.TRACKING, active.name + " •", Tone.TASK,
          true, elapsedNow + remaining, true, "%s left", Tone.SECONDARY,
          BannerMode.HIDDEN, null, Tone.PRIMARY, null, Tone.SECONDARY,
          false, 0L, null, false);
    }
    if (phase == Phase.WAITING) {
      long delayMs = Math.max(0L, (data.state == null ? 0L : data.state.nextMidnight) - now);
      return new WidgetHeaderModel(-1, Mode.WAITING, "Waiting", Tone.SECONDARY,
          false, 0L, false, "", Tone.SECONDARY,
          BannerMode.WAITING_COUNTDOWN, "Starts at " + boundaryClock, Tone.PRIMARY,
          null, Tone.SECONDARY,
          true, elapsedNow + delayMs, "Starts in %s", false);
      // bannerRight static text is unused in countdown mode; format drives the Chronometer.
    }
    if (phase == Phase.COMPLETED) {
      return new WidgetHeaderModel(-1, Mode.COMPLETED, "Day complete ✓", Tone.SECONDARY,
          false, 0L, false, "", Tone.SECONDARY,
          BannerMode.HIDDEN, null, Tone.PRIMARY, null, Tone.SECONDARY,
          false, 0L, null, false);
    }
    // USER_LEFT or any inconsistent payload: never claim to be tracking.
    return new WidgetHeaderModel(-1, Mode.USER_LEFT, "User Left", Tone.CORAL,
        false, 0L, false, "", Tone.SECONDARY,
        BannerMode.USER_LEFT, "User Left", Tone.CORAL,
        "Resets at " + boundaryClock, Tone.SECONDARY,
        false, 0L, null, true);
  }

  /** "00:00", "05:30" — the wall-clock boundary the day resets at. */
  public static String boundaryClock(int dayStartMinutes) {
    int minutes = Math.max(0, Math.min(1439, dayStartMinutes));
    int hour = minutes / 60;
    int minute = minutes % 60;
    char tens = (char) ('0' + hour / 10);
    char ones = (char) ('0' + hour % 10);
    char mt = (char) ('0' + minute / 10);
    char mo = (char) ('0' + minute % 10);
    return new String(new char[] { tens, ones, ':', mt, mo });
  }

  /** Test helper: the wall-clock boundary for a Settings instance. */
  public static String boundaryClock(Settings settings) {
    return boundaryClock(settings == null ? 0 : settings.dayStartMinutes);
  }
}
