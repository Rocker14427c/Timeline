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
  }

  /** Outcome of an operation, used to decide whether the widget needs a repaint. */
  public static final class Result {
    public boolean visualChanged;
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
  }

  /** Resizes/reorders the consumed array to match {@code p} (used when the plan changes length). */
  public static void fitState(State s, Plan p) {
    if (s.consumed != null && s.consumed.length == p.count()) return;
    long[] fit = new long[p.count()];
    System.arraycopy(s.consumed, 0, fit, 0, Math.min(s.consumed.length, fit.length));
    s.consumed = fit;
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
          // USER_LEFT may only be entered from downtime that happens inside a day that was
          // already running *before* the gap began. If the day was itself (re)started by this
          // settle (reboot across a boundary) the new day must start with Sleep regardless.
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
      startDay(s, p, mid, tz);
      r.visualChanged = true;
    }
    return r; // pathological clock jump; never loops forever
  }

  /**
   * User tap on an activity icon. Settles first, then applies the selection rules:
   * tapping the active activity is a no-op (never resets), completed activities are locked,
   * anything else becomes active and resumes its previous progress.
   */
  public static Result select(State s, Plan p, int id, long now, TimeZone tz) {
    Result r = settle(s, p, now, false, tz);
    if (s.phase != Phase.TRACKING) return r;
    if (id < 0 || id >= p.count()) return r;
    if (id == s.active) return r;
    if (s.consumed[id] >= p.limit[id]) return r;
    s.active = id;
    s.lastSettleWall = now;
    r.visualChanged = true;
    return r;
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

  /** Progress in 1/1000 units, clamped. */
  public static int progressOf(State s, Plan p, int i) {
    long limit = p.limit[i];
    if (limit <= 0L) return 1000;
    double pr = 1000.0 * s.consumed[i] / (double) limit;
    return (int) Math.min(1000L, Math.max(0L, Math.round(pr)));
  }

  public static boolean isActive(State s, int i) {
    return s.phase == Phase.TRACKING && s.active == i;
  }

  public static boolean selectable(State s, Plan p, int i) {
    return s.phase == Phase.TRACKING && s.active != i && !isComplete(s, p, i);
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
    } else {
      long ownRemaining = Math.max(0L, limits[taskIndex] - s.consumed[taskIndex]);
      applied = Math.min(-deltaMs, ownRemaining);
      if (applied <= 0L) {
        return BudgetEdit.fail("Not enough remaining time left in " + names[taskIndex]
            + " to take away");
      }
      limits[taskIndex] -= applied;
      limits[donorIndex] += applied;
    }
    return BudgetEdit.done(new Plan(ids, names, icons, styles, limits,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId), applied);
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
    int write = 0;
    for (int i = 0; i < n; i++) {
      if (i == index) continue;
      ids[write] = plan.id[i];
      names[write] = plan.name[i];
      icons[write] = plan.icon[i];
      styles[write] = plan.style[i];
      // The deleted task's ENTIRE budget is donated to the catch-all → day stays 24h.
      limits[write] = plan.limit[i] + (i == overflow ? plan.limit[index] : 0L);
      write++;
    }
    return BudgetEdit.done(new Plan(ids, names, icons, styles, limits,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId), plan.limit[index]);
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
    System.arraycopy(plan.id, 0, ids, 0, n);
    System.arraycopy(plan.name, 0, names, 0, n);
    System.arraycopy(plan.icon, 0, icons, 0, n);
    System.arraycopy(plan.style, 0, styles, 0, n);
    System.arraycopy(plan.limit, 0, limits, 0, n);
    ids[n] = taskId.trim();
    names[n] = name.trim();
    icons[n] = icon;
    styles[n] = style;
    limits[n] = applied;
    limits[donorIndex] -= applied;
    return BudgetEdit.done(new Plan(ids, names, icons, styles, limits,
        plan.boundaryMinute, plan.overflowId, plan.autoStartId), applied);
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
   * leaves the active activity untouched.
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
    long take = Math.min(elapsed, rem);
    if (take > 0L) {
      s.consumed[a] += take;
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
