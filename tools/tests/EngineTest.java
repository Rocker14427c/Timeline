import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.Result;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Random;
import java.util.TimeZone;

/**
 * Plain-JVM verification of every behavioural rule in the product spec.
 * Exits non-zero on any failure; wired into CI.
 */
public class EngineTest {

  static int fails = 0;
  static int checks = 0;
  static final TimeZone UTC = TimeZone.getTimeZone("UTC");
  static final TimeZone IST = TimeZone.getTimeZone("Asia/Kolkata");
  static final long MIN = 60_000L;
  static final long HOUR = 3_600_000L;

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
    State s = new State();
    TrackerEngine.freshInstall(s, now, UTC);
    return s;
  }

  /** A valid state as it looks at the start of a tracking day (midnight, Sleep active, zero). */
  static State atDayStart(long midnight) {
    State s = new State();
    s.phase = Phase.TRACKING;
    s.active = TrackerEngine.SLEEP;
    s.dayStart = midnight;
    s.lastSettleWall = midnight;
    s.nextMidnight = TrackerEngine.nextMidnight(midnight, UTC);
    return s;
  }

  public static void main(String[] args) {
    limits();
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
    formatting();

    System.out.println();
    System.out.println("Checks run: " + checks + ", failures: " + fails);
    if (fails > 0) System.exit(1);
    System.out.println("ENGINE TESTS PASSED");
  }

  // Limits must total exactly 24 hours.
  static void limits() {
    long total = 0;
    for (long l : TrackerEngine.LIMITS) total += l;
    eq(total, 24 * HOUR, "five limits total exactly 24h");
    eq(TrackerEngine.LIMITS[0], 30 * MIN, "Walk limit 30m");
    eq(TrackerEngine.LIMITS[1], 15 * HOUR, "Study limit 15h");
    eq(TrackerEngine.LIMITS[2], 30 * MIN, "Eat limit 30m");
    eq(TrackerEngine.LIMITS[3], 6 * HOUR, "Sleep limit 6h");
    eq(TrackerEngine.LIMITS[4], 2 * HOUR, "Other limit 2h");
  }

  static void installAndWaiting() {
    long now = t("2026-01-27 15:00");
    State s = fresh(now);
    eq(s.phase, Phase.WAITING, "fresh install waits");
    eq(s.active, -1, "no active activity while waiting");
    eq(s.nextMidnight, t("2026-01-28 00:00"), "waits until next local midnight");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "all progress zero at install " + i);

    Result r = TrackerEngine.settle(s, now + 83 * MIN, false, UTC);
    eq(s.phase, Phase.WAITING, "still waiting later in the day");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "nothing accrues while waiting " + i);

    // Taps are ignored while waiting.
    TrackerEngine.select(s, TrackerEngine.STUDY, now + 90 * MIN, UTC);
    eq(s.phase, Phase.WAITING, "select ignored while waiting");
    eq(s.active, -1, "select ignored while waiting (active)");

    // Boot while waiting changes nothing until midnight.
    TrackerEngine.settle(s, now + 95 * MIN, true, UTC);
    eq(s.phase, Phase.WAITING, "boot while waiting keeps waiting");
    eq(s.consumed[TrackerEngine.OTHER], 0L, "no downtime charged while waiting");
  }

  static void midnightStart() {
    long now = t("2026-01-27 15:00");
    State s = fresh(now);

    // Tick exactly at 00:00: day starts with Sleep from zero.
    TrackerEngine.settle(s, t("2026-01-28 00:00"), false, UTC);
    eq(s.phase, Phase.TRACKING, "day starts at midnight");
    eq(s.active, (Integer) TrackerEngine.SLEEP, "new day starts with Sleep");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "bars reset at midnight " + i);
    eq(s.nextMidnight, t("2026-01-29 00:00"), "next midnight advanced");

    // Late detection (e.g. Doze): Sleep still accrues from 00:00, not from discovery time.
    State late = fresh(t("2026-01-27 23:00"));
    TrackerEngine.settle(late, t("2026-01-28 00:07"), false, UTC);
    eq(late.consumed[TrackerEngine.SLEEP], 7 * MIN, "late midnight detection back-charges Sleep from 00:00");
    eq(late.active, (Integer) TrackerEngine.SLEEP, "late detection still starts Sleep");
  }

  static void switching() {
    long now = t("2026-01-28 00:00");
    State s = fresh(t("2026-01-27 12:00"));
    TrackerEngine.settle(s, now, false, UTC); // day starts

    TrackerEngine.settle(s, now + 35 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.SLEEP], 35 * MIN, "sleep accrues");
    eq(s.active, (Integer) TrackerEngine.SLEEP, "sleep active");

    // Switch to Walk: previous progress preserved, new timer starts.
    TrackerEngine.select(s, TrackerEngine.WALK, now + 40 * MIN, UTC);
    eq(s.active, (Integer) TrackerEngine.WALK, "switch to walk");
    eq(s.consumed[TrackerEngine.SLEEP], 40 * MIN, "sleep keeps everything accrued up to the tap");
    eq(s.consumed[TrackerEngine.WALK], 0L, "walk starts at zero");

    TrackerEngine.settle(s, now + 45 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.WALK], 5 * MIN, "walk accrues after switch");

    // Tapping the active activity must NOT reset it.
    TrackerEngine.select(s, TrackerEngine.WALK, now + 50 * MIN, UTC);
    TrackerEngine.select(s, TrackerEngine.WALK, now + 55 * MIN, UTC);
    TrackerEngine.settle(s, now + 60 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.WALK], 20 * MIN, "re-tapping active never resets");

    // Resume an unfinished activity picks up where it left off.
    TrackerEngine.select(s, TrackerEngine.SLEEP, now + 61 * MIN, UTC);
    eq(s.consumed[TrackerEngine.SLEEP], 40 * MIN, "sleep resumes from previous progress");
    TrackerEngine.settle(s, now + 66 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.SLEEP], 45 * MIN, "sleep accrues again after resume");
  }

  static void autoFallback() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.WALK, now, UTC);

    // Walk has 30m; give it 45m in one settle → completes at +30m, Other takes the last 15m.
    TrackerEngine.settle(s, now + 45 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.WALK], 30 * MIN, "walk never exceeds its limit");
    eq(s.active, (Integer) TrackerEngine.OTHER, "Other auto-starts when Walk completes");
    eq(s.consumed[TrackerEngine.OTHER], 15 * MIN, "overflow accrues to Other from completion instant");

    // Other resumes from its previous progress when the next activity completes.
    TrackerEngine.select(s, TrackerEngine.EAT, now + 50 * MIN, UTC);
    eq(s.consumed[TrackerEngine.OTHER], 20 * MIN, "Other kept progress (incl. 5m until the tap)");
    TrackerEngine.settle(s, now + 85 * MIN, false, UTC); // Eat completes at +80m, then 5m to Other
    eq(s.consumed[TrackerEngine.EAT], 30 * MIN, "eat capped");
    eq(s.active, (Integer) TrackerEngine.OTHER, "Other automatically resumes");
    eq(s.consumed[TrackerEngine.OTHER], 25 * MIN, "Other resumed from previous progress (20m + 5m)");
  }

  static void userLeft() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.WALK, now, UTC);
    TrackerEngine.settle(s, now + 30 * MIN, false, UTC);           // Walk done → Other
    eq(s.consumed[TrackerEngine.OTHER], 0L, "other starts after walk");
    TrackerEngine.settle(s, now + 150 * MIN, false, UTC);          // Other runs its full 2h
    eq(s.phase, Phase.USER_LEFT, "Other exhausted → User Left");
    eq(s.active, -1, "no timer runs after User Left");
    eq(s.consumed[TrackerEngine.OTHER], 2 * HOUR, "other exactly at limit");

    long frozenOther = s.consumed[TrackerEngine.OTHER];
    long frozenStudy = s.consumed[TrackerEngine.STUDY];
    TrackerEngine.settle(s, now + 200 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.OTHER], frozenOther, "timers stopped after User Left");
    TrackerEngine.select(s, TrackerEngine.STUDY, now + 210 * MIN, UTC);
    eq(s.phase, Phase.USER_LEFT, "taps ignored after User Left");
    eq(s.active, -1, "taps ignored after User Left (active)");
    eq(s.consumed[TrackerEngine.STUDY], frozenStudy, "no accrual after User Left");

    // Even with unused time in other activities, no new activity may start.
    eq(s.consumed[TrackerEngine.STUDY], 0L, "study untouched even though it had unused time");
  }

  static void dayRollover() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.WALK, now, UTC);
    TrackerEngine.settle(s, now + 30 * MIN, false, UTC);
    TrackerEngine.settle(s, now + 150 * MIN, false, UTC); // User Left
    eq(s.phase, Phase.USER_LEFT, "user left before midnight");

    TrackerEngine.settle(s, t("2026-01-29 00:00"), false, UTC);
    eq(s.phase, Phase.TRACKING, "new day starts even after User Left");
    eq(s.active, (Integer) TrackerEngine.SLEEP, "new day starts with Sleep after User Left");
    for (int i = 0; i < 5; i++) eq(s.consumed[i], 0L, "all bars reset on new day " + i);
    eq(s.nextMidnight, t("2026-01-30 00:00"), "midnight advanced again");

    // Selectable again on the new day.
    TrackerEngine.select(s, TrackerEngine.WALK, t("2026-01-29 00:05"), UTC);
    eq(s.active, (Integer) TrackerEngine.WALK, "activities selectable again on new day");
  }

  static void rebootSameDay() {
    // Spec example: Study active with 5h, phone restarts, 10 min boot.
    long now = t("2026-01-28 07:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.STUDY, now, UTC);
    TrackerEngine.settle(s, now + 5 * HOUR, false, UTC);
    eq(s.consumed[TrackerEngine.STUDY], 5 * HOUR, "study at 5h pre-reboot");
    long otherBefore = s.consumed[TrackerEngine.OTHER];

    // Reboot detected at 12:10 (downtime from 12:00, last settle).
    TrackerEngine.settle(s, now + 5 * HOUR + 10 * MIN, true, UTC);
    eq(s.consumed[TrackerEngine.STUDY], 5 * HOUR, "Study 5h progress preserved through reboot");
    eq(s.consumed[TrackerEngine.OTHER], otherBefore + 10 * MIN, "boot downtime added to Other");
    eq(s.active, (Integer) TrackerEngine.STUDY, "Study automatically resumed after boot");
    eq(s.phase, Phase.TRACKING, "still tracking after reboot");

    // After boot, Study continues accruing (downtime was not double-counted).
    TrackerEngine.settle(s, now + 5 * HOUR + 15 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.STUDY], 5 * HOUR + 5 * MIN, "Study resumes accruing after boot");
    eq(s.consumed[TrackerEngine.OTHER], otherBefore + 10 * MIN, "downtime not charged twice");
  }

  static void rebootUserLeftDuringDowntime() {
    // Other nearly exhausted; downtime pushes it over → User Left, locked until midnight.
    long now = t("2026-01-28 09:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.WALK, now, UTC);
    TrackerEngine.settle(s, now + 30 * MIN, false, UTC);
    eq(s.active, (Integer) TrackerEngine.OTHER, "other auto-started");
    TrackerEngine.settle(s, now + 140 * MIN, false, UTC); // Other at 1h50m
    eq(s.consumed[TrackerEngine.OTHER], 110 * MIN, "other at 1h50m");
    eq(s.active, (Integer) TrackerEngine.OTHER, "other active");

    TrackerEngine.settle(s, now + 155 * MIN, true, UTC);
    eq(s.phase, Phase.USER_LEFT, "downtime exhausting Other → User Left instead");
    eq(s.active, -1, "locked after downtime User Left");
    eq(s.consumed[TrackerEngine.OTHER], 2 * HOUR, "other exactly capped");
    TrackerEngine.select(s, TrackerEngine.STUDY, now + 170 * MIN, UTC);
    eq(s.active, -1, "still locked after User Left");
  }

  static void rebootCrossMidnight() {
    // Restart crosses midnight: downtime splits at midnight across the two days' Other budgets.
    long now = t("2026-01-27 23:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.STUDY, now, UTC);
    eq(s.consumed[TrackerEngine.STUDY], 0L, "study just started");

    // Device off 23:00 → boot 00:30 on Jan 28.
    TrackerEngine.settle(s, t("2026-01-28 00:30"), true, UTC);
    eq(s.phase, Phase.TRACKING, "new day running after cross-midnight reboot");
    eq(s.active, (Integer) TrackerEngine.SLEEP, "new day must start with Sleep");
    eq(s.consumed[TrackerEngine.SLEEP], 0L, "Sleep starts from zero on the new day");
    eq(s.consumed[TrackerEngine.STUDY], 0L, "yesterday's Study progress reset with the day");
    eq(s.consumed[TrackerEngine.OTHER], 30 * MIN, "post-midnight downtime goes to new day's Other");
    eq(s.nextMidnight, t("2026-01-29 00:00"), "midnight anchor correct");
  }

  static void rebootCrossMidnightLongOff() {
    // Phone off 22:00 → boot 09:00 next day. New day must start with Sleep (not User Left),
    // even though post-midnight downtime overflows Other's 2h budget.
    long now = t("2026-01-27 22:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.STUDY, now, UTC);

    TrackerEngine.settle(s, t("2026-01-28 09:00"), true, UTC);
    eq(s.phase, Phase.TRACKING, "long off across midnight: new day still starts");
    eq(s.active, (Integer) TrackerEngine.SLEEP, "new day starts with Sleep");
    eq(s.consumed[TrackerEngine.SLEEP], 0L, "Sleep from zero");
    eq(s.consumed[TrackerEngine.OTHER], 2 * HOUR, "post-midnight downtime capped at Other's limit");
    TrackerEngine.select(s, TrackerEngine.WALK, t("2026-01-28 09:05"), UTC);
    eq(s.active, (Integer) TrackerEngine.WALK, "user can still act on the recovered day");
  }

  static void noDoubleCount() {
    // Rapid settles right after boot recovery must not charge the downtime again.
    long now = t("2026-01-28 03:00");
    State s = atDayStart(now);
    TrackerEngine.settle(s, now + 2 * HOUR, false, UTC);
    long sleepBefore = s.consumed[TrackerEngine.SLEEP];
    long otherBefore = s.consumed[TrackerEngine.OTHER];

    TrackerEngine.settle(s, now + 2 * HOUR + 5 * MIN, true, UTC);
    TrackerEngine.settle(s, now + 2 * HOUR + 5 * MIN + 3_000L, false, UTC);
    TrackerEngine.settle(s, now + 2 * HOUR + 5 * MIN + 8_000L, true, UTC);
    eq(s.consumed[TrackerEngine.OTHER], otherBefore + 5 * MIN + 5_000L,
        "each downtime window charged exactly once");
    check(otherBefore == 0L, "other untouched before downtime in this scenario");
    eq(s.consumed[TrackerEngine.SLEEP], sleepBefore + 3_000L, "active accrues only real post-boot time");
  }

  static void noBootSignalRecovery() {
    // BOOT_COMPLETED missed: the monotonic-clock reset still reveals the reboot.
    long now = t("2026-01-28 09:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.STUDY, now, UTC);
    TrackerEngine.settle(s, now + 3 * HOUR, false, UTC);
    s.lastSettleElapsed = 50_000_000L; // pretend the app ran 13.9h of monotonic time

    long nowWall = now + 3 * HOUR + 10 * MIN;
    long nowElapsed = 60_000L; // monotonic clock reset → only 60s since boot → reboot happened
    check(TrackerEngine.looksLikeReboot(s, nowWall, nowElapsed), "reboot detected without broadcast");

    TrackerEngine.settle(s, nowWall, true, UTC);
    eq(s.consumed[TrackerEngine.OTHER], 10 * MIN, "missed-broadcast downtime still goes to Other");
    eq(s.active, (Integer) TrackerEngine.STUDY, "activity resumed");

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

    TrackerEngine.settle(s, wallJumped, false, UTC);
    eq(s.consumed[TrackerEngine.SLEEP], 5 * HOUR + 50 * MIN,
        "Sleep charged for the whole 00:00→05:50 wall gap");
    eq(TrackerEngine.remainingOf(s, TrackerEngine.SLEEP), 10 * MIN,
        "exactly 10 minutes of Sleep left after the jump");
    eq(s.consumed[TrackerEngine.OTHER], 0L, "Other untouched by a manual time change");
    eq(s.active, (Integer) TrackerEngine.SLEEP, "Sleep still running after the jump");

    // Across midnight, an unsettled gap is split exactly at 00:00: the previous day
    // closes out and the new day starts with Sleep from zero.
    State s2 = atDayStart(midnight);
    TrackerEngine.settle(s2, t("2026-01-28 01:30"), false, UTC);
    TrackerEngine.settle(s2, t("2026-01-29 00:30"), false, UTC);
    eq(s2.phase, Phase.TRACKING, "new day running after late-noticed rollover");
    eq(s2.active, (Integer) TrackerEngine.SLEEP, "new day starts with Sleep");
    eq(s2.consumed[TrackerEngine.SLEEP], 30 * MIN,
        "new day accrued only its own 00:00→00:30, not yesterday leftovers");
    eq(s2.dayStart, t("2026-01-29 00:00"), "new day anchored at the new midnight");
  }

  static void clockJumps() {
    long now = t("2026-01-28 12:00");
    State s = atDayStart(now);
    TrackerEngine.select(s, TrackerEngine.EAT, now, UTC);
    TrackerEngine.settle(s, now + 10 * MIN, false, UTC);

    // Clock set backwards: no negative charge, no crash.
    TrackerEngine.settle(s, now + 5 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.EAT], 10 * MIN, "clock backwards charges nothing");

    // Forward jump: honest charging, never exceeding limits.
    TrackerEngine.settle(s, now + 90 * MIN, false, UTC);
    eq(s.consumed[TrackerEngine.EAT], 30 * MIN, "forward jump capped at limit");
    eq(s.active, (Integer) TrackerEngine.OTHER, "overflow after forward jump falls to Other");
    eq(s.consumed[TrackerEngine.OTHER], 65 * MIN, "remainder after cap goes to Other");
  }

  static void invariantsRandomSim() {
    // Randomised fuzz: after every operation verify the hard invariants.
    Random rnd = new Random(42);
    for (int sim = 0; sim < 200; sim++) {
      State s = new State();
      TrackerEngine.freshInstall(s, t("2026-01-01 15:00"), UTC);
      long now = t("2026-01-01 15:00") + rnd.nextInt((int) (12 * HOUR));
      for (int step = 0; step < 400; step++) {
        now += 1 + (long) rnd.nextInt((int) (90 * MIN));
        int op = rnd.nextInt(10);
        if (op < 6) {
          TrackerEngine.settle(s, now, rnd.nextInt(12) == 0, UTC);
        } else {
          TrackerEngine.select(s, rnd.nextInt(5), now, UTC);
        }
        verifyInvariants(s, now, "sim " + sim + " step " + step);
      }
    }
  }

  static void verifyInvariants(State s, long now, String where) {
    int running = 0;
    long total = 0;
    for (int i = 0; i < 5; i++) {
      check(s.consumed[i] >= 0, where + ": negative consumed " + i);
      check(s.consumed[i] <= TrackerEngine.LIMITS[i], where + ": limit exceeded " + i);
      if (TrackerEngine.isActive(s, i)) running++;
      total += s.consumed[i];
    }
    check(running <= 1, where + ": two activities ran simultaneously");
    if (s.phase == Phase.TRACKING) {
      check(s.active >= 0 && s.active < 5, where + ": tracking without an active activity");
    } else {
      check(s.active == -1, where + ": phase " + s.phase + " with an active activity");
      check(s.consumed[TrackerEngine.OTHER] >= TrackerEngine.LIMITS[TrackerEngine.OTHER]
              || s.phase == Phase.WAITING,
          where + ": locked phase without justification");
    }
    check(total <= 24 * HOUR, where + ": more than 24h booked");
    if (now < s.nextMidnight && s.phase == Phase.WAITING) {
      for (int i = 0; i < 5; i++) {
        check(s.consumed[i] == 0, where + ": waiting state with progress");
      }
    }
  }

  static void timezone() {
    long now = t("2026-01-27 15:00"); // 20:30 IST
    State s = new State();
    TrackerEngine.freshInstall(s, now, IST);
    eq(s.nextMidnight, t("2026-01-27 18:30"), "midnight computed in local zone (IST)");

    State tz2 = new State();
    TrackerEngine.freshInstall(tz2, t("2026-01-27 15:00"), UTC);
    eq(tz2.nextMidnight, t("2026-01-28 00:00"), "midnight computed in local zone (UTC)");

    // DST-free sanity: next midnight chain is always 23–25h apart.
    long m = TrackerEngine.nextMidnight(t("2026-01-01 00:00"), UTC);
    for (int i = 0; i < 12; i++) {
      long nm = TrackerEngine.nextMidnight(m, UTC);
      long delta = nm - m;
      check(delta >= 23 * HOUR && delta <= 25 * HOUR, "midnight chain step sane " + i);
      m = nm;
    }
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
  }
}
