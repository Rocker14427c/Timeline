package com.timeline24.tracker.core;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;

import java.util.TimeZone;

/**
 * Problem 9: DST days are 23h/25h in wall-clock terms; day boundaries re-anchor on real
 * boundaries, mid-day timezone changes keep the day's progress, and budgets follow the
 * local day length.
 */
public final class DstTest {

  static final TimeZone NEW_YORK = TimeZone.getTimeZone("America/New_York");
  static final TimeZone LONDON = TimeZone.getTimeZone("Europe/London");
  static final TimeZone TOKYO = TimeZone.getTimeZone("Asia/Tokyo");
  static final long MIN = 60_000L;
  static final long HOUR = 3_600_000L;

  static int checks = 0;
  static int fails = 0;

  static void check(boolean ok, String msg) {
    checks++;
    if (!ok) { fails++; System.out.println("FAIL: " + msg); }
  }

  static void eq(Object got, Object want, String msg) {
    checks++;
    boolean same = want == null ? got == null : want.equals(got);
    if (!same) {
      fails++;
      System.out.println("FAIL: " + msg + " — expected " + want + ", got " + got);
    }
  }

  /** Local wall time (yyyy-MM-dd HH:mm) in a zone to epoch ms. */
  static long at(TimeZone tz, String local) throws Exception {
    java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm");
    format.setTimeZone(tz);
    return format.parse(local).getTime();
  }

  static void nyDayLengths() throws Exception {
    // Spring forward 2026-03-08: 23-hour local day.
    long dayStart = at(NEW_YORK, "2026-03-08 00:00");
    long next = RoutineEngine.nextDayStart(dayStart + HOUR, NEW_YORK, 0);
    eq(next, at(NEW_YORK, "2026-03-09 00:00"), "NY spring-forward next midnight");
    eq(RoutineEngine.dayLengthMs(dayStart, NEW_YORK, 0), 23 * HOUR,
        "NY spring-forward day is 23h");
    // Fall back 2026-11-01: 25-hour local day.
    dayStart = at(NEW_YORK, "2026-11-01 00:00");
    next = RoutineEngine.nextDayStart(dayStart + HOUR, NEW_YORK, 0);
    eq(next, at(NEW_YORK, "2026-11-02 00:00"), "NY fall-back next midnight");
    eq(RoutineEngine.dayLengthMs(dayStart, NEW_YORK, 0), 25 * HOUR,
        "NY fall-back day is 25h");
    // Ordinary days are 24h.
    eq(RoutineEngine.dayLengthMs(at(NEW_YORK, "2026-06-15 00:00"), NEW_YORK, 0), 24 * HOUR,
        "ordinary NY day is 24h");
  }

  static void londonDayLengths() throws Exception {
    long dayStart = at(LONDON, "2026-03-29 00:00");
    eq(RoutineEngine.dayLengthMs(dayStart, LONDON, 0), 23 * HOUR, "London spring day is 23h");
    eq(RoutineEngine.nextDayStart(dayStart + HOUR, LONDON, 0),
        at(LONDON, "2026-03-30 00:00"), "London spring next midnight");
    dayStart = at(LONDON, "2026-10-25 00:00");
    eq(RoutineEngine.dayLengthMs(dayStart, LONDON, 0), 25 * HOUR, "London autumn day is 25h");
    eq(RoutineEngine.nextDayStart(dayStart + HOUR, LONDON, 0),
        at(LONDON, "2026-10-26 00:00"), "London autumn next midnight");
  }

  static void budgetsFollowDayLength() throws Exception {
    // Default schedule: 22h of bounded tasks; Other absorbs the day length difference.
    long springStart = at(NEW_YORK, "2026-03-08 00:00");
    Data spring = RoutineEngine.freshData(springStart, NEW_YORK);
    spring.state.dayStart = springStart;
    spring.state.nextMidnight = RoutineEngine.nextDayStart(springStart, NEW_YORK, 0);
    eq(RoutineEngine.budgetMs(spring, "other"), 1 * HOUR, "23h day: Other budget shrinks to 1h");
    long fallStart = at(NEW_YORK, "2026-11-01 00:00");
    Data fall = RoutineEngine.freshData(fallStart, NEW_YORK);
    fall.state.dayStart = fallStart;
    fall.state.nextMidnight = RoutineEngine.nextDayStart(fallStart, NEW_YORK, 0);
    eq(RoutineEngine.budgetMs(fall, "other"), 3 * HOUR, "25h day: Other budget grows to 3h");
    // Bounded task budgets are unaffected by day length.
    eq(RoutineEngine.budgetMs(spring, "study"), 15 * HOUR, "task budgets stay fixed");
  }

  static void settleAcrossDstMidnight() throws Exception {
    long dayStart = at(NEW_YORK, "2026-03-07 00:00");
    Data d = RoutineEngine.freshData(dayStart, NEW_YORK);
    d.state.dayStart = dayStart;
    d.state.nextMidnight = at(NEW_YORK, "2026-03-08 00:00");
    d.state.lastSettleWall = dayStart;
    d.settings.dayMode = RoutineEngine.MODE_FLEXIBLE_LOG;
    RoutineEngine.select(d, "study", dayStart + 22 * HOUR, 1000L, NEW_YORK);
    // Settle 2h later — through 2026-03-08 00:00 (a normal midnight) and well past the
    // 2am spring-forward, i.e. across the short day.
    long later = at(NEW_YORK, "2026-03-08 02:30");
    RoutineEngine.settle(d, later, 1000L + (later - (dayStart + 22 * HOUR)), false, NEW_YORK);
    eq(d.state.dayStart, at(NEW_YORK, "2026-03-08 00:00"), "day opened at real midnight");
    eq(d.state.nextMidnight, at(NEW_YORK, "2026-03-09 00:00"), "next boundary is the 23h-day end");
    check(RoutineEngine.segmentsConsistent(d), "chain consistent across the DST night");
    // Yesterday's row was finalized.
    boolean yesterday = false;
    for (RoutineEngine.DailyRecord row : d.history)
      if (row.dayStart == dayStart && row.finalized) yesterday = true;
    check(yesterday, "pre-DST day finalized exactly once");
  }

  static void midDayTimezoneChangeKeepsDay() throws Exception {
    long dayStart = at(NEW_YORK, "2026-06-15 00:00");
    Data d = RoutineEngine.freshData(dayStart, NEW_YORK);
    d.state.dayStart = dayStart;
    d.state.nextMidnight = at(NEW_YORK, "2026-06-16 00:00");
    d.state.lastSettleWall = dayStart;
    RoutineEngine.select(d, "study", dayStart + 2 * HOUR, 5000L, NEW_YORK);
    long later = dayStart + 5 * HOUR;
    RoutineEngine.settle(d, later, 5000L + 3 * HOUR, false, NEW_YORK);
    long studyBefore = d.state.consumed("study");

    // Mid-day jump to Tokyo: the day keeps its progress and live task.
    RoutineEngine.onTimezoneChanged(d, later, 5000L + 3 * HOUR, TOKYO);
    eq(d.state.phase, Phase.TRACKING, "timezone change keeps tracking");
    eq(d.state.activeId, "study", "timezone change keeps the live task");
    eq(d.state.consumed("study"), studyBefore, "timezone change keeps recorded progress");
    eq(d.state.dayStart, RoutineEngine.startOfCurrentDay(later, TOKYO, 0),
        "day anchor follows the new zone");
    eq(d.state.nextMidnight, RoutineEngine.nextDayStart(later, TOKYO, 0),
        "boundary follows the new zone");
    check(RoutineEngine.segmentsConsistent(d),
        "segment chain stays consistent across the zone change");
    int todayRows = 0;
    for (RoutineEngine.DailyRecord row : d.history)
      if (row.dayStart == d.state.dayStart) todayRows++;
    eq(todayRows, 1, "exactly one history row follows the re-anchored day");
  }

  public static void main(String[] args) throws Exception {
    nyDayLengths();
    londonDayLengths();
    budgetsFollowDayLength();
    settleAcrossDstMidnight();
    midDayTimezoneChangeKeepsDay();
    System.out.println("Dst: " + checks + " checks, " + fails + " failures");
    if (fails > 0) System.exit(1);
    System.out.println("DST TESTS PASSED");
  }
}
