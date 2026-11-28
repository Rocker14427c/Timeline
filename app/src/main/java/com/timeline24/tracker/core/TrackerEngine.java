package com.timeline24.tracker.core;

import java.util.Arrays;
import java.util.Calendar;
import java.util.TimeZone;

/**
 * Pure, Android-free state machine for the 24-hour activity tracker.
 *
 * <p>Design invariants (all enforced by {@link #settle}):
 * <ul>
 *   <li>Exactly one activity accumulates time at any moment (or none, when waiting / locked).</li>
 *   <li>All time accounting is derived from wall-clock timestamps, never from tick counts —
 *       missed visual updates can never corrupt the math.</li>
 *   <li>Walk 30m + Study 15h + Eat 30m + Sleep 6h + Other 2h = exactly 24 hours.</li>
 *   <li>When Walk/Study/Eat/Sleep reaches its limit the overflow automatically falls through
 *       to Other; when Other reaches its limit the day ends in USER_LEFT.</li>
 *   <li>Phone-restart downtime is untracked time: it is charged to Other (once), while the
 *       previously active activity keeps its progress and simply resumes after recovery.</li>
 *   <li>Every local midnight resets the day and starts Sleep from zero — including after
 *       USER_LEFT and including across reboots.</li>
 * </ul>
 */
public final class TrackerEngine {

  public static final int WALK = 0;
  public static final int STUDY = 1;
  public static final int EAT = 2;
  public static final int SLEEP = 3;
  public static final int OTHER = 4;
  public static final int COUNT = 5;

  public static final String[] NAMES = {"Walk", "Study", "Eat", "Sleep", "Other"};

  /** Daily limits in milliseconds; sums to exactly 24 hours. */
  public static final long[] LIMITS = {
      30L * 60_000L,        // Walk  - 30 minutes
      15L * 3_600_000L,     // Study - 15 hours
      30L * 60_000L,        // Eat   - 30 minutes
      6L * 3_600_000L,      // Sleep - 6 hours
      2L * 3_600_000L,      // Other - 2 hours
  };

  public enum Phase { WAITING, TRACKING, USER_LEFT }

  /** Complete persisted state; ownership of mutation is the engine's. */
  public static final class State {
    public Phase phase = Phase.WAITING;
    /** Index of the currently accumulating activity, or -1 when none. */
    public int active = -1;
    /** Epoch ms of the local midnight the current (or upcoming) day started at; 0 while WAITING. */
    public long dayStart = 0L;
    /** Epoch ms of the next local midnight that governs rollover / end of waiting. */
    public long nextMidnight = 0L;
    /** Wall clock of the last settlement — everything after it is still untracked. */
    public long lastSettleWall = 0L;
    /** Monotonic clock (SystemClock.elapsedRealtime) at the last settlement; reboot detector. */
    public long lastSettleElapsed = 0L;
    /** Consumed time per activity, in milliseconds. */
    public final long[] consumed = new long[COUNT];
  }

  /** Outcome of an operation, used to decide whether the widget needs a repaint. */
  public static final class Result {
    public boolean visualChanged;
  }

  private TrackerEngine() {}

  // ------------------------------------------------------------------ setup

  /** First-install state: inactive until the next local midnight, all progress at zero. */
  public static void freshInstall(State s, long now, TimeZone tz) {
    s.phase = Phase.WAITING;
    s.active = -1;
    s.dayStart = 0L;
    s.nextMidnight = nextMidnight(now, tz);
    s.lastSettleWall = now;
    Arrays.fill(s.consumed, 0L);
  }

  /** The next local midnight strictly after {@code now}. */
  public static long nextMidnight(long now, TimeZone tz) {
    Calendar c = Calendar.getInstance(tz);
    c.setTimeInMillis(now);
    c.set(Calendar.HOUR_OF_DAY, 0);
    c.set(Calendar.MINUTE, 0);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    if (c.getTimeInMillis() <= now) {
      c.add(Calendar.DAY_OF_YEAR, 1);
    }
    return c.getTimeInMillis();
  }

  /** The local midnight that started today (≤ now). */
  public static long startOfToday(long now, TimeZone tz) {
    Calendar c = Calendar.getInstance(tz);
    c.setTimeInMillis(now);
    c.set(Calendar.HOUR_OF_DAY, 0);
    c.set(Calendar.MINUTE, 0);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    return c.getTimeInMillis();
  }

  // -------------------------------------------------------------- main ops

  /**
   * Brings the state up to date for {@code now}.
   *
   * @param boot when true the gap is treated as untracked reboot downtime: it is charged to
   *             Other (capped), the previously active activity keeps its progress and resumes
   *             once the settle completes. Time that falls after a midnight boundary is split
   *             correctly across the old and the new day.
   */
  public static Result settle(State s, long now, boolean boot, TimeZone tz) {
    Result r = new Result();
    if (s.nextMidnight <= 0L) {
      freshInstall(s, now, tz);
    }
    int guard = 0;
    while (guard++ < 48) {
      if (now < s.nextMidnight) {
        if (s.phase == Phase.TRACKING && s.active >= 0 && s.active < COUNT) {
          long gap = now - s.lastSettleWall;
          if (gap <= 0L) {
            // Clock moved backwards (manual change, NTP correction): charge nothing.
            s.lastSettleWall = now;
            return r;
          }
          // USER_LEFT may only be entered from downtime that happens inside a day that was
          // already running *before* the gap began. If the day was itself (re)started by this
          // settle (reboot across midnight) the new day must start with Sleep regardless.
          boolean allowUserLeft = s.dayStart > 0L && s.dayStart < s.lastSettleWall;
          charge(s, gap, boot, allowUserLeft, r);
          s.lastSettleWall = now;
        } else {
          // WAITING (first install) or USER_LEFT (locked): nothing accumulates.
          s.lastSettleWall = now;
        }
        return r;
      }
      // now >= nextMidnight → close the old day at exactly midnight, then loop for the new one.
      long mid = s.nextMidnight;
      if (s.phase == Phase.TRACKING && s.active >= 0 && s.active < COUNT) {
        long pre = mid - s.lastSettleWall;
        if (pre > 0L) {
          charge(s, pre, boot, false, r);
        }
      }
      startDay(s, mid, tz);
      r.visualChanged = true;
    }
    return r; // pathological clock jump; never loops forever
  }

  /**
   * User tap on an activity icon. Settles first, then applies the selection rules:
   * tapping the active activity is a no-op (never resets), completed activities are locked,
   * anything else becomes active and resumes its previous progress.
   */
  public static Result select(State s, int id, long now, TimeZone tz) {
    Result r = settle(s, now, false, tz);
    if (s.phase != Phase.TRACKING) return r;
    if (id < 0 || id >= COUNT) return r;
    if (id == s.active) return r;
    if (s.consumed[id] >= LIMITS[id]) return r;
    s.active = id;
    s.lastSettleWall = now;
    r.visualChanged = true;
    return r;
  }

  /**
   * Detects a reboot without relying solely on the BOOT_COMPLETED broadcast.
   *
   * <p>Only a reset of the monotonic clock ({@code SystemClock.elapsedRealtime}) counts as a
   * reboot: inside one boot it never decreases, so a value that now reads earlier than the
   * last settlement can only mean the device rebooted since then.
   *
   * <p>A jump of the WALL clock is NOT a reboot. Manually moving the clock in Settings (or an
   * NTP correction, or a date change) leaves the monotonic clock running, and that time must
   * be charged honestly to the running activity like any other wall time — not thrown into
   * Other as "untracked downtime".
   *
   * @param nowWall wall clock at the check (unused — retained for call-site clarity)
   */
  public static boolean looksLikeReboot(State s, long nowWall, long nowElapsed) {
    if (s == null || s.lastSettleElapsed <= 0L) return false;
    // 2s of slack for exotic OEM timers; the monotonic clock never moves backwards otherwise.
    return nowElapsed + 2_000L < s.lastSettleElapsed;
  }

  // -------------------------------------------------------------- read-outs

  public static long remainingOf(State s, int i) {
    return Math.max(0L, LIMITS[i] - s.consumed[i]);
  }

  public static boolean isComplete(State s, int i) {
    return s.consumed[i] >= LIMITS[i];
  }

  /** Progress in 1/1000 units, clamped. */
  public static int progressOf(State s, int i) {
    double p = 1000.0 * s.consumed[i] / LIMITS[i];
    return (int) Math.min(1000L, Math.max(0L, Math.round(p)));
  }

  public static boolean isActive(State s, int i) {
    return s.phase == Phase.TRACKING && s.active == i;
  }

  public static boolean selectable(State s, int i) {
    return s.phase == Phase.TRACKING && s.active != i && !isComplete(s, i);
  }

  // -------------------------------------------------------------- internals

  private static void startDay(State s, long midnight, TimeZone tz) {
    Arrays.fill(s.consumed, 0L);
    s.phase = Phase.TRACKING;
    s.active = SLEEP;               // every new day starts with Sleep, even after USER_LEFT
    s.dayStart = midnight;
    s.lastSettleWall = midnight;    // Sleep accrues from 00:00 even when noticed late
    s.nextMidnight = nextMidnight(midnight, tz);
  }

  /**
   * Charges {@code elapsed} milliseconds of real time. Normal tracking cascades through the
   * active activity into Other; reboot downtime goes straight to Other and leaves the active
   * activity untouched.
   */
  private static void charge(State s, long elapsed, boolean boot, boolean allowUserLeft, Result r) {
    if (boot) {
      // Restart downtime is untracked: it belongs to Other. The previously active
      // activity preserves its progress and resumes after recovery.
      long rem = Math.max(0L, LIMITS[OTHER] - s.consumed[OTHER]);
      long take = Math.min(elapsed, rem);
      if (take > 0L) {
        s.consumed[OTHER] += take;
      }
      if (s.consumed[OTHER] >= LIMITS[OTHER] && allowUserLeft && s.phase == Phase.TRACKING) {
        // Other reached its limit during downtime: the day ends here.
        s.phase = Phase.USER_LEFT;
        s.active = -1;
        r.visualChanged = true;
      }
      return;
    }

    int a = s.active;
    long rem = Math.max(0L, LIMITS[a] - s.consumed[a]);
    long take = Math.min(elapsed, rem);
    if (take > 0L) {
      s.consumed[a] += take;
    }
    if (s.consumed[a] < LIMITS[a]) {
      return; // still running
    }
    if (a == OTHER) {
      // Other reached its 2-hour limit: the day is over, everything locks until midnight.
      s.phase = Phase.USER_LEFT;
      s.active = -1;
      r.visualChanged = true;
      return;
    }
    // The main activity reached its limit mid-gap: Other automatically resumes
    // from its own previous progress and absorbs any remainder.
    s.active = OTHER;
    r.visualChanged = true;
    long remO = Math.max(0L, LIMITS[OTHER] - s.consumed[OTHER]);
    long left = elapsed - take;
    long takeO = Math.min(left, remO);
    if (takeO > 0L) {
      s.consumed[OTHER] += takeO;
    }
    if (s.consumed[OTHER] >= LIMITS[OTHER]) {
      s.phase = Phase.USER_LEFT;
      s.active = -1;
      r.visualChanged = true;
    }
  }
}
