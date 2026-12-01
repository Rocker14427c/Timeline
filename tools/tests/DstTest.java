import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;

import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;

/**
 * DST regression tests: local wall-clock day boundaries across 23h/25h days in
 * America/New_York and Europe/London, and settlement purely by elapsed milliseconds.
 */
public final class DstTest {
  static int assertions;
  static final long HOUR = 3_600_000L;
  /** NY spring forward 2026-03-08; fall back 2026-11-01. London: 2026-03-29 / 2026-10-25. */
  static final TimeZone NY = TimeZone.getTimeZone("America/New_York");
  static final TimeZone LONDON = TimeZone.getTimeZone("Europe/London");

  public static void main(String[] args) throws Exception {
    springForwardDayIs23Hours(NY, "2026-03-08 00:00", "2026-03-09 00:00");
    fallBackDayIs25Hours(NY, "2026-11-01 00:00", "2026-11-02 00:00");
    springForwardDayIs23Hours(LONDON, "2026-03-29 00:00", "2026-03-30 00:00");
    fallBackDayIs25Hours(LONDON, "2026-10-25 00:00", "2026-10-26 00:00");
    elapsedSettlementAcrossSpringForward(NY);
    elapsedSettlementAcrossFallBack(NY);
    midnightRolloverAcrossSpringForward(NY);
    configuredDayStartAcrossDst(NY);

    System.out.println("Dst: " + assertions + " assertions passed");
  }

  static void springForwardDayIs23Hours(TimeZone tz, String from, String to) throws Exception {
    long start = timeIn(tz, from);
    long next = RoutineEngine.nextBoundary(start, tz, 0);
    eq(next, timeIn(tz, to), tz.getID() + " spring-forward boundary is the next local day");
    eq(next - start, 23 * HOUR, tz.getID() + " spring-forward day is 23 hours");
  }

  static void fallBackDayIs25Hours(TimeZone tz, String from, String to) throws Exception {
    long start = timeIn(tz, from);
    long next = RoutineEngine.nextBoundary(start, tz, 0);
    eq(next, timeIn(tz, to), tz.getID() + " fall-back boundary is the next local day");
    eq(next - start, 25 * HOUR, tz.getID() + " fall-back day is 25 hours");
  }

  static void elapsedSettlementAcrossSpringForward(TimeZone tz) throws Exception {
    long start = timeIn(tz, "2026-03-08 00:00");
    Data d = RoutineEngine.freshData(start, tz);
    long wall430 = timeIn(tz, "2026-03-08 04:30"); // wall shows 4.5h; 3.5h real (02:00-02:59 missing)
    RoutineEngine.settle(d, wall430, wall430, false, tz);
    eq(d.state.consumed("sleep"), 12600000L, "spring-forward settlement is by elapsed ms, not wall clock");
    eq(d.state.activeId, "sleep", "no spurious transition across the missing hour");
  }

  static void elapsedSettlementAcrossFallBack(TimeZone tz) throws Exception {
    long start = timeIn(tz, "2026-11-01 00:00");
    Data d = RoutineEngine.freshData(start, tz);
    long wall430 = timeIn(tz, "2026-11-01 04:30"); // wall shows 4.5h; 5.5h real (01:00-01:59 twice)
    RoutineEngine.settle(d, wall430, wall430, false, tz);
    eq(d.state.consumed("sleep"), 19800000L, "fall-back settlement is by elapsed ms, not wall clock");
  }

  static void midnightRolloverAcrossSpringForward(TimeZone tz) throws Exception {
    long start = timeIn(tz, "2026-03-08 00:00");
    Data d = RoutineEngine.freshData(start, tz);
    long nextMidnight = RoutineEngine.nextBoundary(start, tz, 0);
    RoutineEngine.settle(d, nextMidnight, nextMidnight, false, tz);
    eq(d.state.phase, Phase.TRACKING, "day rolled forward across the DST boundary");
    eq(d.state.dayStart, nextMidnight, "new day opens at the local boundary");
    eq(d.state.consumed("sleep"), 0L, "new day budget starts fresh");
  }

  static void configuredDayStartAcrossDst(TimeZone tz) throws Exception {
    long dayStart = timeIn(tz, "2026-03-08 05:00");
    Data configured = new Data();
    configured.settings.dayStartMinutes = 300; // 05:00 local
    RoutineEngine.freshInstall(configured, dayStart, tz);
    eq(configured.state.dayStart, dayStart, "05:00 start opens exactly at 05:00");
    eq(configured.state.phase, Phase.TRACKING, "configured-day install tracks immediately");
    // The 23-hour cycle containing the transition starts March 7 05:00 EST and ends
    // March 8 05:00 EDT; a boundary after the switch is an ordinary 24h cycle.
    long cycleStart = timeIn(tz, "2026-03-07 05:00");
    long next = RoutineEngine.nextBoundary(cycleStart, tz, 300);
    eq(next, timeIn(tz, "2026-03-08 05:00"), "configured boundary honours the spring transition");
    eq(next - cycleStart, 23 * HOUR, "configured day stays 23 hours across spring forward");
  }

  static long timeIn(TimeZone tz, String value) throws Exception {
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
    format.setTimeZone(tz);
    return format.parse(value).getTime();
  }

  static void eq(Object got, Object want, String msg) {
    assertions++;
    if (!want.equals(got)) throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  static void eq(long got, long want, String msg) {
    assertions++;
    if (got != want) throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  static void check(boolean got, String msg) { assertions++; if (!got) throw new AssertionError(msg); }
}
