package com.timeline24.tracker.core;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.State;
import com.timeline24.tracker.core.RoutineEngine.Task;

/**
 * Regression tests for the widget header/banner model.
 *
 * The first test reproduces the v1.3 widget bug (problem 1): while TRACKING the header
 * must show the active task and the live countdown, not "User Left" with the countdown
 * hidden. It is written against the extracted model so it fails before the fix and
 * passes after.
 */
public final class WidgetHeaderModelTest {

  static int checks = 0;
  static int fails = 0;

  static void check(boolean ok, String msg) {
    checks++;
    if (!ok) { fails++; System.out.println("FAIL: " + msg); }
  }

  static void eq(Object got, Object want, String msg) {
    checks++;
    if (!want.equals(got)) { fails++; System.out.println("FAIL: " + msg + " — expected " + want + ", got " + got); }
  }

  static Data trackingData(long now, long remainingMs) {
    Data d = RoutineEngine.freshData(now, java.util.TimeZone.getTimeZone("UTC"));
    // freshData may start tracking immediately; force a known tracking state.
    State s = d.state;
    s.phase = Phase.TRACKING;
    s.dayStart = now - 60_000L;
    s.nextMidnight = now + 23L * 3_600_000L;
    s.lastSettleWall = now;
    Task active = d.schedule.tasks.get(1); // Study
    s.activeId = active.id;
    long planned = active.durationMinutes * RoutineEngine.MINUTE_MS;
    s.setConsumed(active.id, planned - remainingMs);
    return d;
  }

  /** Regression for problem 1: TRACKING must show the active task and the countdown. */
  static void trackingHeaderShowsTaskAndCountdown() {
    long now = 1_700_000_000_000L;
    long elapsed = 5_000_000L;
    Data d = trackingData(now, 90L * RoutineEngine.MINUTE_MS);
    WidgetHeaderModel.Header h = WidgetHeaderModel.header(d, now, elapsed);
    eq(h.status, "Study •", "TRACKING header status shows the active task name");
    check(h.showCountdown, "TRACKING header shows the countdown");
    eq(h.countdownBaseElapsed, elapsed + 90L * RoutineEngine.MINUTE_MS,
        "TRACKING countdown base = now + remaining");
    eq(h.countdownFormat, "%s left", "TRACKING countdown format");
    eq(h.statusColor, WidgetHeaderModel.COLOR_CORAL, "TRACKING status takes the task colour");
    check(h.iconIndex == 1, "TRACKING dot uses the active task icon");
  }

  static void waitingHeaderHidesCountdown() {
    long now = 1_700_000_000_000L;
    Data d = RoutineEngine.freshData(now, java.util.TimeZone.getTimeZone("UTC"));
    d.state.phase = Phase.WAITING;
    d.state.nextMidnight = now + 10L * 3_600_000L;
    WidgetHeaderModel.Header h = WidgetHeaderModel.header(d, now, 123L);
    eq(h.status, "Waiting", "WAITING status text");
    check(!h.showCountdown, "WAITING hides the countdown");
  }

  static void completedHeader() {
    long now = 1_700_000_000_000L;
    Data d = RoutineEngine.freshData(now, java.util.TimeZone.getTimeZone("UTC"));
    d.state.phase = Phase.COMPLETED;
    WidgetHeaderModel.Header h = WidgetHeaderModel.header(d, now, 1L);
    eq(h.status, "Day complete ✓", "COMPLETED status text");
    check(!h.showCountdown, "COMPLETED hides the countdown");
  }

  static void userLeftHeader() {
    long now = 1_700_000_000_000L;
    Data d = RoutineEngine.freshData(now, java.util.TimeZone.getTimeZone("UTC"));
    d.state.phase = Phase.USER_LEFT;
    WidgetHeaderModel.Header h = WidgetHeaderModel.header(d, now, 1L);
    eq(h.status, "User Left", "USER_LEFT status text");
    check(!h.showCountdown, "USER_LEFT hides the countdown");
    eq(h.statusColor, WidgetHeaderModel.COLOR_CORAL, "USER_LEFT status is coral");
  }

  static void banners() {
    long now = 1_700_000_000_000L;
    long elapsed = 9_000L;
    Data d = RoutineEngine.freshData(now, java.util.TimeZone.getTimeZone("UTC"));
    d.state.phase = Phase.WAITING;
    d.state.nextMidnight = now + 3_600_000L;
    WidgetHeaderModel.Banner b = WidgetHeaderModel.banner(d, now, elapsed);
    eq(b.kind, WidgetHeaderModel.BannerKind.STARTS_AT, "WAITING shows the starts-at banner");
    eq(b.rightBaseElapsed, elapsed + 3_600_000L, "starts-at banner countdown base");
    eq(b.rightFormat, "Starts in %s", "starts-at banner format");

    d.state.phase = Phase.USER_LEFT;
    b = WidgetHeaderModel.banner(d, now, elapsed);
    eq(b.kind, WidgetHeaderModel.BannerKind.USER_LEFT, "USER_LEFT shows the red banner");

    d.state.phase = Phase.TRACKING;
    b = WidgetHeaderModel.banner(d, now, elapsed);
    eq(b.kind, WidgetHeaderModel.BannerKind.NONE, "TRACKING hides the banner");
  }

  static void dayStartLabel() {
    long now = 1_700_000_000_000L;
    Data d = RoutineEngine.freshData(now, java.util.TimeZone.getTimeZone("UTC"));
    eq(WidgetHeaderModel.startsAtLabel(d), "00:00", "default day start label");
    d.settings.dayStartMinutes = 22 * 60 + 30;
    eq(WidgetHeaderModel.startsAtLabel(d), "22:30", "custom day start label");
  }

  public static void main(String[] args) {
    trackingHeaderShowsTaskAndCountdown();
    waitingHeaderHidesCountdown();
    completedHeader();
    userLeftHeader();
    banners();
    dayStartLabel();
    System.out.println("WidgetHeaderModel: " + checks + " checks, " + fails + " failures");
    if (fails > 0) System.exit(1);
    System.out.println("WIDGET HEADER MODEL TESTS PASSED");
  }
}
