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
 *   <li>The plan's per-task limits sum to exactly 24 hours (enforced by {@link Plan}).</li>
 *   <li>When a task reaches its limit the overflow automatically falls through to the plan's
 *       catch-all (the shipped "Other"); when the catch-all reaches its limit the day ends
 *       in USER_LEFT.</li>
 *   <li>Phone-restart downtime is untracked time: it is charged to the catch-all (once), while
 *       the previously active activity keeps its progress and simply resumes after recovery.</li>
 *   <li>Every local day boundary (00:00 by default; configurable) resets the day and starts
 *       Sleep from zero — including after USER_LEFT and including across reboots.</li>
 * </ul>
 *
 * <p>Split parts: a task may be divided into N parts (e.g. Eat 30m → 3 × 10m). When the
 * currently running part fills, the task stops and the catch-all automatically takes over.
 * The user taps the task again to run the next part. Completed parts are tracked per task.
 *
 * <p>History + streak: each day that ends with every non-catch-all task complete is a
 * "completed day". The last 14 days are kept; a streak of 3+ consecutive completed days
 * is reported.
 *
 * <p>Recovery: from USER_LEFT the user can borrow time from other tasks (reducing their
 * remaining budget) and add it to the task that caused USER_LEFT. The longer it has been
 * since USER_LEFT, the more remaining budget "Other" must hold before the lock is lifted —
 * keeping the 24 h total exact.
 *
 * <p>Everything is parameterised by a {@link Plan}: an arbitrary task set whose limits always
 * total exactly 24 hours. The shipped 5-task plan with a 00:00 boundary behaves byte-for-byte
 * like the pre-customisation engine.
 */
public final class TrackerEngine {

  public enum Phase { WAITING, TRACKING, USER_LEFT }

  /** Complete persisted state; ownership of mutation is the engine's. */
  public static final class State {
    public Phase phase = Phase.WAITING;
    /** Index of the currently accumulating activity, or -1 when none. */
    public int active = -1;
    /** Epoch ms of the local boundary instant the current (or upcoming) day started at (0 while WAITING). */
    public long dayStart = 0L;
    /** Epoch ms of the next local boundary that governs rollover / end of waiting. */
    public long nextMidnight = 0L;
    /** Wall clock of the last settlement — everything after it is still untracked. */
    public long lastSettleWall = 0L;
    /** Monotonic clock (SystemClock.elapsedRealtime) at the last settlement; reboot detector. */
    public long lastSettleElapsed = 0L;
    /** Consumed time per activity, in milliseconds; sized to the plan's task count. */
    public long[] consumed = new long[0];

    // -------- split parts
    /** Current part index being accumulated for each task, or -1 when not active. */
    public int[] currentPart = new int[0];
    /** partDone[i][j] == true when part j of task i is fully completed. */
    public boolean[][] partDone = new boolean[0][];

    // -------- daily history + streak (last 14 days)
    /** Day-start epoch ms for each of the last 14 history slots. 0 = empty slot. */
    public long[] historyDays = new long[14];
    /** historyCompleted[k] == 1 when historyDays[k] was a completed day. */
    public byte[] historyCompleted = new byte[14];
    /** Current consecutive completed-day streak. */
    public int streak = 0;
    /** Epoch ms of the last day that was finalized (for streak rollover detection). */
    public long lastFinalizedDay = 0L;
  }

  /** Outcome of an operation, used to decide whether the widget needs a repaint. */
  public static final class Result {
    public boolean visualChanged;
    /** Set when a part boundary was crossed (widget should redraw segment bars). */
    public boolean partChanged;
    /** Set when the day finalized (history/streak may have changed). */
    public boolean dayFinalized;
  }

  private TrackerEngine() {}

  // ------------------------------------------------------------------ setup

  /** First-install state: inactive until the next local day boundary, all progress at zero. */
  public static void freshInstall(State s, Plan p, long now, TimeZone tz) {
    s.phase = Phase.WAITING;
    s.active = -1;
    s.dayStart = 0L;
    s.nextMidnight = nextBoundary(p, now, tz);
    s.lastSettleWall = now;
    s.consumed = new long[p.count()];
    Arrays.fill(s.consumed, 0L);
    initSplitState(s, p);
    initHistory(s);
  }

  /** Resizes/reorders the consumed array to match {@code p} (used when the plan changes length). */
  public static void fitState(State s, Plan p) {
    if (s.consumed != null && s.consumed.length == p.count()) return;
    long[] fit = new long[p.count()];
    System.arraycopy(s.consumed, 0, fit, 0, Math.min(s.consumed.length, fit.length));
    s.consumed = fit;
    fitSplitState(s, p);
  }

  /** Initialize split tracking arrays to match the plan. */
  private static void initSplitState(State s, Plan p) {
    int n = p.count();
    s.currentPart = new int[n];
    Arrays.fill(s.currentPart, -1);
    s.partDone = new boolean[n][];
    for (int i = 0; i < n; i++) {
      s.partDone[i] = new boolean[p.partCount[i]];
    }
  }

  private static void fitSplitState(State s, Plan p) {
    int n = p.count();
    if (s.currentPart != null && s.currentPart.length == n) {
      // still resize partDone rows
      for (int i = 0; i < n; i++) {
        int need = p.partCount[i];
        if (i < s.partDone.length && s.partDone[i] != null && s.partDone[i].length == need) continue;
        boolean[] pd = new boolean[need];
        if (i < s.partDone.length && s.partDone[i] != null) {
          System.arraycopy(s.partDone[i], 0, pd, 0, Math.min(s.partDone[i].length, need));
        }
        s.partDone[i] = pd;
      }
      return;
    }
    int[] cp = new int[n];
    Arrays.fill(cp, -1);
    boolean[][] pd = new boolean[n][];
    for (int i = 0; i < n; i++) {
      pd[i] = new boolean[p.partCount[i]];
    }
    s.currentPart = cp;
    s.partDone = pd;
  }

  private static void initHistory(State s) {
    Arrays.fill(s.historyDays, 0L);
    Arrays.fill(s.historyCompleted, (byte) 0);
    s.streak = 0;
    s.lastFinalizedDay = 0L;
  }

  /** The next local day-boundary strictly after {@code now} (00:00 when boundaryMinute == 0). */
  public static long nextBoundary(Plan p, long now, TimeZone tz) {
    Calendar c = boundaryCalendar(now, p, tz);
    if (c.getTimeInMillis() <= now) {
      c.add(Calendar.DAY_OF_YEAR, 1);
    }
    return c.getTimeInMillis();
  }

  /** The local boundary instant that started the current day (≤ now). */
  public static long startOfToday(Plan p, long now, TimeZone tz) {
    Calendar c = boundaryCalendar(now, p, tz);
    if (c.getTimeInMillis() > now) {
      c.add(Calendar.DAY_OF_YEAR, -1);
    }
    return c.getTimeInMillis();
  }

  /** Calendar for the boundary instant on the same local date as {@code now}. */
  private static Calendar boundaryCalendar(long now, Plan p, TimeZone tz) {
    int minute = Math.max(0, Math.min(1439, p.boundaryMinute));
    Calendar c = Calendar.getInstance(tz);
    c.setTimeInMillis(now);
    c.set(Calendar.HOUR_OF_DAY, minute / 60);
    c.set(Calendar.MINUTE, minute % 60);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    return c;
  }

  /** Day-start epoch ms for {@code now} under plan {@code p}. */
  public static long dayKey(Plan p, long now, TimeZone tz) {
    return startOfToday(p, now, tz);
  }

  // -------------------------------------------------------------- main ops

  /**
   * Brings the state up to date for {@code now}.
   *
   * @param boot when true the gap is treated as untracked reboot downtime: it is charged to
   *             the catch-all (capped), the previously active activity keeps its progress and
   *             resumes once the settle completes. Time that falls after a boundary is split
   *             correctly across the old and the new day.
   */
  public static Result settle(State s, Plan p, long now, boolean boot, TimeZone tz) {
    Result r = new Result();
    if (s.nextMidnight <= 0L || s.consumed == null || s.consumed.length != p.count()) {
      freshInstall(s, p, now, tz);
    }
    fitSplitState(s, p);

    int guard = 0;
    int overflow = p.overflowIndex();
    while (guard++ < 48) {
      if (now < s.nextMidnight) {
        if (s.phase == Phase.TRACKING && s.active >= 0 && s.active < p.count()) {
          long gap = now - s.lastSettleWall;
          if (gap <= 0L) {
            // Clock moved backwards (manual change, NTP correction): charge nothing.
            s.lastSettleWall = now;
            return r;
          }
          boolean allowUserLeft = s.dayStart > 0L && s.dayStart < s.lastSettleWall;
          charge(s, p, gap, boot, allowUserLeft, r);
          s.lastSettleWall = now;
        } else {
          // WAITING (first install) or USER_LEFT (locked): nothing accumulates.
          s.lastSettleWall = now;
        }
        return r;
      }
      // now >= nextMidnight → close the old day at exactly the boundary, then loop.
      long mid = s.nextMidnight;
      if (s.phase == Phase.TRACKING && s.active >= 0 && s.active < p.count()) {
        long pre = mid - s.lastSettleWall;
        if (pre > 0L) {
          charge(s, p, pre, boot, false, r);
        }
      }
      finalizeDay(s, p, mid, tz, r);
      startDay(s, p, mid, tz);
      r.visualChanged = true;
      r.dayFinalized = true;
    }
    return r; // pathological clock jump; never loops forever
  }

  /**
   * Finalizes the day ending at {@code boundary}: records completion in history and updates
   * the streak. A day is "completed" when every non-catch-all task has reached its limit.
   */
  private static void finalizeDay(State s, Plan p, long boundary, TimeZone tz, Result r) {
    int overflow = p.overflowIndex();
    boolean completed = true;
    for (int i = 0; i < p.count(); i++) {
      if (i == overflow) continue;
      if (s.consumed[i] < p.limit[i]) {
        completed = false;
        break;
      }
    }
    // Insert this day into the history ring (14 slots), newest first.
    long dayKey = boundary;
    int insertAt = -1;
    for (int k = 0; k < 14; k++) {
      if (s.historyDays[k] == dayKey) {
        insertAt = k;
        break;
      }
    }
    if (insertAt < 0) {
      // shift older entries down, drop the oldest
      System.arraycopy(s.historyDays, 0, s.historyDays, 1, 13);
      System.arraycopy(s.historyCompleted, 0, s.historyCompleted, 1, 13);
      s.historyDays[0] = dayKey;
      s.historyCompleted[0] = completed ? (byte) 1 : 0;
      insertAt = 0;
    } else {
      s.historyCompleted[insertAt] = completed ? (byte) 1 : 0;
    }
    s.lastFinalizedDay = dayKey;
    recomputeStreak(s);
  }

  /** Recomputes the consecutive completed-day streak from the history ring. */
  private static void recomputeStreak(State s) {
    int streak = 0;
    // Walk from newest (slot 0) backwards; a gap breaks the streak.
    for (int k = 0; k < 14; k++) {
      if (s.historyDays[k] <= 0L) break;
      if (s.historyCompleted[k] == 1) {
        streak++;
      } else {
        break; // first non-completed day breaks the consecutive chain
      }
    }
    s.streak = streak;
  }

  /**
   * User tap on an activity icon. Settles first, then applies the selection rules:
   * tapping the active activity is a no-op (never resets), completed activities are locked,
   * anything else becomes active and resumes its previous progress. For split tasks, tapping
   * starts the next incomplete part.
   */
  public static Result select(State s, Plan p, int id, long now, TimeZone tz) {
    Result r = settle(s, p, now, false, tz);
    if (s.phase != Phase.TRACKING) return r;
    if (id < 0 || id >= p.count()) return r;
    if (id == s.active) return r;
    if (s.consumed[id] >= p.limit[id]) return r;
    s.active = id;
    // For split tasks, start/resume the first incomplete part.
    if (p.isSplit(id)) {
      s.currentPart[id] = nextIncompletePart(p, id, s.partDone[id]);
    }
    s.lastSettleWall = now;
    r.visualChanged = true;
    r.partChanged = true;
    return r;
  }

  /** First part index of task {@code i} that is not yet done, or -1 if all done. */
  private static int nextIncompletePart(Plan p, int i, boolean[] done) {
    for (int j = 0; j < p.partCount[i]; j++) {
      if (!done[j]) return j;
    }
    return -1;
  }

  /** True when task {@code i} has at least one incomplete part. */
  public static boolean hasIncompletePart(State s, Plan p, int i) {
    if (!p.isSplit(i)) return false;
    for (int j = 0; j < p.partCount[i]; j++) {
      if (!s.partDone[i][j]) return true;
    }
    return false;
  }

  /** Part index currently running for task {@code i}, or -1. */
  public static int currentPart(State s, int i) {
    if (i < 0 || i >= s.currentPart.length) return -1;
    return s.currentPart[i];
  }

  /** Consumed time on the current part of task {@code i}. */
  public static long currentPartConsumed(State s, Plan p, int i) {
    int cp = currentPart(s, i);
    if (cp < 0) return 0L;
    // consumed[i] is total for the task; subtract completed parts to get current-part progress.
    long done = 0L;
    for (int j = 0; j < cp; j++) {
      done += p.partLimit(i, j);
    }
    return Math.max(0L, s.consumed[i] - done);
  }

  /** Remaining time on the current part of task {@code i}. */
  public static long currentPartRemaining(State s, Plan p, int i) {
    int cp = currentPart(s, i);
    if (cp < 0) return p.limit[i] - s.consumed[i];
    long partLim = p.partLimit(i, cp);
    long used = currentPartConsumed(s, p, i);
    return Math.max(0L, partLim - used);
  }

  /**
   * Reconciliation pass run after the plan or boundary changes (customisation save / restore
   * of shipped defaults). Fixes up the active pointer when the armed task vanished or reached
   * its (possibly shrunken) limit, and ends the day when the catch-all is spent.
   *
   * <p>Does NOT charge any wall time — pair with {@link #settle} (call settle first).
   */
  public static Result reconcile(State s, Plan p, long now, TimeZone tz) {
    Result r = new Result();
    if (s.consumed == null || s.consumed.length != p.count()) {
      fitState(s, p);
      r.visualChanged = true;
    }
    fitSplitState(s, p);
    if (s.phase != Phase.TRACKING) {
      return r;
    }
    if (s.active < -1 || s.active >= p.count()) {
      s.active = -1;
    }
    advanceAcrossLimits(s, p, r);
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
   * the catch-all as "untracked downtime".
   */
  public static boolean looksLikeReboot(State s, long nowWall, long nowElapsed) {
    if (s == null || s.lastSettleElapsed <= 0L) return false;
    // 2s of slack for exotic OEM timers; the monotonic clock never moves backwards otherwise.
    return nowElapsed + 2_000L < s.lastSettleElapsed;
  }

  // -------------------------------------------------------------- read-outs

  public static long remainingOf(State s, Plan p, int i) {
    return Math.max(0L, p.limit[i] - s.consumed[i]);
  }

  public static boolean isComplete(State s, Plan p, int i) {
    return s.consumed[i] >= p.limit[i];
  }

  /** True when task {@code i} is fully done — all parts complete for split tasks. */
  public static boolean isFullyDone(State s, Plan p, int i) {
    if (s.consumed[i] >= p.limit[i]) return true;
    if (!p.isSplit(i)) return false;
    for (boolean d : s.partDone[i]) {
      if (!d) return false;
    }
    return true;
  }

  /** Progress in 1/1000 units, clamped. */
  public static int progressOf(State s, Plan p, int i) {
    long limit = p.limit[i];
    if (limit <= 0L) return 1000;
    double pr = 1000.0 * s.consumed[i] / (double) limit;
    return (int) Math.min(1000L, Math.max(0L, Math.round(pr)));
  }

  /** Part-level progress in 1/1000 units for the current part of task {@code i}. */
  public static int partProgressOf(State s, Plan p, int i) {
    if (!p.isSplit(i)) return progressOf(s, p, i);
    int cp = currentPart(s, i);
    if (cp < 0) return 0;
    long partLim = p.partLimit(i, cp);
    if (partLim <= 0L) return 1000;
    long used = currentPartConsumed(s, p, i);
    double pr = 1000.0 * used / (double) partLim;
    return (int) Math.min(1000L, Math.max(0L, Math.round(pr)));
  }

  /** Number of completed parts for task {@code i}. */
  public static int completedParts(State s, Plan p, int i) {
    if (!p.isSplit(i)) return isComplete(s, p, i) ? 1 : 0;
    int c = 0;
    for (boolean d : s.partDone[i]) if (d) c++;
    return c;
  }

  public static boolean isActive(State s, int i) {
    return s.phase == Phase.TRACKING && s.active == i;
  }

  public static boolean selectable(State s, Plan p, int i) {
    return s.phase == Phase.TRACKING && s.active != i && !isComplete(s, p, i);
  }

  /** True when a split task can be tapped to run its next part. */
  public static class SplitInfo {
    public boolean split;
    public int currentPart;
    public int totalParts;
    public int completedParts;
    public long currentPartRemaining;
  }
  public static SplitInfo splitInfo(State s, Plan p, int i) {
    SplitInfo info = new SplitInfo();
    info.split = p.isSplit(i);
    info.currentPart = currentPart(s, i);
    info.totalParts = p.partCount[i];
    info.completedParts = completedParts(s, p, i);
    info.currentPartRemaining = currentPartRemaining(s, p, i);
    return info;
  }

  // ------------------------------------------- budget editing (24h invariant)

  /** Outcome of a budget move between two tasks. */
  public static final class BudgetEdit {
    /** Null when {@link #ok} is false. */
    public Plan plan;
    public boolean ok;
    /** Human-readable reason when the move was refused (for toasts). */
    public String reason;
    /** Milliseconds actually moved (may be less than requested — capped by donated time). */
    public long appliedMs;

    static BudgetEdit fail(String reason) {
      BudgetEdit e = new BudgetEdit();
      e.ok = false;
      e.reason = reason;
      return e;
    }

    static BudgetEdit done(Plan plan, long applied) {
      BudgetEdit e = new BudgetEdit();
      e.ok = true;
      e.plan = plan;
      e.appliedMs = applied;
      return e;
    }
  }

  /**
   * Moves {@code deltaMs} of budget between two tasks, keeping the total exactly 24 hours.
   *
   * <ul>
   *   <li>deltaMs &gt; 0 — <b>extend</b> task {@code taskIndex} by taking time from
   *       {@code donorIndex}'s <i>whole remaining</i> time (time already spent today can
   *       never be taken back);</li>
   *   <li>deltaMs &lt; 0 — <b>shrink</b> task {@code taskIndex}, handing its whole remaining
   *       back to {@code donorIndex} (shrink is capped by the task's own remaining time).</li>
   * </ul>
   *
   * The moved amount is always clamped to what is actually available; the result is reported
   * in {@link BudgetEdit#appliedMs}. Never creates or destroys time.
   */
  public static BudgetEdit moveBudget(State s, Plan plan, int taskIndex, long deltaMs,
                                      int donorIndex) {
    if (taskIndex < 0 || taskIndex >= plan.count()) {
      return BudgetEdit.fail("No such task");
    }
    if (donorIndex < 0 || donorIndex >= plan.count()) {
      return BudgetEdit.fail("No such donor task");
    }
    if (donorIndex == taskIndex) {
      return BudgetEdit.fail("A task cannot lend to itself — pick another task as the donor");
    }
    if (deltaMs == 0L) {
      return BudgetEdit.fail("Nothing to move");
    }
    if (s.consumed == null || s.consumed.length != plan.count()) {
      fitState(s, plan);
    }
    String[] ids = plan.id.clone();
    String[] names = plan.name.clone();
    String[] icons = plan.icon.clone();
    String[] styles = plan.style.clone();
    long[] limits = plan.limit.clone();
    int[] pc = plan.partCount.clone();
    long[][] pl = new long[plan.count()][];
    for (int i = 0; i < plan.count(); i++) {
      pl[i] = plan.partLimits[i].clone();
    }

    long applied = 0L;
    if (deltaMs > 0L) {
      long donorRemaining = Math.max(0L, limits[donorIndex] - s.consumed[donorIndex]);
      applied = Math.min(deltaMs, donorRemaining);
      if (applied <= 0L) {
        return BudgetEdit.fail("Not enough remaining time left in " + names[donorIndex]
            + " to fund that change");
      }
      limits[taskIndex] += applied;
      limits[donorIndex] -= applied;
      // Rescale the task's last part to absorb the change.
      if (pc[taskIndex] > 0) {
        pl[taskIndex][pc[taskIndex] - 1] += applied;
      }
      if (pc[donorIndex] > 0) {
        pl[donorIndex][pc[donorIndex] - 1] -= applied;
      }
    } else {
      long ownRemaining = Math.max(0L, limits[taskIndex] - s.consumed[taskIndex]);
      applied = Math.min(-deltaMs, ownRemaining);
      if (applied <= 0L) {
        return BudgetEdit.fail("Not enough remaining time left in " + names[taskIndex]
            + " to take away");
      }
      limits[taskIndex] -= applied;
      limits[donorIndex] += applied;
      if (pc[taskIndex] > 0) {
        pl[taskIndex][pc[taskIndex] - 1] -= applied;
      }
      if (pc[donorIndex] > 0) {
        pl[donorIndex][pc[donorIndex] - 1] += applied;
      }
    }
    return BudgetEdit.done(new Plan(ids, names, icons, styles, limits,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId, pc, pl), applied);
  }

  /**
   * Converts an explicit target duration for one task into a budget move.
   * Convenience wrapper around {@link #moveBudget} used by the precise editor.
   */
  public static BudgetEdit setBudget(State s, Plan plan, int taskIndex, long newLimitMs,
                                     int donorIndex) {
    if (taskIndex < 0 || taskIndex >= plan.count()) {
      return BudgetEdit.fail("No such task");
    }
    long delta = newLimitMs - plan.limit[taskIndex];
    return moveBudget(s, plan, taskIndex, delta, donorIndex);
  }

  /**
   * Splits task {@code taskIndex} into {@code partCount} equal parts. The total budget is
   * unchanged — only the subdivision changes. Returns a new plan with the parts set.
   */
  public static BudgetEdit splitTask(State s, Plan plan, int taskIndex, int partCount) {
    if (taskIndex < 0 || taskIndex >= plan.count()) {
      return BudgetEdit.fail("No such task");
    }
    if (partCount < 1) {
      return BudgetEdit.fail("A task needs at least one part");
    }
    if (partCount > 24) {
      return BudgetEdit.fail("At most 24 parts per task");
    }
    long limit = plan.limit[taskIndex];
    long base = limit / partCount;
    long rem = limit % partCount;
    long[] parts = new long[partCount];
    for (int j = 0; j < partCount; j++) {
      parts[j] = base + (j < rem ? 1 : 0);
    }
    int[] pc = plan.partCount.clone();
    pc[taskIndex] = partCount;
    long[][] pl = new long[plan.count()][];
    for (int i = 0; i < plan.count(); i++) {
      pl[i] = plan.partLimits[i].clone();
    }
    pl[taskIndex] = parts;
    return BudgetEdit.done(new Plan(plan.id, plan.name, plan.icon, plan.style, plan.limit,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId, pc, pl), limit);
  }

  /**
   * Splits task {@code taskIndex} into custom part durations given by {@code parts}.
   * The parts array must sum to exactly the task's limit. Each part can have a different
   * duration (e.g. Eat 30m -> 5m + 10m + 15m).
   */
  public static BudgetEdit splitTaskCustom(State s, Plan plan, int taskIndex, long[] parts) {
    if (taskIndex < 0 || taskIndex >= plan.count()) {
      return BudgetEdit.fail("No such task");
    }
    if (parts == null || parts.length < 1) {
      return BudgetEdit.fail("A task needs at least one part");
    }
    if (parts.length > 24) {
      return BudgetEdit.fail("At most 24 parts per task");
    }
    long limit = plan.limit[taskIndex];
    long total = 0L;
    for (long p : parts) {
      if (p <= 0L) {
        return BudgetEdit.fail("Each part must be at least 1 minute");
      }
      total += p;
    }
    if (total != limit) {
      return BudgetEdit.fail("Parts must sum to exactly the task's budget ("
          + Fmt.hm(limit) + "), got " + Fmt.hm(total));
    }
    int[] pc = plan.partCount.clone();
    pc[taskIndex] = parts.length;
    long[][] pl = new long[plan.count()][];
    for (int i = 0; i < plan.count(); i++) {
      pl[i] = plan.partLimits[i].clone();
    }
    pl[taskIndex] = parts.clone();
    return BudgetEdit.done(new Plan(plan.id, plan.name, plan.icon, plan.style, plan.limit,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId, pc, pl), limit);
  }

  /**
   * Removes task {@code index} from the plan. The deleted task's <b>entire</b> budget is
   * donated to the catch-all (overflow) task, so the day stays exactly 24 hours. Time already
   * consumed by the deleted task disappears from the statistics; the deletion is refused for
   * the catch-all task itself and for the last remaining task.
   */
  public static BudgetEdit deleteTask(State s, Plan plan, int index) {
    if (index < 0 || index >= plan.count()) {
      return BudgetEdit.fail("No such task");
    }
    int overflow = plan.overflowIndex();
    if (index == overflow) {
      return BudgetEdit.fail("The \"" + plan.name[overflow]
          + "\" catch-all is required (it absorbs overflow) and cannot be deleted — rename it instead");
    }
    if (plan.count() <= Plan.MIN_TASKS) {
      return BudgetEdit.fail("At least " + Plan.MIN_TASKS + " tasks are required");
    }
    int n = plan.count();
    String[] ids = new String[n - 1];
    String[] names = new String[n - 1];
    String[] icons = new String[n - 1];
    String[] styles = new String[n - 1];
    long[] limits = new long[n - 1];
    int[] pc = new int[n - 1];
    long[][] pl = new long[n - 1][];
    int write = 0;
    for (int i = 0; i < n; i++) {
      if (i == index) continue;
      ids[write] = plan.id[i];
      names[write] = plan.name[i];
      icons[write] = plan.icon[i];
      styles[write] = plan.style[i];
      limits[write] = plan.limit[i] + (i == overflow ? plan.limit[index] : 0L);
      pc[write] = plan.partCount[i];
      pl[write] = plan.partLimits[i].clone();
      write++;
    }
    return BudgetEdit.done(new Plan(ids, names, icons, styles, limits,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId, pc, pl), plan.limit[index]);
  }

  /**
   * Adds a new task funded by donating {@code budgetMs} from {@code donorIndex}.
   * The 24 h total is preserved exactly; the donor's remaining time caps the request.
   */
  public static BudgetEdit addTask(State s, Plan plan, String taskId, String name, String icon,
                                   String style, long budgetMs, int donorIndex) {
    if (plan.count() >= Plan.MAX_TASKS) {
      return BudgetEdit.fail("At most " + Plan.MAX_TASKS + " tasks are supported");
    }
    if (budgetMs < Plan.MIN_TASK_MS) {
      return BudgetEdit.fail("A task needs at least " + (Plan.MIN_TASK_MS / 60_000L) + " minutes");
    }
    if (donorIndex < 0 || donorIndex >= plan.count()) {
      return BudgetEdit.fail("No such donor task");
    }
    if (taskId == null || taskId.trim().isEmpty()) {
      return BudgetEdit.fail("Task id must not be empty");
    }
    if (name == null || name.trim().isEmpty()) {
      return BudgetEdit.fail("Task name must not be empty");
    }
    if (plan.indexOf(taskId.trim()) >= 0) {
      return BudgetEdit.fail("A task with that id already exists");
    }
    if (s.consumed == null || s.consumed.length != plan.count()) {
      fitState(s, plan);
    }
    long donorRemaining = Math.max(0L, plan.limit[donorIndex] - s.consumed[donorIndex]);
    long applied = Math.min(budgetMs, donorRemaining);
    if (applied < Plan.MIN_TASK_MS) {
      return BudgetEdit.fail("Not enough remaining time left in " + plan.name[donorIndex]
          + " to add a task");
    }
    int n = plan.count();
    String[] ids = new String[n + 1], names = new String[n + 1],
        icons = new String[n + 1], styles = new String[n + 1];
    long[] limits = new long[n + 1];
    int[] pc = new int[n + 1];
    long[][] pl = new long[n + 1][];
    System.arraycopy(plan.id, 0, ids, 0, n);
    System.arraycopy(plan.name, 0, names, 0, n);
    System.arraycopy(plan.icon, 0, icons, 0, n);
    System.arraycopy(plan.style, 0, styles, 0, n);
    System.arraycopy(plan.limit, 0, limits, 0, n);
    System.arraycopy(plan.partCount, 0, pc, 0, n);
    System.arraycopy(plan.partLimits, 0, pl, 0, n);
    ids[n] = taskId.trim();
    names[n] = name.trim();
    icons[n] = icon;
    styles[n] = style;
    limits[n] = applied;
    pc[n] = 1;
    pl[n] = new long[]{applied};
    limits[donorIndex] -= applied;
    if (pc[donorIndex] > 0) {
      pl[donorIndex][pc[donorIndex] - 1] -= applied;
    }
    return BudgetEdit.done(new Plan(ids, names, icons, styles, limits,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId, pc, pl), applied);
  }

  // ------------------------------------------- recovery from USER_LEFT

  /**
   * Outcome of a recovery attempt from USER_LEFT.
   */
  public static final class RecoveryResult {
    public boolean ok;
    /** Human-readable reason when refused. */
    public String reason;
    /** Milliseconds moved from donor to the recovered task. */
    public long appliedMs;
    /** True when USER_LEFT was cleared and tracking resumed. */
    public boolean recovered;
  }

  /**
   * Attempts to recover from USER_LEFT by moving {@code moveMs} from {@code donorIndex} to
   * {@code taskIndex} (the task that caused USER_LEFT).
   *
   * <p>The longer it has been since USER_LEFT was entered, the more remaining budget the
   * catch-all ("Other") must hold before the lock can be lifted — this keeps the 24 h total
   * exact: time that passed while the day was locked cannot be reclaimed, so "Other" must
   * have enough buffer to absorb it.
   *
   * @param now current wall-clock time
   * @param userLeftSince epoch ms when USER_LEFT was entered (= nextMidnight of the locked day,
   *                      or the day boundary if unknown)
   * @return result with {@link #recovered} true when the day was unlocked and tracking resumed.
   */
  public static RecoveryResult recoverFromUserLeft(State s, Plan p, int taskIndex,
                                                   int donorIndex, long moveMs, long now,
                                                   long userLeftSince) {
    RecoveryResult res = new RecoveryResult();
    if (s.phase != Phase.USER_LEFT) {
      res.ok = false;
      res.reason = "Not in User Left — nothing to recover";
      return res;
    }
    if (taskIndex < 0 || taskIndex >= p.count()) {
      res.ok = false;
      res.reason = "No such task";
      return res;
    }
    int overflow = p.overflowIndex();
    if (donorIndex < 0 || donorIndex >= p.count()) {
      res.ok = false;
      res.reason = "No such donor task";
      return res;
    }
    if (donorIndex == taskIndex) {
      res.ok = false;
      res.reason = "A task cannot lend to itself";
      return res;
    }
    if (moveMs <= 0L) {
      res.ok = false;
      res.reason = "Nothing to move";
      return res;
    }
    if (s.consumed == null || s.consumed.length != p.count()) {
      fitState(s, p);
    }

    // How long has the day been locked? More time locked → Other must hold more buffer.
    long lockedMs = Math.max(0L, now - userLeftSince);
    // Required Other buffer = locked time (rounded up to the minute) + a small grace.
    long requiredOtherBuffer = (lockedMs / 60_000L + 1L) * 60_000L;
    long otherRemaining = Math.max(0L, p.limit[overflow] - s.consumed[overflow]);
    if (otherRemaining < requiredOtherBuffer) {
      res.ok = false;
      res.reason = "Other needs at least "
          + Fmt.hm(requiredOtherBuffer) + " remaining to unlock ("
          + Fmt.hm(lockedMs) + " has passed while locked)";
      return res;
    }

    // Donor can only give its whole remaining time.
    long donorRemaining = Math.max(0L, p.limit[donorIndex] - s.consumed[donorIndex]);
    long applied = Math.min(moveMs, donorRemaining);
    if (applied <= 0L) {
      res.ok = false;
      res.reason = "Not enough remaining time in " + p.name[donorIndex];
      return res;
    }

    // Apply the move: taskIndex gets more budget, donor gives it up.
    String[] ids = p.id.clone();
    String[] names = p.name.clone();
    String[] icons = p.icon.clone();
    String[] styles = p.style.clone();
    long[] limits = p.limit.clone();
    int[] pc = p.partCount.clone();
    long[][] pl = new long[p.count()][];
    for (int i = 0; i < p.count(); i++) {
      pl[i] = p.partLimits[i].clone();
    }
    limits[taskIndex] += applied;
    limits[donorIndex] -= applied;
    if (pc[taskIndex] > 0) pl[taskIndex][pc[taskIndex] - 1] += applied;
    if (pc[donorIndex] > 0) pl[donorIndex][pc[donorIndex] - 1] -= applied;
    Plan newPlan = new Plan(ids, names, icons, styles, limits,
        p.boundaryMinute, p.overflowId, p.autoStartId, pc, pl);

    // Recompute consumed for the task under the new plan (consumed cannot exceed new limit).
    long[] newConsumed = s.consumed.clone();
    newConsumed[taskIndex] = Math.min(newConsumed[taskIndex], limits[taskIndex]);
    newConsumed[donorIndex] = Math.min(newConsumed[donorIndex], limits[donorIndex]);

    // Unlock: the recovered task becomes active and tracking resumes.
    s.phase = Phase.TRACKING;
    s.active = taskIndex;
    s.consumed = newConsumed;
    s.lastSettleWall = now;
    res.ok = true;
    res.appliedMs = applied;
    res.recovered = true;
    res.reason = "Recovered — " + p.name[taskIndex] + " is running again";
    return res;
  }

  // -------------------------------------------------------------- internals

  private static void startDay(State s, Plan p, long boundary, TimeZone tz) {
    fitState(s, p);
    Arrays.fill(s.consumed, 0L);
    s.phase = Phase.TRACKING;
    s.active = p.autoStartIndex(); // every new day starts with the auto-start task (Sleep by default)
    s.dayStart = boundary;
    s.lastSettleWall = boundary;   // accrual starts at the boundary even when noticed late
    s.nextMidnight = nextBoundary(p, boundary, tz);
    initSplitState(s, p);
  }

  /** If the armed task vanished or is complete, roll forward to the catch-all (or end the day). */
  private static void advanceAcrossLimits(State s, Plan p, Result r) {
    int n = p.count();
    int overflow = p.overflowIndex();
    if (s.active < 0 || s.active >= n) {
      s.active = overflow;
    }
    int guard = 0;
    while (guard++ < 2) { // active == overflow is terminal here
      int a = s.active;
      if (s.consumed[a] < p.limit[a]) {
        return; // still runnable
      }
      if (a == overflow) {
        // Catch-all spent: the day is over.
        s.phase = Phase.USER_LEFT;
        s.active = -1;
        r.visualChanged = true;
        return;
      }
      // Armed task is spent after the plan change: the catch-all resumes from its own
      // previous progress.
      s.active = overflow;
      r.visualChanged = true;
      if (s.consumed[overflow] >= p.limit[overflow]) {
        s.phase = Phase.USER_LEFT;
        s.active = -1;
        r.visualChanged = true;
        return;
      }
      return;
    }
  }

  /**
   * Charges {@code elapsed} milliseconds of real time. Normal tracking cascades through the
   * active activity into the catch-all; reboot downtime goes straight to the catch-all and
   * leaves the active activity untouched. For split tasks, when the current part fills, the
   * task stops and the catch-all takes over.
   */
  private static void charge(State s, Plan p, long elapsed, boolean boot, boolean allowUserLeft,
                             Result r) {
    int overflow = p.overflowIndex();
    if (boot) {
      // Restart downtime is untracked: it belongs to the catch-all. The previously active
      // activity preserves its progress and resumes after recovery.
      long rem = Math.max(0L, p.limit[overflow] - s.consumed[overflow]);
      long take = Math.min(elapsed, rem);
      if (take > 0L) {
        s.consumed[overflow] += take;
      }
      if (s.consumed[overflow] >= p.limit[overflow] && allowUserLeft
          && s.phase == Phase.TRACKING) {
        // Catch-all reached its limit during downtime: the day ends here.
        s.phase = Phase.USER_LEFT;
        s.active = -1;
        r.visualChanged = true;
      }
      return;
    }

    int a = s.active;
    long rem = Math.max(0L, p.limit[a] - s.consumed[a]);
    // A split task's active timer ends at the current part boundary, not the full task
    // budget. Cap this interval there so any late-settle overrun is transferred to Other.
    if (p.isSplit(a) && s.currentPart[a] >= 0) {
      rem = Math.min(rem, currentPartRemaining(s, p, a));
    }
    long take = Math.min(elapsed, rem);
    if (take > 0L) {
      s.consumed[a] += take;
    }

    // Split-part boundary: when the current part of a split task fills, stop the task
    // and hand over to the catch-all.
    if (p.isSplit(a) && s.currentPart[a] >= 0) {
      int cp = s.currentPart[a];
      long partUsed = currentPartConsumed(s, p, a);
      if (partUsed >= p.partLimit(a, cp) && !s.partDone[a][cp]) {
        s.partDone[a][cp] = true;
        s.currentPart[a] = -1; // stop the task
        s.active = overflow;
        r.visualChanged = true;
        r.partChanged = true;
        long remO = Math.max(0L, p.limit[overflow] - s.consumed[overflow]);
        long takeO = Math.min(Math.max(0L, elapsed - take), remO);
        if (takeO > 0L) {
          s.consumed[overflow] += takeO;
        }
        if (s.consumed[overflow] >= p.limit[overflow]) {
          s.phase = Phase.USER_LEFT;
          s.active = -1;
          r.visualChanged = true;
        }
        return;
      }
    }

    if (s.consumed[a] < p.limit[a]) {
      return; // still running
    }
    if (a == overflow) {
      // Catch-all reached its limit: the day is over, everything locks until the boundary.
      s.phase = Phase.USER_LEFT;
      s.active = -1;
      r.visualChanged = true;
      return;
    }
    // The main activity reached its limit mid-gap: the catch-all automatically resumes
    // from its own previous progress and absorbs any remainder.
    s.active = overflow;
    r.visualChanged = true;
    long remO = Math.max(0L, p.limit[overflow] - s.consumed[overflow]);
    long left = elapsed - take;
    long takeO = Math.min(left, remO);
    if (takeO > 0L) {
      s.consumed[overflow] += takeO;
    }
    if (s.consumed[overflow] >= p.limit[overflow]) {
      s.phase = Phase.USER_LEFT;
      s.active = -1;
      r.visualChanged = true;
    }
  }
}
