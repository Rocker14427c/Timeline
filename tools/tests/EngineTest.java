import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.BudgetEdit;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.Result;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Random;
import java.util.TimeZone;

/**
 * Plain-JVM verification of every behavioural rule in the product spec, now including the
 * full customisation surface (custom task sets, boundary changes, budget moves, deletions).
 * Exits non-zero on any failure; wired into CI.
 */
public class EngineTest {

  static int fails = 0;
  static int checks = 0;
  static final TimeZone UTC = TimeZone.getTimeZone("UTC");
  static final TimeZone IST = TimeZone.getTimeZone("Asia/Kolkata");
  static final long MIN = 60_000L;
  static final long HOUR = 3_600_000L;
  static final Plan SHIPPED = Plan.shipped();

  static void check(boolean ok, String msg) {
    checks++;
    if (!ok) {
      fails++;
      System.out.println("FAIL: " + msg);
    }
  }

  static void eq(Object got, Object want, String msg) {
    checks++;
    if (!want.equals(got)) {
      fails++;
      System.out.println("FAIL: " + msg + " — expected " + want + ", got " + got);
    }
  }

  static long t(String utc) {
    try {
      SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm");
      f.setTimeZone(UTC);
      Date d = f.parse(utc);
      return d.getTime();
    } catch (ParseException e) {
      throw new RuntimeException(e);
    }
  }

  static State fresh(long now) {
    return fresh(now, SHIPPED);
  }

  static State fresh(long now, Plan p) {
    State s = new State();
    TrackerEngine.freshInstall(s, p, now, UTC);
    return s;
  }

  /** A valid state as it looks at the start of a tracking day (midnight, Sleep active, zero). */
  static State atDayStart(long midnight) {
    return atDayStart(midnight, SHIPPED);
  }

  static State atDayStart(long midnight, Plan p) {
    State s = new State();
    s.phase = Phase.TRACKING;
    s.active = p.autoStartIndex();
    s.dayStart = midnight;
    s.lastSettleWall = midnight;
    s.nextMidnight = TrackerEngine.nextBoundary(p, midnight, UTC);
    s.consumed = new long[p.count()];
    return s;
  }

  public static void main(String[] args) {
    planValidation();
    shippedDefaults();
    installAndWaiting();
    midnightStart();
    switching();
    autoFallback();
    userLeft();
    dayRollover();
    rebootSameDay();
    rebootUserLeftDuringDowntime();
    rebootCrossMidnight();
    rebootCrossMidnightLongOff();
    noDoubleCount();
    noBootSignalRecovery();
    timeSetForwardChargesActive();
    clockJumps();
    invariantsRandomSim();
    timezone();
    moveBudgetSuite();
    deleteAddSuite();
    reconcileSuite();
    customBoundarySuite();
    customPlanDaySuite();
    splitCustomSuite();
    repairSuite();
    formatting();

    System.out.println();
    System.out.println("Checks run: " + checks + ", failures: " + fails);
    if (fails > 0) System.exit(1);
    System.out.println("ENGINE TESTS PASSED");
  }

  // -------------------------------------------------- plan / customisation

  static void planValidation() {
    // Constructor invariants.
    boolean threw;
    try {
      new Plan(new String[]{"a", "b"}, new String[]{"A", "B"}, new String[]{"a", "b"},
          new String[]{"other", "other"}, new long[]{HOUR, HOUR}, 0, "a", "a");
      threw = false;
    } catch (IllegalArgumentException e) {
      threw = true;
    }
    check(threw, "plan whose limits do not total 24h is rejected");

    try {
      new Plan(new String[]{"only"}, new String[]{"One"}, new String[]{"star"},
          new String[]{"other"}, new long[]{Plan.DAY_MS}, 0, "only", "only");
      threw = false;
    } catch (IllegalArgumentException e) {
      threw = true;
    }
    check(threw, "single-task plan is rejected (needs a catch-all)");

    try {
      new Plan(new String[]{"a", "a"}, new String[]{"A", "A2"}, new String[]{"a", "a"},
          new String[]{"walk", "walk"}, new long[]{HOUR, Plan.DAY_MS - HOUR}, 0, "a", "a");
      threw = false;
    } catch (IllegalArgumentException e) {
      threw = true;
    }
    check(threw, "duplicate ids are rejected");

    try {
      new Plan(new String[]{"a", "b"}, new String[]{"A", "B"}, new String[]{"a", "b"},
          new String[]{"walk", "walk"}, new long[]{HOUR, Plan.DAY_MS - HOUR}, 0, "nope", "a");
      threw = false;
    } catch (IllegalArgumentException e) {
      threw = true;
    }
    check(threw, "overflow id must reference an existing task");

    try {
      new Plan(new String[]{"a", "b"}, new String[]{"A", "B"}, new String[]{"a", "b"},
          new String[]{"walk", "walk"}, new long[]{HOUR, Plan.DAY_MS - HOUR}, 1440, "a", "a");
      threw = false;
    } catch (IllegalArgumentException e) {
      threw = true;
    }
    check(threw, "boundary minute is clamped to a minute-of-day");

    Plan p = Plan.shipped();
    eq(p.count(), 5, "shipped plan has five tasks");
    eq(p.totalMs(), Plan.DAY_MS, "shipped plan totals exactly 24h");
    eq(p.overflowIndex(), 4, "shipped overflow is Other");
    eq(p.autoStartIndex(), 3, "shipped day starts with Sleep");
  }

  static void shippedDefaults() {
    Plan p = Plan.shipped();
    long total = 0;
    for (long l : p.limit) total += l;
    eq(total, 24 * HOUR, "shipped limits total exactly 24h");
    eq(p.limit[p.indexOf("walk")], 30 * MIN, "shipped Walk is 30m");
    eq(p.limit[p.indexOf("study")], 15 * HOUR, "shipped Study is 15h");
    eq(p.limit[p.indexOf("eat")], 30 * MIN, "shipped Eat is 30m");
    eq(p.limit[p.indexOf("sleep")], 6 * HOUR, "shipped Sleep is 6h");
    eq(p.limit[p.indexOf("other")], 2 * HOUR, "shipped Other is 2h");
    eq(p.boundaryMinute, 0, "shipped boundary is 00:00");
    eq(p.overflowId, "other", "shipped catch-all is Other");
    eq(p.autoStartId, "sleep", "shipped auto-start is Sleep");
    eq(p.name[0], "Walk", "shipped order preserved");
    eq(p.icon[3], "sleep", "shipped icon keys match built-in glyphs");
  }

  static void installAndWaiting() {
    long now = t("2026-01-27 15:00");
    State s = fresh(now);
    eq(s.phase, Phase.WAITING, "fresh install waits");
    eq(s.active, -1, "no active activity while waiting");
    eq(s.nextMidnight, t("2026-01-28 00:00"), "waits until next local midnight");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "all progress zero at install " + i);

    TrackerEngine.settle(s, SHIPPED, now + 83 * MIN, false, UTC);
    eq(s.phase, Phase.WAITING, "still waiting later in the day");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "nothing accrues while waiting " + i);

    // Taps are ignored while waiting.
    TrackerEngine.select(s, SHIPPED, 1, now + 90 * MIN, UTC);
    eq(s.phase, Phase.WAITING, "select ignored while waiting");
    eq(s.active, -1, "select ignored while waiting (active)");

    // Boot while waiting changes nothing until midnight.
    TrackerEngine.settle(s, SHIPPED, now + 95 * MIN, true, UTC);
    eq(s.phase, Phase.WAITING, "boot while waiting keeps waiting");
    eq(s.consumed[4], 0L, "no downtime charged while waiting");
  }

  static void midnightStart() {
    long now = t("2026-01-27 15:00");
    State s = fresh(now);

    // Tick exactly at 00:00: day starts with Sleep from zero.
    TrackerEngine.settle(s, SHIPPED, t("2026-01-28 00:00"), false, UTC);
    eq(s.phase, Phase.TRACKING, "day starts at midnight");
    eq(s.active, (Integer) 3, "new day starts with Sleep");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "bars reset at midnight " + i);
    eq(s.nextMidnight, t("2026-01-29 00:00"), "next midnight advanced");

    // Late detection (e.g. Doze): Sleep still accrues from 00:00, not from discovery time.
    State late = fresh(t("2026-01-27 23:00"));
    TrackerEngine.settle(late, SHIPPED, t("2026-01-28 00:07"), false, UTC);
    eq(late.consumed[3], 7 * MIN, "late midnight detection back-charges Sleep from 00:00");
    eq(late.active, (Integer) 3, "late detection still starts Sleep");
  }

  static void switching() {
    long now = t("2026-01-28 00:00");
    State s = fresh(t("2026-01-27 12:00"));
    TrackerEngine.settle(s, SHIPPED, now, false, UTC); // day starts

    TrackerEngine.settle(s, SHIPPED, now + 35 * MIN, false, UTC);
    eq(s.consumed[3], 35 * MIN, "sleep accrues");
    eq(s.active, (Integer) 3, "sleep active");

    // Switch to Walk: previous progress preserved, new timer starts.
    TrackerEngine.select(s, SHIPPED, 0, now + 40 * MIN, UTC);
    eq(s.active, (Integer) 0, "switch to walk");
    eq(s.consumed[3], 40 * MIN, "sleep keeps everything accrued up to the tap");
    eq(s.consumed[0], 0L, "walk starts at zero");

    TrackerEngine.settle(s, SHIPPED, now + 45 * MIN, false, UTC);
    eq(s.consumed[0], 5 * MIN, "walk accrues after switch");

    // Tapping the active activity must NOT reset it.
    TrackerEngine.select(s, SHIPPED, 0, now + 50 * MIN, UTC);
    TrackerEngine.select(s, SHIPPED, 0, now + 55 * MIN, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 60 * MIN, false, UTC);
    eq(s.consumed[0], 20 * MIN, "re-tapping active never resets");

    // Resume an unfinished activity picks up where it left off.
    TrackerEngine.select(s, SHIPPED, 3, now + 61 * MIN, UTC);
    eq(s.consumed[3], 40 * MIN, "sleep resumes from previous progress");
    TrackerEngine.settle(s, SHIPPED, now + 66 * MIN, false, UTC);
    eq(s.consumed[3], 45 * MIN, "sleep accrues again after resume");
  }

  static void autoFallback() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 0, now, UTC);

    // Walk has 30m; give it 45m in one settle → completes at +30m, Other takes the last 15m.
    TrackerEngine.settle(s, SHIPPED, now + 45 * MIN, false, UTC);
    eq(s.consumed[0], 30 * MIN, "walk never exceeds its limit");
    eq(s.active, (Integer) 4, "Other auto-starts when Walk completes");
    eq(s.consumed[4], 15 * MIN, "overflow accrues to Other from completion instant");

    // Other resumes from its previous progress when the next activity completes.
    TrackerEngine.select(s, SHIPPED, 2, now + 50 * MIN, UTC);
    eq(s.consumed[4], 20 * MIN, "Other kept progress (incl. 5m until the tap)");
    TrackerEngine.settle(s, SHIPPED, now + 85 * MIN, false, UTC); // Eat completes at +80m, then 5m to Other
    eq(s.consumed[2], 30 * MIN, "eat capped");
    eq(s.active, (Integer) 4, "Other automatically resumes");
    eq(s.consumed[4], 25 * MIN, "Other resumed from previous progress (20m + 5m)");
  }

  static void userLeft() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 0, now, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 30 * MIN, false, UTC);           // Walk done → Other
    eq(s.consumed[4], 0L, "other starts after walk");
    TrackerEngine.settle(s, SHIPPED, now + 150 * MIN, false, UTC);          // Other runs its full 2h
    eq(s.phase, Phase.USER_LEFT, "Other exhausted → User Left");
    eq(s.active, -1, "no timer runs after User Left");
    eq(s.consumed[4], 2 * HOUR, "other exactly at limit");

    long frozenOther = s.consumed[4];
    long frozenStudy = s.consumed[1];
    TrackerEngine.settle(s, SHIPPED, now + 200 * MIN, false, UTC);
    eq(s.consumed[4], frozenOther, "timers stopped after User Left");
    TrackerEngine.select(s, SHIPPED, 1, now + 210 * MIN, UTC);
    eq(s.phase, Phase.USER_LEFT, "taps ignored after User Left");
    eq(s.active, -1, "taps ignored after User Left (active)");
    eq(s.consumed[1], frozenStudy, "no accrual after User Left");

    // Even with unused time in other activities, no new activity may start.
    eq(s.consumed[1], 0L, "study untouched even though it had unused time");
  }

  static void dayRollover() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 0, now, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 30 * MIN, false, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 150 * MIN, false, UTC); // User Left
    eq(s.phase, Phase.USER_LEFT, "user left before midnight");

    TrackerEngine.settle(s, SHIPPED, t("2026-01-29 00:00"), false, UTC);
    eq(s.phase, Phase.TRACKING, "new day starts even after User Left");
    eq(s.active, (Integer) 3, "new day starts with Sleep after User Left");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "all bars reset on new day " + i);
    eq(s.nextMidnight, t("2026-01-30 00:00"), "midnight advanced again");

    // Selectable again on the new day.
    TrackerEngine.select(s, SHIPPED, 0, t("2026-01-29 00:05"), UTC);
    eq(s.active, (Integer) 0, "activities selectable again on new day");
  }

  static void rebootSameDay() {
    // Spec example: Study active with 5h, phone restarts, 10 min boot.
    long now = t("2026-01-28 07:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 1, now, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 5 * HOUR, false, UTC);
    eq(s.consumed[1], 5 * HOUR, "study at 5h pre-reboot");
    long otherBefore = s.consumed[4];

    // Reboot detected at 12:10 (downtime from 12:00, last settle).
    TrackerEngine.settle(s, SHIPPED, now + 5 * HOUR + 10 * MIN, true, UTC);
    eq(s.consumed[1], 5 * HOUR, "Study 5h progress preserved through reboot");
    eq(s.consumed[4], otherBefore + 10 * MIN, "boot downtime added to Other");
    eq(s.active, (Integer) 1, "Study automatically resumed after boot");
    eq(s.phase, Phase.TRACKING, "still tracking after reboot");

    // After boot, Study continues accruing (downtime was not double-counted).
    TrackerEngine.settle(s, SHIPPED, now + 5 * HOUR + 15 * MIN, false, UTC);
    eq(s.consumed[1], 5 * HOUR + 5 * MIN, "Study resumes accruing after boot");
    eq(s.consumed[4], otherBefore + 10 * MIN, "downtime not charged twice");
  }

  static void rebootUserLeftDuringDowntime() {
    // Other nearly exhausted; downtime pushes it over → User Left, locked until midnight.
    long now = t("2026-01-28 09:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 0, now, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 30 * MIN, false, UTC);
    eq(s.active, (Integer) 4, "other auto-started");
    TrackerEngine.settle(s, SHIPPED, now + 140 * MIN, false, UTC); // Other at 1h50m
    eq(s.consumed[4], 110 * MIN, "other at 1h50m");
    eq(s.active, (Integer) 4, "other active");

    TrackerEngine.settle(s, SHIPPED, now + 155 * MIN, true, UTC);
    eq(s.phase, Phase.USER_LEFT, "downtime exhausting Other → User Left instead");
    eq(s.active, -1, "locked after downtime User Left");
    eq(s.consumed[4], 2 * HOUR, "other exactly capped");
    TrackerEngine.select(s, SHIPPED, 1, now + 170 * MIN, UTC);
    eq(s.active, -1, "still locked after User Left");
  }

  static void rebootCrossMidnight() {
    // Restart crosses midnight: downtime splits at midnight across the two days' Other budgets.
    long now = t("2026-01-27 23:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 1, now, UTC);
    eq(s.consumed[1], 0L, "study just started");

    // Device off 23:00 → boot 00:30 on Jan 28.
    TrackerEngine.settle(s, SHIPPED, t("2026-01-28 00:30"), true, UTC);
    eq(s.phase, Phase.TRACKING, "new day running after cross-midnight reboot");
    eq(s.active, (Integer) 3, "new day must start with Sleep");
    eq(s.consumed[3], 0L, "Sleep starts from zero on the new day");
    eq(s.consumed[1], 0L, "yesterday's Study progress reset with the day");
    eq(s.consumed[4], 30 * MIN, "post-midnight downtime goes to new day's Other");
    eq(s.nextMidnight, t("2026-01-29 00:00"), "midnight anchor correct");
  }

  static void rebootCrossMidnightLongOff() {
    // Phone off 22:00 → boot 09:00 next day. New day must start with Sleep (not User Left),
    // even though post-midnight downtime overflows Other's 2h budget.
    long now = t("2026-01-27 22:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 1, now, UTC);

    TrackerEngine.settle(s, SHIPPED, t("2026-01-28 09:00"), true, UTC);
    eq(s.phase, Phase.TRACKING, "long off across midnight: new day still starts");
    eq(s.active, (Integer) 3, "new day starts with Sleep");
    eq(s.consumed[3], 0L, "Sleep from zero");
    eq(s.consumed[4], 2 * HOUR, "post-midnight downtime capped at Other's limit");
    TrackerEngine.select(s, SHIPPED, 0, t("2026-01-28 09:05"), UTC);
    eq(s.active, (Integer) 0, "user can still act on the recovered day");
  }

  static void noDoubleCount() {
    // Rapid settles right after boot recovery must not charge the downtime again.
    long now = t("2026-01-28 03:00");
    State s = atDayStart(now);
    TrackerEngine.settle(s, SHIPPED, now + 2 * HOUR, false, UTC);
    long sleepBefore = s.consumed[3];
    long otherBefore = s.consumed[4];

    TrackerEngine.settle(s, SHIPPED, now + 2 * HOUR + 5 * MIN, true, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 2 * HOUR + 5 * MIN + 3_000L, false, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 2 * HOUR + 5 * MIN + 8_000L, true, UTC);
    eq(s.consumed[4], otherBefore + 5 * MIN + 5_000L,
        "each downtime window charged exactly once");
    check(otherBefore == 0L, "other untouched before downtime in this scenario");
    eq(s.consumed[3], sleepBefore + 3_000L, "active accrues only real post-boot time");
  }

  static void noBootSignalRecovery() {
    // BOOT_COMPLETED missed: the monotonic-clock reset still reveals the reboot.
    long now = t("2026-01-28 09:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 1, now, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 3 * HOUR, false, UTC);
    s.lastSettleElapsed = 50_000_000L; // pretend the app ran 13.9h of monotonic time

    long nowWall = now + 3 * HOUR + 10 * MIN;
    long nowElapsed = 60_000L; // monotonic clock reset → only 60s since boot → reboot happened
    check(TrackerEngine.looksLikeReboot(s, nowWall, nowElapsed), "reboot detected without broadcast");

    TrackerEngine.settle(s, SHIPPED, nowWall, true, UTC);
    eq(s.consumed[4], 10 * MIN, "missed-broadcast downtime still goes to Other");
    eq(s.active, (Integer) 1, "activity resumed");

    long okElapsed = 50_000_000L + 10 * MIN;
    check(!TrackerEngine.looksLikeReboot(s, nowWall, okElapsed),
        "normal process death (elapsed continues) is not mistaken for a reboot");
  }

  static void timeSetForwardChargesActive() {
    // Regression for the reported bug: the tracker starts at 00:00 with Sleep, the user
    // moves the clock from 00:00 to 05:50 in Settings, and comes back. Sleep must have
    // consumed 5h50m (10m left) — the gap must NOT be dumped into Other.
    long midnight = t("2026-01-28 00:00");
    State s = atDayStart(midnight); // Sleep auto-starts at 00:00
    s.lastSettleElapsed = 10 * 60_000L; // app ran 10 minutes of monotonic time

    // Wall clock jumps forward 00:00 → 05:50; monotonic clock keeps running normally.
    long wallJumped = t("2026-01-28 05:50");
    long monoAfterJump = s.lastSettleElapsed + 60_000L;
    check(!TrackerEngine.looksLikeReboot(s, wallJumped, monoAfterJump),
        "a manual time change is not a reboot, even with a huge forward jump");

    TrackerEngine.settle(s, SHIPPED, wallJumped, false, UTC);
    eq(s.consumed[3], 5 * HOUR + 50 * MIN,
        "Sleep charged for the whole 00:00→05:50 wall gap");
    eq(TrackerEngine.remainingOf(s, SHIPPED, 3), 10 * MIN,
        "exactly 10 minutes of Sleep left after the jump");
    eq(s.consumed[4], 0L, "Other untouched by a manual time change");
    eq(s.active, (Integer) 3, "Sleep still running after the jump");

    // Across midnight, an unsettled gap is split exactly at 00:00: the previous day
    // closes out and the new day starts with Sleep from zero.
    State s2 = atDayStart(midnight);
    TrackerEngine.settle(s2, SHIPPED, t("2026-01-28 01:30"), false, UTC);
    TrackerEngine.settle(s2, SHIPPED, t("2026-01-29 00:30"), false, UTC);
    eq(s2.phase, Phase.TRACKING, "new day running after late-noticed rollover");
    eq(s2.active, (Integer) 3, "new day starts with Sleep");
    eq(s2.consumed[3], 30 * MIN,
        "new day accrued only its own 00:00→00:30, not yesterday leftovers");
    eq(s2.dayStart, t("2026-01-29 00:00"), "new day anchored at the new midnight");
  }

  static void clockJumps() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 2, now, UTC);
    TrackerEngine.settle(s, SHIPPED, now + 10 * MIN, false, UTC);

    // Clock set backwards: no negative charge, no crash.
    TrackerEngine.settle(s, SHIPPED, now + 5 * MIN, false, UTC);
    eq(s.consumed[2], 10 * MIN, "clock backwards charges nothing");

    // Forward jump: honest charging, never exceeding limits.
    TrackerEngine.settle(s, SHIPPED, now + 90 * MIN, false, UTC);
    eq(s.consumed[2], 30 * MIN, "forward jump capped at limit");
    eq(s.active, (Integer) 4, "overflow after forward jump falls to Other");
    eq(s.consumed[4], 65 * MIN, "remainder after cap goes to Other");
  }

  static void invariantsRandomSim() {
    // Randomised fuzz over the shipped plan AND a custom plan: after every operation
    // verify the hard invariants (plan limits are checked against the plan itself).
    Plan custom = new Plan(
        new String[]{"gym", "work", "reading", "sleep", "other"},
        new String[]{"Gym", "Work", "Reading", "Sleep", "Other"},
        new String[]{"dumbbell", "briefcase", "book", "sleep", "other"},
        new String[]{"walk", "study", "eat", "sleep", "other"},
        new long[]{HOUR, 13 * HOUR, 60 * MIN, 6 * HOUR + 30 * MIN, 2 * HOUR + 30 * MIN},
        0, "other", "sleep");
    for (Plan plan : new Plan[]{SHIPPED, custom}) {
      Random rnd = new Random(42);
      for (int sim = 0; sim < 200; sim++) {
        State s = new State();
        TrackerEngine.freshInstall(s, plan, t("2026-01-01 15:00"), UTC);
        long now = t("2026-01-01 15:00") + rnd.nextInt((int) (12 * HOUR));
        for (int step = 0; step < 400; step++) {
          now += 1 + (long) rnd.nextInt((int) (90 * MIN));
          int op = rnd.nextInt(10);
          if (op < 6) {
            TrackerEngine.settle(s, plan, now, rnd.nextInt(12) == 0, UTC);
          } else {
            TrackerEngine.select(s, plan, rnd.nextInt(plan.count()), now, UTC);
          }
          verifyInvariants(s, plan, now, "sim " + sim + " step " + step);
        }
      }
    }
  }

  static void verifyInvariants(State s, Plan p, long now, String where) {
    int running = 0;
    long total = 0;
    int n = p.count();
    for (int i = 0; i < n; i++) {
      check(s.consumed[i] >= 0, where + ": negative consumed " + i);
      check(s.consumed[i] <= p.limit[i], where + ": limit exceeded " + i);
      if (TrackerEngine.isActive(s, i)) running++;
      total += s.consumed[i];
    }
    check(running <= 1, where + ": two activities ran simultaneously");
    int overflow = p.overflowIndex();
    if (s.phase == Phase.TRACKING) {
      check(s.active >= 0 && s.active < n, where + ": tracking without an active activity");
    } else {
      check(s.active == -1, where + ": phase " + s.phase + " with an active activity");
      check(s.consumed[overflow] >= p.limit[overflow] || s.phase == Phase.WAITING,
          where + ": locked phase without justification");
    }
    check(total <= 24 * HOUR, where + ": more than 24h booked");
    if (now < s.nextMidnight && s.phase == Phase.WAITING) {
      for (int i = 0; i < n; i++) {
        check(s.consumed[i] == 0, where + ": waiting state with progress");
      }
    }
  }

  static void timezone() {
    long now = t("2026-01-27 15:00"); // 20:30 IST
    State s = new State();
    TrackerEngine.freshInstall(s, SHIPPED, now, IST);
    eq(s.nextMidnight, t("2026-01-27 18:30"), "midnight computed in local zone (IST)");

    State tz2 = new State();
    TrackerEngine.freshInstall(tz2, SHIPPED, t("2026-01-27 15:00"), UTC);
    eq(tz2.nextMidnight, t("2026-01-28 00:00"), "midnight computed in local zone (UTC)");

    // DST-free sanity: next midnight chain is always 23–25h apart.
    long m = TrackerEngine.nextBoundary(SHIPPED, t("2026-01-01 00:00"), UTC);
    for (int i = 0; i < 12; i++) {
      long nm = TrackerEngine.nextBoundary(SHIPPED, m, UTC);
      long delta = nm - m;
      check(delta >= 23 * HOUR && delta <= 25 * HOUR, "midnight chain step sane " + i);
      m = nm;
    }
  }

  static void moveBudgetSuite() {
    long now = t("2026-01-28 10:00");
    State s = atDayStart(now);
    // Consume 30m of Sleep first so the donor-cap logic has something to bite on later.
    TrackerEngine.select(s, SHIPPED, 0, now, UTC); // Walk
    TrackerEngine.settle(s, SHIPPED, now + 10 * MIN, false, UTC); // Walk used 10m

    Plan study = SHIPPED, walk = SHIPPED;

    // Extend Walk (+30m) donated by Other (2h).
    BudgetEdit e = TrackerEngine.moveBudget(s, study, walk.indexOf("walk"), 30 * MIN,
        walk.indexOf("other"));
    check(e.ok, "extend walk from other accepted");
    eq(e.plan.totalMs(), Plan.DAY_MS, "total stays exactly 24h after extend");
    eq(e.plan.limit[walk.indexOf("walk")], 60 * MIN, "walk grew by 30m");
    eq(e.plan.limit[walk.indexOf("other")], 90 * MIN, "other shrank by 30m");
    eq(e.appliedMs, 30 * MIN, "applied amount reported");

    // Independent of the draft: the source SHIPPED plan is unchanged (immutability).
    eq(SHIPPED.limit[walk.indexOf("walk")], 30 * MIN, "source plan object is untouched");

    // Shrink Walk back — returns time to Other (capped by Walk's whole remaining).
    BudgetEdit back = TrackerEngine.moveBudget(s, e.plan, e.plan.indexOf("walk"), -30 * MIN,
        e.plan.indexOf("other"));
    check(back.ok, "shrink walk returns time to other");
    eq(back.plan.limit[back.plan.indexOf("walk")], 30 * MIN, "walk back to 30m");
    eq(back.plan.limit[back.plan.indexOf("other")], 2 * HOUR, "other restored to 2h");
    eq(back.plan.totalMs(), Plan.DAY_MS, "total preserved after shrink round-trip");

    // Walk already consumed 10m: shrinking by more than its remaining is capped.
    BudgetEdit cap = TrackerEngine.moveBudget(s, back.plan, back.plan.indexOf("walk"),
        -25 * MIN, back.plan.indexOf("other"));
    check(cap.ok, "shrink capped to Walk's remaining (20m)");
    eq(cap.appliedMs, 20 * MIN, "shrink limited to Walk's whole remaining time");
    eq(cap.plan.limit[cap.plan.indexOf("walk")], 10 * MIN, "walk limit = consumed, never below");
    eq(cap.plan.totalMs(), Plan.DAY_MS, "total preserved after capped shrink");

    // Increasing Study beyond what Other can donate is capped by Other's remaining.
    State empty = atDayStart(now);
    TrackerEngine.select(empty, SHIPPED, 0, now, UTC); // Walk
    TrackerEngine.settle(empty, SHIPPED, now + 110 * MIN, false, UTC);
    // Walk completes at 30m (00:00→), Other absorbs the remaining 80m.
    BudgetEdit greedy = TrackerEngine.moveBudget(empty, SHIPPED, SHIPPED.indexOf("study"),
        100 * HOUR, SHIPPED.indexOf("other"));
    check(greedy.ok, "extreme extend still applies, capped by the donor");
    long otherConsumed = empty.consumed[SHIPPED.indexOf("other")];
    long otherLimit = SHIPPED.limit[SHIPPED.indexOf("other")];
    eq(greedy.appliedMs, Math.max(0L, otherLimit - otherConsumed),
        "extreme extend capped at Other's whole remaining");
    eq(greedy.plan.totalMs(), Plan.DAY_MS, "total preserved after extreme extend");

    // A fully-spent donor cannot fund anything.
    State spent = atDayStart(now);
    TrackerEngine.select(spent, SHIPPED, 0, now, UTC); // Walk
    TrackerEngine.settle(spent, SHIPPED, now + 30 * MIN, false, UTC);   // Walk done → Other
    TrackerEngine.settle(spent, SHIPPED, now + 150 * MIN, false, UTC);  // Other runs 2h
    BudgetEdit broke = TrackerEngine.moveBudget(spent, SHIPPED, SHIPPED.indexOf("study"),
        15 * MIN, SHIPPED.indexOf("other"));
    check(!broke.ok, "an exhausted donor refuses the transfer");

    // Zero-delta and self-donor are rejected outright.
    BudgetEdit zero = TrackerEngine.moveBudget(s, SHIPPED, 0, 0L, 4);
    check(!zero.ok, "zero delta refused");
    BudgetEdit self = TrackerEngine.moveBudget(s, SHIPPED, 0, 10 * MIN, 0);
    check(!self.ok, "a task cannot lend to itself");

    // Mid-task extend of the RUNNING task works and grows that task's remaining time.
    State mid = atDayStart(now);
    TrackerEngine.select(mid, SHIPPED, 3, now, UTC); // Sleep active
    long before = TrackerEngine.remainingOf(mid, SHIPPED, 3);
    BudgetEdit live = TrackerEngine.moveBudget(mid, SHIPPED, 3, 30 * MIN, 4);
    check(live.ok, "extend the running task mid-task");
    long after = TrackerEngine.remainingOf(mid, live.plan, 3);
    eq(after - before, 30 * MIN, "running task gained the donated budget immediately");
    // The running task keeps accruing against the extended limit.
    State live2 = new State();
    live2.phase = Phase.TRACKING;
    live2.active = 3;
    live2.dayStart = now;
    live2.lastSettleWall = now;
    live2.nextMidnight = TrackerEngine.nextBoundary(live.plan, now, UTC);
    live2.consumed = new long[live.plan.count()];
    TrackerEngine.settle(live2, live.plan, now + 15 * MIN, false, UTC);
    eq(live2.consumed[3], 15 * MIN, "extended task accrues against its extended budget");
  }

  static void deleteAddSuite() {
    long now = t("2026-01-28 08:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 0, now, UTC); // Walk
    TrackerEngine.settle(s, SHIPPED, now + 20 * MIN, false, UTC); // Walk consumed 20m

    // Deleting Walk donates its WHOLE 30m budget to Other (consumed 20m+remaining 10m).
    BudgetEdit del = TrackerEngine.deleteTask(s, SHIPPED, SHIPPED.indexOf("walk"));
    check(del.ok, "deleting a task is allowed");
    eq(del.plan.count(), 4, "one task removed");
    eq(del.plan.totalMs(), Plan.DAY_MS, "total still exactly 24h after delete");
    eq(del.plan.limit[del.plan.indexOf("other")], 2 * HOUR + 30 * MIN,
        "deleted budget (whole, incl. consumed 20m) moved into Other");
    eq(del.plan.indexOf("walk"), -1, "deleted id is gone");

    // Deleting the catch-all is refused.
    BudgetEdit delOther = TrackerEngine.deleteTask(s, SHIPPED, SHIPPED.indexOf("other"));
    check(!delOther.ok, "the catch-all cannot be deleted");

    // Deleting down to MIN_TASKS is refused.
    Plan two = new Plan(new String[]{"solo", "other"}, new String[]{"Solo", "Other"},
        new String[]{"star", "other"}, new String[]{"eat", "other"},
        new long[]{22 * HOUR, 2 * HOUR}, 0, "other", "solo");
    State s2 = atDayStart(now, two);
    BudgetEdit delTwo = TrackerEngine.deleteTask(s2, two, two.indexOf("solo"));
    check(!delTwo.ok, "at least MIN_TASKS tasks must remain");

    // Adding a new task donates budget from the catch-all.
    BudgetEdit add = TrackerEngine.addTask(s, SHIPPED, "meditate", "Meditate", "leaf", "eat",
        15 * MIN, SHIPPED.indexOf("other"));
    check(add.ok, "adding a task funded by Other");
    eq(add.plan.count(), 6, "task added");
    eq(add.plan.totalMs(), Plan.DAY_MS, "total still exactly 24h after add");
    eq(add.plan.limit[add.plan.indexOf("meditate")], 15 * MIN, "new task received 15m");
    eq(add.plan.limit[add.plan.indexOf("other")], 105 * MIN, "Other donated 15m");

    // The new task is trackable: it runs, accrues and falls back to Other when spent.
    State day = atDayStart(now, add.plan);
    TrackerEngine.select(day, add.plan, add.plan.indexOf("meditate"), now, UTC);
    TrackerEngine.settle(day, add.plan, now + 20 * MIN, false, UTC);
    eq(day.consumed[add.plan.indexOf("meditate")], 15 * MIN, "new task completes at its budget");
    eq(day.active, add.plan.indexOf("other"), "new task falls back to the catch-all");

    // Budget for the new task is capped by what the donor has left.
    State spent = atDayStart(now);
    TrackerEngine.select(spent, SHIPPED, 0, now, UTC); // Walk
    TrackerEngine.settle(spent, SHIPPED, now + 30 * MIN, false, UTC);   // Walk done → Other
    TrackerEngine.settle(spent, SHIPPED, now + 150 * MIN, false, UTC);  // Other runs 2h
    BudgetEdit brokeAdd = TrackerEngine.addTask(spent, SHIPPED, "x", "X", "star", "other",
        15 * MIN, SHIPPED.indexOf("other"));
    check(!brokeAdd.ok, "an exhausted catch-all cannot fund a new task");

    // Duplicate task ids are refused.
    BudgetEdit dup = TrackerEngine.addTask(s, SHIPPED, "walk", "Walking", "walk", "walk",
        15 * MIN, SHIPPED.indexOf("other"));
    check(!dup.ok, "duplicate ids rejected");
  }

  static void reconcileSuite() {
    long now = t("2026-01-28 08:00");

    // The armed task hits its (possibly shrunken) limit after a config change:
    // reconcile rolls it forward to the catch-all.
    State s = atDayStart(now);
    TrackerEngine.select(s, SHIPPED, 2, now, UTC);   // Eat 30m active
    TrackerEngine.settle(s, SHIPPED, now + 10 * MIN, false, UTC);
    State shrunk = new State();
    shrunk.phase = Phase.TRACKING;
    shrunk.active = 2;
    shrunk.dayStart = now;
    shrunk.lastSettleWall = now + 10 * MIN;
    shrunk.nextMidnight = TrackerEngine.nextBoundary(SHIPPED, now, UTC);
    shrunk.consumed = s.consumed; // Eat at 10m of (now-shrunk) 5m limit
    Plan shrunkPlan = new Plan(SHIPPED.id, SHIPPED.name, SHIPPED.icon, SHIPPED.style,
        new long[]{30 * MIN, 15 * HOUR, 5 * MIN, 6 * HOUR, 2 * HOUR + 25 * MIN},
        0, "other", "sleep");
    TrackerEngine.reconcile(shrunk, shrunkPlan, now + 10 * MIN, UTC);
    eq(shrunk.active, (Integer) 4, "armed task spent after shrink → catch-all takes over");

    // If the armed pointer is the (spent) catch-all itself, the day ends.
    State all = atDayStart(now);
    TrackerEngine.select(all, SHIPPED, 0, now, UTC); // Walk
    TrackerEngine.settle(all, SHIPPED, now + 30 * MIN, false, UTC);   // Walk done → Other
    TrackerEngine.settle(all, SHIPPED, now + 150 * MIN, false, UTC);  // Other runs 2h → USER_LEFT
    State ended = new State();
    ended.phase = Phase.TRACKING; // stale: app has not noticed the day ended yet
    ended.active = 4;              // armed pointer is the (now spent) catch-all
    ended.dayStart = now;
    ended.lastSettleWall = now + 150 * MIN;
    ended.nextMidnight = TrackerEngine.nextBoundary(SHIPPED, now, UTC);
    ended.consumed = all.consumed; // everything spent
    TrackerEngine.reconcile(ended, SHIPPED, now + 150 * MIN, UTC);
    eq(ended.phase, Phase.USER_LEFT, "catch-all spent → reconcile ends the day");
    eq(ended.active, -1, "no timer after reconcile-forced USER_LEFT");

    // The armed task was DELETED in the new plan: reconcile re-arms the catch-all.
    Plan withoutWalk = new Plan(
        new String[]{"study", "eat", "sleep", "other"},
        new String[]{"Study", "Eat", "Sleep", "Other"},
        new String[]{"study", "eat", "sleep", "other"},
        new String[]{"study", "eat", "sleep", "other"},
        new long[]{15 * HOUR, 30 * MIN, 6 * HOUR, 2 * HOUR + 30 * MIN},
        0, "other", "sleep");
    State deleted = new State();
    deleted.phase = Phase.TRACKING;
    deleted.active = 4; // stale index beyond the new plan's bounds
    deleted.dayStart = now;
    deleted.lastSettleWall = now + 5 * MIN;
    deleted.nextMidnight = TrackerEngine.nextBoundary(withoutWalk, now, UTC);
    deleted.consumed = new long[withoutWalk.count()];
    TrackerEngine.reconcile(deleted, withoutWalk, now + 5 * MIN, UTC);
    check(deleted.active >= 0 && deleted.active < withoutWalk.count(),
        "deleted-armed task re-armed to a valid task");
    eq(deleted.active, withoutWalk.indexOf("other"), "re-armed to the catch-all");

    // 24h invariant still holds across the config-change scenarios above.
    eq(shrunkPlan.totalMs(), Plan.DAY_MS, "shrunken plan still totals 24h");
    eq(withoutWalk.totalMs(), Plan.DAY_MS, "plan-after-delete still totals 24h");
  }

  static void customBoundarySuite() {
    // A 06:30 day boundary: fresh install waits until tomorrow 06:30; the day then starts
    // with the auto-start task at 06:30, back-charged from 06:30 (not from install time).
    Plan dawn = new Plan(SHIPPED.id, SHIPPED.name, SHIPPED.icon, SHIPPED.style,
        SHIPPED.limit, 6 * 60 + 30, "other", "sleep");
    long now = t("2026-01-27 15:00");
    State s = fresh(now, dawn);
    eq(s.nextMidnight, t("2026-01-28 06:30"), "waiting targets the 06:30 boundary");

    TrackerEngine.settle(s, dawn, t("2026-01-28 06:30"), false, UTC);
    eq(s.phase, Phase.TRACKING, "day starts at the custom boundary");
    eq(s.active, (Integer) dawn.autoStartIndex(), "auto-start task armed at custom boundary");

    State late = fresh(t("2026-01-27 23:00"), dawn);
    TrackerEngine.settle(late, dawn, t("2026-01-28 06:45"), false, UTC);
    eq(late.consumed[dawn.autoStartIndex()], 15 * MIN,
        "late custom-boundary detection back-charges from 06:30");

    // While it is before the boundary today, the boundary is today; after it, tomorrow.
    eq(TrackerEngine.nextBoundary(dawn, t("2026-01-28 06:00"), UTC), t("2026-01-28 06:30"),
        "boundary later today when not yet reached");
    eq(TrackerEngine.nextBoundary(dawn, t("2026-01-28 07:00"), UTC), t("2026-01-29 06:30"),
        "boundary tomorrow once passed");
    eq(TrackerEngine.startOfToday(dawn, t("2026-01-28 05:00"), UTC), t("2026-01-27 06:30"),
        "current day started yesterday evening when before today's boundary");
    eq(TrackerEngine.startOfToday(dawn, t("2026-01-28 08:00"), UTC), t("2026-01-28 06:30"),
        "current day started at today's boundary once passed");

    // Rollover across a custom boundary preserves everything else (Sleep from zero).
    State roll = atDayStart(t("2026-01-27 06:30"), dawn);
    TrackerEngine.select(roll, dawn, 0, t("2026-01-27 06:30"), UTC);
    TrackerEngine.settle(roll, dawn, t("2026-01-27 09:00"), false, UTC);
    TrackerEngine.settle(roll, dawn, t("2026-01-28 06:30"), false, UTC);
    eq(roll.phase, Phase.TRACKING, "rollover across custom boundary works");
    eq(roll.active, (Integer) dawn.autoStartIndex(), "new custom day starts with auto-start");
    eq(roll.nextMidnight, t("2026-01-29 06:30"), "boundary advanced by one day");
  }

  static void customPlanDaySuite() {
    // A user-built plan: Gym 1h, Work 13h, Reading 1h, Sleep 6h30, Other 2h30 — sums to 24h.
    Plan p = new Plan(
        new String[]{"gym", "work", "reading", "sleep", "other"},
        new String[]{"Gym", "Work", "Reading", "Sleep", "Other"},
        new String[]{"dumbbell", "briefcase", "book", "sleep", "other"},
        new String[]{"walk", "study", "eat", "sleep", "other"},
        new long[]{HOUR, 13 * HOUR, HOUR, 6 * HOUR + 30 * MIN, 2 * HOUR + 30 * MIN},
        0, "other", "gym");
    eq(p.totalMs(), Plan.DAY_MS, "custom plan totals 24h");

    long now = t("2026-01-28 06:00");
    State s = atDayStart(t("2026-01-28 00:00"), p);
    TrackerEngine.settle(s, p, t("2026-01-28 00:30"), false, UTC);
    eq(s.active, (Integer) p.autoStartIndex(), "custom auto-start task armed");

    // Gym 1h: completes, overflow falls to Other even though Work has budget left.
    TrackerEngine.settle(s, p, t("2026-01-28 01:00"), false, UTC);
    eq(s.consumed[p.indexOf("gym")], HOUR, "gym completed at its limit");
    eq(s.active, (Integer) p.overflowIndex(), "custom overflow takes over");

    // A custom task completes → falls back to Other (never into Work automatically).
    State s2 = atDayStart(t("2026-01-28 00:00"), p);
    TrackerEngine.select(s2, p, p.indexOf("work"), t("2026-01-28 00:00"), UTC);
    TrackerEngine.settle(s2, p, t("2026-01-28 13:30"), false, UTC);
    eq(s2.consumed[p.indexOf("work")], 13 * HOUR, "work completed at 13h");
    eq(s2.active, (Integer) p.overflowIndex(), "work overflow falls to custom Other");
    eq(s2.consumed[p.indexOf("other")], 30 * MIN, "remainder went to Other, not to Reading");

    // Renamed/re-iconed tasks behave identically (ids are the identity, not names).
    Plan renamed = new Plan(p.id, new String[]{"Training", "Deep Work", "Reading", "Sleep", "Other"},
        p.icon, p.style, p.limit, p.boundaryMinute, p.overflowId, p.autoStartId);
    eq(renamed.indexOf("gym"), 0, "ids are stable across renames");
    State s3 = atDayStart(t("2026-01-28 00:00"), renamed);
    TrackerEngine.select(s3, renamed, 0, t("2026-01-28 00:00"), UTC);
    TrackerEngine.settle(s3, renamed, t("2026-01-28 00:30"), false, UTC);
    eq(s3.consumed[0], 30 * MIN, "renamed custom task accrues normally");
  }

  static void splitCustomSuite() {
    long start = t("2026-01-28 00:00");
    State seed = atDayStart(start, SHIPPED);
    long[] customParts = {5 * MIN, 10 * MIN, 15 * MIN}; // Walk's 30m budget, deliberately unequal.

    BudgetEdit edit = TrackerEngine.splitTaskCustom(seed, SHIPPED, 0, customParts);
    check(edit.ok, "unequal custom split whose parts sum to the task budget is accepted");
    if (!edit.ok) return;
    Plan plan = edit.plan;
    eq(plan.partCount[0], 3, "custom split stores its part count");
    eq(plan.partLimit(0, 0), 5 * MIN, "first custom part duration stored exactly");
    eq(plan.partLimit(0, 1), 10 * MIN, "second custom part duration stored exactly");
    eq(plan.partLimit(0, 2), 15 * MIN, "third custom part duration stored exactly");
    eq(plan.totalMs(), Plan.DAY_MS, "custom split preserves the 24-hour invariant");

    BudgetEdit wrongTotal = TrackerEngine.splitTaskCustom(seed, SHIPPED, 0,
        new long[]{5 * MIN, 10 * MIN, 14 * MIN});
    check(!wrongTotal.ok, "custom split with a mismatched total is rejected");

    State s = atDayStart(start, plan);
    TrackerEngine.select(s, plan, 0, start, UTC);
    eq(TrackerEngine.currentPart(s, 0), 0, "starting a split task runs its first part");
    eq(TrackerEngine.currentPartRemaining(s, plan, 0), 5 * MIN,
        "header/task timer uses the current custom part duration");

    // The first part fills; the engine marks it done, transfers any overrun to Other,
    // and stops the split task instead of automatically starting part two.
    long afterFirst = start + 5 * MIN + 20_000L;
    TrackerEngine.settle(s, plan, afterFirst, false, UTC);
    check(s.partDone[0][0], "first custom part marked complete");
    eq(s.consumed[0], 5 * MIN, "first part consumes only its own 5m allocation");
    eq(s.consumed[4], 20_000L, "part-boundary overrun transfers to Other");
    eq(s.active, (Integer) plan.overflowIndex(), "Other takes over at a split-part boundary");
    eq(TrackerEngine.currentPart(s, 0), -1, "completed part leaves task stopped");

    TrackerEngine.select(s, plan, 0, afterFirst, UTC);
    eq(TrackerEngine.currentPart(s, 0), 1, "next tap resumes at the next incomplete part");
    eq(TrackerEngine.currentPartRemaining(s, plan, 0), 10 * MIN,
        "second part gets its own unequal duration");
    long afterSecond = afterFirst + 10 * MIN;
    TrackerEngine.settle(s, plan, afterSecond, false, UTC);
    check(s.partDone[0][1], "second custom part marked complete at its 10m boundary");
    eq(s.active, (Integer) plan.overflowIndex(), "Other resumes after the second part");

    TrackerEngine.select(s, plan, 0, afterSecond, UTC);
    eq(TrackerEngine.currentPart(s, 0), 2, "third tap resumes the 15m final part");
    eq(TrackerEngine.currentPartRemaining(s, plan, 0), 15 * MIN,
        "third part gets its own unequal duration");
    TrackerEngine.settle(s, plan, afterSecond + 15 * MIN, false, UTC);
    check(s.partDone[0][2], "final custom part marked complete");
    eq(s.consumed[0], SHIPPED.limit[0], "all unequal parts together use exactly the task budget");
    eq(s.active, (Integer) plan.overflowIndex(), "Other resumes after the final part");
  }

  static void repairSuite() {
    // Budget-total mismatch: the overflow absorbs the surplus/deficit.
    Plan surplus = Plan.repair(SHIPPED.id, SHIPPED.name, SHIPPED.icon, SHIPPED.style,
        new long[]{30 * MIN, 16 * HOUR, 30 * MIN, 6 * HOUR, 2 * HOUR}, 0, "other", "sleep");
    eq(surplus.totalMs(), Plan.DAY_MS, "surplus plan repaired to exactly 24h");
    eq(surplus.limit[surplus.indexOf("other")], HOUR, "surplus was trimmed from the catch-all");

    Plan deficit = Plan.repair(SHIPPED.id, SHIPPED.name, SHIPPED.icon, SHIPPED.style,
        new long[]{30 * MIN, 14 * HOUR, 30 * MIN, 6 * HOUR, 2 * HOUR}, 0, "other", "sleep");
    eq(deficit.totalMs(), Plan.DAY_MS, "deficit plan repaired to exactly 24h");
    eq(deficit.limit[deficit.indexOf("other")], 3 * HOUR, "deficit donated to the catch-all");

    // Structural garbage: lengths/duplicates/count out of range → shipped defaults.
    Plan broken = Plan.repair(new String[]{"a"}, new String[]{"A"}, new String[]{"a"},
        new String[]{"walk"}, new long[]{Plan.DAY_MS}, 0, "a", "a");
    eq(broken.id[0], "walk", "structurally broken plan falls back to shipped defaults");

    Plan dupes = Plan.repair(new String[]{"a", "a"}, new String[]{"A", "A"}, new String[]{"a", "a"},
        new String[]{"walk", "walk"}, new long[]{12 * HOUR, 12 * HOUR}, 0, "a", "a");
    eq(dupes.id[0], "walk", "duplicate ids fall back to shipped defaults");

    // Overflow/auto-start references repaired to something valid.
    Plan oddRefs = Plan.repair(SHIPPED.id, SHIPPED.name, SHIPPED.icon, SHIPPED.style,
        SHIPPED.limit, 9999, "nope", "also-nope");
    eq(oddRefs.boundaryMinute, 1439, "boundary clamped to minute-of-day");
    eq(oddRefs.overflowId, "other", "unknown overflow falls back to the last task");
    eq(oddRefs.indexOf(oddRefs.autoStartId) >= 0, true, "auto-start reference always valid");
  }

  static void formatting() {
    eq(Fmt.hm(0), "0m", "hm zero");
    eq(Fmt.hm(3_200_000), "53m", "hm minutes only");
    eq(Fmt.hm(19_200_000), "5h 20m", "hm hours+minutes");
    eq(Fmt.hm(15 * HOUR), "15h", "hm hours only");
    eq(Fmt.used(19_200_000, 15 * HOUR), "5h 20m / 15h", "used format matches spec");
    eq(Fmt.remaining(15 * HOUR - 19_200_000), "9h 40m remaining", "remaining format matches spec");
    eq(Fmt.countdown(8 * HOUR + 25 * MIN), "Starts in 08h 25m", "countdown matches spec");
    eq(Fmt.countdown(5 * HOUR + 3 * MIN), "Starts in 05h 03m", "countdown zero padding");
    eq(Fmt.countdown(-60_000), "Starts in 00h 00m", "countdown clamps negative");
    eq(Fmt.countdown(3 * 24 * HOUR), "Starts in 23h 59m", "countdown clamps absurd values");
    eq(Fmt.hms(5 * HOUR + 58 * MIN + 14_000L), "5:58:14", "header clock format");
    eq(Fmt.hms(59_000L), "00:59", "header clock sub-minute format");
    eq(Fmt.hms(0), "00:00", "header clock zero");
    eq(Fmt.minuteOfDay(0), "00:00", "boundary zero formats as midnight");
    eq(Fmt.minuteOfDay(6 * 60 + 30), "06:30", "boundary formats as 24h time");
    eq(Fmt.minuteOfDay(23 * 60 + 59), "23:59", "boundary formats minute precision");
  }
}
