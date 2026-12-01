package com.timeline24.tracker.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Timestamp-based, Android-free schedule and tracking model.
 *
 * <p>The original v1.2 schedule is deliberately encoded here as a permanent preset. The
 * default interaction contract is unchanged: the day waits for local midnight, Sleep starts
 * first, users can switch between unfinished tasks without losing their elapsed time, and a
 * task that reaches its allocation falls through to Other. All allocation edits are atomic
 * and preserve a 1,440-minute budget (including elapsed time retired by task deletion).
 */
public final class RoutineEngine {
  public static final long MINUTE_MS = 60_000L;
  public static final long HOUR_MS = 60L * MINUTE_MS;
  public static final int DAY_MINUTES = 1_440;
  public static final String OTHER_ID = "other";
  public static final String SLEEP_ID = "sleep";
  public static final int ICON_WALK = 0;
  public static final int ICON_STUDY = 1;
  public static final int ICON_EAT = 2;
  public static final int ICON_SLEEP = 3;
  public static final int ICON_OTHER = 4;
  public static final int MAX_TASKS = 16;
  public static final int MAX_SPLIT_PARTS = 12;

  public enum Phase { WAITING, TRACKING, USER_LEFT, COMPLETED }

  public static final class Task {
    public String id;
    public String name;
    /** Selects one of the original five widget icon/color families. */
    public int icon;
    public int durationMinutes;
    /** Active minutes per part. A one-element array means the task is not split. */
    public int[] partsMinutes = new int[] { 1 };
    /** Other-time interval between split parts when automatic transitions are enabled. */
    public int intervalMinutes;
    public boolean automaticTransitions;

    public Task(String id, String name, int icon, int durationMinutes) {
      this.id = id;
      this.name = name;
      this.icon = icon;
      this.durationMinutes = durationMinutes;
      this.partsMinutes = new int[] { Math.max(1, durationMinutes) };
    }

    public Task copy() {
      Task t = new Task(id, name, icon, durationMinutes);
      t.partsMinutes = partsMinutes == null ? new int[] { Math.max(1, durationMinutes) }
          : partsMinutes.clone();
      t.intervalMinutes = intervalMinutes;
      t.automaticTransitions = automaticTransitions;
      return t;
    }

    public boolean isSplit() {
      return partsMinutes != null && partsMinutes.length > 1;
    }
  }

  public static final class Schedule {
    public final ArrayList<Task> tasks = new ArrayList<Task>();
    public String otherId = OTHER_ID;
    public Task find(String id) {
      if (id == null) return null;
      for (Task task : tasks) if (id.equals(task.id)) return task;
      return null;
    }

    public int indexOf(String id) {
      if (id == null) return -1;
      for (int i = 0; i < tasks.size(); i++) if (id.equals(tasks.get(i).id)) return i;
      return -1;
    }

    public Task other() { return find(otherId); }

    public int totalMinutes() {
      int total = 0;
      for (Task task : tasks) total += task.durationMinutes;
      return total;
    }

    public Schedule copy() {
      Schedule s = new Schedule();
      s.otherId = otherId;
      for (Task task : tasks) s.tasks.add(task.copy());
      return s;
    }
  }

  /** A day-start snapshot, kept even if its task is later renamed or deleted. */
  public static final class DayTask {
    public String id;
    public String name;
    public int icon;
    public int plannedMinutes;
    public long actualMs;
    public boolean interrupted;

    public DayTask copy() {
      DayTask t = new DayTask();
      t.id = id; t.name = name; t.icon = icon; t.plannedMinutes = plannedMinutes;
      t.actualMs = actualMs; t.interrupted = interrupted;
      return t;
    }
  }

  public static final class DailyRecord {
    public long dayStart;
    public int completionPercent;
    public int recoveryMinutes;
    public boolean qualifying;
    public boolean userLeft;
    public boolean finalized;
    /** Segment log for the day; empty for days recorded before v1.4 (see totalsOnly). */
    public final ArrayList<Segments.Segment> segments = new ArrayList<Segments.Segment>();
    /** True when the record carries totals only (recorded before the segment log existed). */
    public boolean totalsOnly = false;
    public final ArrayList<DayTask> tasks = new ArrayList<DayTask>();
    public final ArrayList<String> adjustments = new ArrayList<String>();

    public DailyRecord copy() {
      DailyRecord r = new DailyRecord();
      r.dayStart = dayStart; r.completionPercent = completionPercent;
      r.recoveryMinutes = recoveryMinutes; r.qualifying = qualifying; r.userLeft = userLeft;
      r.finalized = finalized;
      for (Segments.Segment segment : segments) r.segments.add(segment.copy());
      r.totalsOnly = totalsOnly;
      for (DayTask t : tasks) r.tasks.add(t.copy());
      r.adjustments.addAll(adjustments);
      return r;
    }
  }

  public static final class Preset {
    public String name;
    public Schedule schedule;

    public Preset copy() {
      Preset p = new Preset(); p.name = name; p.schedule = schedule.copy(); return p;
    }
  }

  public static final class State {
    public Phase phase = Phase.WAITING;
    public String activeId;
    public long dayStart;
    public long nextMidnight;
    public long lastSettleWall;
    public long lastSettleElapsed;
    public long completedAt;
    public final LinkedHashMap<String, Long> consumedMs = new LinkedHashMap<String, Long>();
    public final LinkedHashMap<String, Integer> splitPartIndex = new LinkedHashMap<String, Integer>();
    /** Non-null only while Other is the timed break between two parts. */
    public String splitResumeTaskId;
    public int splitResumePart = -1;
    public long splitBreakRemainingMs;
    public long splitBreakElapsedMs;
    public final LinkedHashMap<String, Long> splitBreaksConsumedMs =
        new LinkedHashMap<String, Long>();
    /** Segment log for the in-flight day (source of truth for timeline/history). */
    public final ArrayList<Segments.Segment> segments = new ArrayList<Segments.Segment>();
    /** True when this day began before the segment log existed (totals-only history). */
    public boolean segmentsLost = false;
    public String lastInterruptedTaskId;
    public long lastInterruptedRemainingMs;
    public boolean unresolvedUserLeft;
    public boolean dayFinalized;
    public int recoveredMinutes;
    public final ArrayList<DayTask> dayTasks = new ArrayList<DayTask>();
    public final ArrayList<String> adjustments = new ArrayList<String>();

    public long consumed(String id) {
      Long value = consumedMs.get(id);
      return value == null ? 0L : Math.max(0L, value.longValue());
    }

    public void setConsumed(String id, long value) {
      if (id != null) consumedMs.put(id, Math.max(0L, value));
    }

    public State copy() {
      State s = new State();
      for (Segments.Segment segment : segments) s.segments.add(segment.copy());
      s.segmentsLost = segmentsLost;
      s.phase = phase; s.activeId = activeId; s.dayStart = dayStart;
      s.nextMidnight = nextMidnight; s.lastSettleWall = lastSettleWall;
      s.lastSettleElapsed = lastSettleElapsed; s.completedAt = completedAt;
      s.consumedMs.putAll(consumedMs); s.splitPartIndex.putAll(splitPartIndex);
      s.splitResumeTaskId = splitResumeTaskId; s.splitResumePart = splitResumePart;
      s.splitBreakRemainingMs = splitBreakRemainingMs; s.splitBreakElapsedMs = splitBreakElapsedMs;
      s.splitBreaksConsumedMs.putAll(splitBreaksConsumedMs);
      s.lastInterruptedTaskId = lastInterruptedTaskId;
      s.lastInterruptedRemainingMs = lastInterruptedRemainingMs;
      s.unresolvedUserLeft = unresolvedUserLeft; s.dayFinalized = dayFinalized;
      s.recoveredMinutes = recoveredMinutes;
      for (DayTask t : dayTasks) s.dayTasks.add(t.copy());
      s.adjustments.addAll(adjustments);
      return s;
    }
  }

  /** Install-wide settings that change engine semantics. */
  public static final class Settings {
    public static final String MODE_STRICT = "strict";
    public static final String MODE_FLEXIBLE = "flexible";
    /** STRICT = budgets enforced with User Left; FLEXIBLE = budgets are optional targets. */
    public String dayMode = MODE_STRICT;
    /** Local minute of the day the 24h cycle starts at (0 = 00:00). */
    public int dayStartMinutes = 0;
    /** Task started first each day; null/absent falls back to SLEEP_ID then first position. */
    public String firstTaskId = SLEEP_ID;
    /** Fallback task for exhausted budgets and downtime; null uses schedule.otherId. */
    public String fallbackTaskId = null;
    /** Days of history to keep (0 = keep forever, hard-capped at 3660 days). */
    public int retentionDays = 90;
    public Settings copy() {
      Settings out = new Settings();
      out.dayMode = dayMode; out.dayStartMinutes = dayStartMinutes;
      out.firstTaskId = firstTaskId; out.fallbackTaskId = fallbackTaskId;
      out.retentionDays = retentionDays;
      return out;
    }
    public boolean isFlexible() { return MODE_FLEXIBLE.equals(dayMode); }
  }

  public static final class Data {
    public Schedule schedule = defaultSchedule();
    public State state = new State();
    public Settings settings = new Settings();
    /** Recent local days, oldest first (capped by {@code settings.retentionDays}). The current day is updated in place. */
    public final ArrayList<DailyRecord> history = new ArrayList<DailyRecord>();
    public final ArrayList<Preset> presets = new ArrayList<Preset>();
    /** Elapsed allocation retained in today's history after a task is deleted. */
    public int retiredMinutes;

    public Data copy() {
      Data d = new Data(); d.schedule = schedule.copy(); d.state = state.copy();
      d.settings = settings.copy();
      d.retiredMinutes = retiredMinutes;
      for (DailyRecord r : history) d.history.add(r.copy());
      for (Preset p : presets) d.presets.add(p.copy());
      return d;
    }
  }

  public static final class Result {
    public boolean visualChanged;
    public boolean stateChanged;
  }

  public static final class Operation {
    public final boolean ok;
    public final String message;
    private Operation(boolean ok, String message) { this.ok = ok; this.message = message; }
    public static Operation ok(String message) { return new Operation(true, message); }
    public static Operation error(String message) { return new Operation(false, message); }
  }

  private RoutineEngine() {}

  /** Immutable v1.2 defaults: Walk 30m, Study 15h, Eat 30m, Sleep 6h, Other 2h. */
  public static Schedule defaultSchedule() {
    Schedule s = new Schedule();
    s.tasks.add(new Task("walk", "Walk", ICON_WALK, 30));
    s.tasks.add(new Task("study", "Study", ICON_STUDY, 15 * 60));
    s.tasks.add(new Task("eat", "Eat", ICON_EAT, 30));
    s.tasks.add(new Task("sleep", "Sleep", ICON_SLEEP, 6 * 60));
    s.tasks.add(new Task(OTHER_ID, "Other", ICON_OTHER, 2 * 60));
    s.otherId = OTHER_ID;
    return s;
  }

  public static Data freshData(long now, TimeZone tz) {
    Data d = new Data();
    freshInstall(d, now, tz);
    return d;
  }

  /**
   * A fresh install starts tracking immediately: the current local day is opened at its
   * boundary and the elapsed part of the partial first day is charged to the fallback
   * activity through the reboot-downtime rule (clamped, and never allowed to lock the
   * user out). See docs/IMPROVEMENT_PLAN.md §5 for the design note.
   */
  public static void freshInstall(Data d, long now, TimeZone tz) {
    d.state = new State();
    d.retiredMinutes = 0;
    long dayStart = startOfDay(now, tz, d.settings.dayStartMinutes);
    startDay(d, dayStart, tz);
    long downtime = Math.max(0L, now - dayStart);
    if (downtime > 0L) {
      Result downtimeResult = new Result();
      // Boundary-style charge: clamped by the fallback budget, never enters User Left.
      charge(d, downtime, true, false, downtimeResult, dayStart);
    }
    d.state.lastSettleWall = now;
    d.state.lastSettleElapsed = 0L;
    updateTodayRecord(d, tz);
  }

  /** Local wall-clock boundary of the day containing {@code now} (00:00 unless configured). */
  public static long startOfDay(long now, TimeZone tz, int dayStartMinutes) {
    int minutes = clampDayStartMinutes(dayStartMinutes);
    Calendar c = Calendar.getInstance(tz);
    c.setTimeInMillis(now);
    c.set(Calendar.HOUR_OF_DAY, minutes / 60);
    c.set(Calendar.MINUTE, minutes % 60);
    c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
    if (c.getTimeInMillis() > now) c.add(Calendar.DAY_OF_YEAR, -1);
    return c.getTimeInMillis();
  }

  /** Next local wall-clock boundary after {@code now} (00:00 unless configured). */
  public static long nextBoundary(long now, TimeZone tz, int dayStartMinutes) {
    int minutes = clampDayStartMinutes(dayStartMinutes);
    Calendar c = Calendar.getInstance(tz);
    c.setTimeInMillis(now);
    c.set(Calendar.HOUR_OF_DAY, minutes / 60);
    c.set(Calendar.MINUTE, minutes % 60);
    c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
    if (c.getTimeInMillis() <= now) c.add(Calendar.DAY_OF_YEAR, 1);
    return c.getTimeInMillis();
  }

  private static int clampDayStartMinutes(int dayStartMinutes) {
    if (dayStartMinutes < 0) return 0;
    if (dayStartMinutes >= 24 * 60) return 24 * 60 - 1;
    return dayStartMinutes;
  }

  public static long nextMidnight(long now, TimeZone tz) {
    return nextBoundary(now, tz, 0);
  }

  public static long startOfToday(long now, TimeZone tz) {
    return startOfDay(now, tz, 0);
  }

  /** The configured fallback id, validated against the schedule (first task if missing). */
  static String resolveFallbackId(Data d) {
    if (d == null || d.schedule == null) return null;
    if (d.settings != null && d.settings.fallbackTaskId != null
        && d.schedule.find(d.settings.fallbackTaskId) != null) {
      return d.settings.fallbackTaskId;
    }
    if (d.schedule.otherId != null && d.schedule.find(d.schedule.otherId) != null) {
      return d.schedule.otherId;
    }
    return d.schedule.tasks.isEmpty() ? null : d.schedule.tasks.get(0).id;
  }

  /** The configured first-task id, validated (Sleep by default), then any incomplete task. */
  static String resolveFirstTaskId(Data d) {
    if (d == null || d.schedule == null) return null;
    String configured = d.settings == null ? null : d.settings.firstTaskId;
    if (configured != null && d.schedule.find(configured) != null) return configured;
    if (d.schedule.find(SLEEP_ID) != null) return SLEEP_ID;
    return d.schedule.tasks.isEmpty() ? null : d.schedule.tasks.get(0).id;
  }

  private static boolean flexible(Data d) {
    return d != null && d.settings != null && d.settings.isFlexible();
  }

  /** Configured fallback task (Other by default), validated and order-corrected. */
  private static Task fallbackTask(Data d) {
    String id = resolveFallbackId(d);
    return id == null ? null : d.schedule.find(id);
  }

  private static void appendSegment(Data d, String activityId, long start, long end, int kind) {
    Segments.append(d.state.segments, activityId, start, end, kind);
  }

  public static boolean looksLikeReboot(State s, long nowWall, long nowElapsed) {
    if (s == null || s.lastSettleElapsed <= 0L || s.lastSettleWall <= 0L) return false;
    // Only an elapsed-realtime reset is a reboot. A wall-clock jump is honestly tracked.
    return nowElapsed + 2_000L < s.lastSettleElapsed;
  }

  /** Settle from actual timestamps; no tick counter is used for time accounting. */
  public static Result settle(Data d, long now, long elapsed, boolean boot, TimeZone tz) {
    Result r = new Result();
    if (d == null || d.schedule == null || d.state == null) return r;
    State s = d.state;
    int ds = d.settings == null ? 0 : d.settings.dayStartMinutes;
    if (s.nextMidnight <= 0L) s.nextMidnight = nextBoundary(now, tz, ds);
    int guard = 0;
    while (now >= s.nextMidnight && guard++ < 48) {
      long midnight = s.nextMidnight;
      if (midnight > s.lastSettleWall) {
        if (s.phase == Phase.TRACKING) {
          charge(d, midnight - s.lastSettleWall, boot, false, r, s.lastSettleWall);
        } else if (s.phase == Phase.USER_LEFT) {
          appendSegment(d, null, s.lastSettleWall, midnight, Segments.KIND_LEFT);
        }
      }
      s.lastSettleWall = midnight;
      if (s.dayStart > 0L) {
        s.dayFinalized = true;
        updateTodayRecord(d, tz);
      }
      startDay(d, midnight, tz);
      r.visualChanged = true; r.stateChanged = true;
      // A reboot can cross multiple midnights; downtime is split once per local day.
    }
    if (now < s.nextMidnight) {
      long gap = now - s.lastSettleWall;
      if (gap > 0L) {
        if (s.phase == Phase.TRACKING) {
          charge(d, gap, boot, true, r, s.lastSettleWall);
        } else if (s.phase == Phase.USER_LEFT) {
          appendSegment(d, null, s.lastSettleWall, now, Segments.KIND_LEFT);
        }
      }
      // A backwards wall-clock adjustment never charges negative time. Re-anchor the gap.
      s.lastSettleWall = now;
    }
    s.lastSettleElapsed = elapsed;
    if (s.dayStart > 0L) updateTodayRecord(d, tz);
    return r;
  }

  /** Re-anchor local-day boundaries after a time-zone change without settling against the old one. */
  public static Result onTimezoneChanged(Data d, long now, long elapsed, TimeZone tz) {
    Result result = new Result();
    if (d == null || d.schedule == null || d.state == null) return result;
    int ds = d.settings == null ? 0 : d.settings.dayStartMinutes;
    long oldDayStart = d.state.dayStart;
    long newDayStart = oldDayStart > 0L ? startOfDay(now, tz, ds) : 0L;
    // Replace the old-zone boundary before settle; otherwise crossing that absolute instant
    // during a zone change could spuriously reset the day and discard active progress.
    d.state.nextMidnight = nextBoundary(now, tz, ds);
    if (oldDayStart > 0L) d.state.dayStart = newDayStart;
    result = settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    if (oldDayStart > 0L && oldDayStart != newDayStart) {
      for (int i = d.history.size() - 1; i >= 0; i--)
        if (d.history.get(i).dayStart == oldDayStart) d.history.remove(i);
      updateTodayRecord(d, tz);
    }
    result.visualChanged = true; result.stateChanged = true;
    return result;
  }

  /** Re-anchor after a wall-clock/date adjustment, preserving progress across backward jumps. */
  public static Result onTimeChanged(Data d, long now, long elapsed, TimeZone tz) {
    Result result = new Result();
    if (d == null || d.schedule == null || d.state == null) return result;
    int ds = d.settings == null ? 0 : d.settings.dayStartMinutes;
    long oldDayStart = d.state.dayStart;
    result = settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    boolean crossedDay = d.state.dayStart != oldDayStart;
    long currentDayStart = d.state.dayStart > 0L ? startOfDay(now, tz, ds) : 0L;
    if (d.state.dayStart > 0L) d.state.dayStart = currentDayStart;
    d.state.nextMidnight = nextBoundary(now, tz, ds);
    if (!crossedDay && oldDayStart > 0L && oldDayStart != currentDayStart) {
      for (int i = d.history.size() - 1; i >= 0; i--)
        if (d.history.get(i).dayStart == oldDayStart) d.history.remove(i);
    }
    if (d.state.dayStart > 0L) updateTodayRecord(d, tz);
    result.visualChanged = true; result.stateChanged = true;
    return result;
  }

  private static void startDay(Data d, long midnight, TimeZone tz) {
    int ds = d.settings == null ? 0 : d.settings.dayStartMinutes;
    if (d.retiredMinutes > 0) {
      Task other = fallbackTask(d);
      if (other != null) {
        int transfer = d.retiredMinutes;
        other.durationMinutes += transfer;
        if (!resizeParts(other, transfer, 0L)) {
          other.automaticTransitions = false; other.intervalMinutes = 0;
          other.partsMinutes = new int[] { other.durationMinutes };
        }
      }
      d.retiredMinutes = 0;
    }
    State s = d.state;
    s.phase = Phase.TRACKING;
    s.dayStart = midnight;
    s.nextMidnight = nextBoundary(midnight, tz, ds);
    s.segments.clear();
    s.segmentsLost = false;
    s.lastSettleWall = midnight;
    s.completedAt = 0L;
    s.activeId = null;
    s.unresolvedUserLeft = false;
    s.dayFinalized = false;
    s.recoveredMinutes = 0;
    s.lastInterruptedTaskId = null;
    s.lastInterruptedRemainingMs = 0L;
    s.consumedMs.clear(); s.splitPartIndex.clear(); s.splitBreaksConsumedMs.clear();
    s.splitResumeTaskId = null; s.splitResumePart = -1;
    s.splitBreakRemainingMs = 0L; s.splitBreakElapsedMs = 0L;
    s.dayTasks.clear(); s.adjustments.clear();
    for (Task task : d.schedule.tasks) {
      s.consumedMs.put(task.id, 0L);
      s.splitPartIndex.put(task.id, 0);
      DayTask snap = new DayTask(); snap.id = task.id; snap.name = task.name;
      snap.icon = task.icon; snap.plannedMinutes = task.durationMinutes;
      s.dayTasks.add(snap);
    }
    Task first = d.schedule.find(resolveFirstTaskId(d));
    if (first == null || isComplete(d, first.id)) first = firstIncomplete(d);
    s.activeId = first == null ? null : first.id;
    if (s.activeId == null) {
      s.phase = Phase.COMPLETED; s.completedAt = midnight;
    }
    updateTodayRecord(d, tz);
  }

  private static void charge(Data d, long elapsed, boolean boot, boolean allowUserLeft,
      Result r, long startWall) {
    if (elapsed <= 0L) return;
    State s = d.state;
    boolean flex = flexible(d);
    if (boot) {
      // Reboot downtime / fresh-install partial day: clamp to the fallback budget only,
      // never enters User Left, and is recorded as downtime segments.
      Task fallback = fallbackTask(d);
      if (fallback == null) return;
      long rem = remainingMs(d, fallback.id);
      long take = Math.min(elapsed, Math.max(0L, rem));
      if (take > 0L) s.setConsumed(fallback.id, s.consumed(fallback.id) + take);
      if (take > 0L) r.stateChanged = true;
      if (take > 0L) appendSegment(d, fallback.id, startWall, startWall + take, Segments.KIND_BOOT);
      if (!flex && rem >= 0L && take >= rem && allowUserLeft) endOnOther(d, r, startWall + take);
      return;
    }
    if (s.phase == Phase.USER_LEFT) {
      appendSegment(d, null, startWall, startWall + elapsed, Segments.KIND_LEFT);
      return;
    }
    if (s.phase != Phase.TRACKING) return;

    long left = elapsed;
    long cursor = startWall;
    int transitions = 0;
    while (left > 0L && s.phase == Phase.TRACKING && transitions++ < 128) {
      Task active = d.schedule.find(s.activeId);
      if (active == null) {
        Task fallback = fallbackTask(d);
        if (fallback == null) {
          if (flex) { s.phase = Phase.COMPLETED; s.activeId = null; s.completedAt = cursor; }
          else { s.phase = Phase.USER_LEFT; s.activeId = null; s.unresolvedUserLeft = true; }
          r.visualChanged = true;
          break;
        }
        s.activeId = fallback.id; active = fallback; r.visualChanged = true;
      }
      if (isOther(d, active.id) && s.splitResumeTaskId != null) {
        // Split-break stretch: charged to the fallback task, bounded by the break interval.
        long otherRem = remainingMs(d, active.id);
        long intervalRem = Math.max(0L, s.splitBreakRemainingMs);
        long take = Math.min(left, flex ? intervalRem : Math.min(otherRem, intervalRem));
        if (take > 0L) {
          s.setConsumed(active.id, s.consumed(active.id) + take);
          s.splitBreakRemainingMs -= take; s.splitBreakElapsedMs += take;
          Long was = s.splitBreaksConsumedMs.get(s.splitResumeTaskId);
          s.splitBreaksConsumedMs.put(s.splitResumeTaskId,
              (was == null ? 0L : was.longValue()) + take);
          left -= take; appendSegment(d, active.id, cursor, cursor + take, Segments.KIND_TRACKED);
          cursor += take; r.stateChanged = true;
        }
        // Other exhaustion ends the day even when it coincides exactly with the end of
        // a split interval; do not resume a task beyond its shared daily budget.
        if (!flex && otherRem <= take) { endOnOther(d, r, cursor); break; }
        if (s.splitBreakRemainingMs <= 0L) {
          String resume = s.splitResumeTaskId;
          int nextPart = s.splitResumePart;
          s.splitResumeTaskId = null; s.splitResumePart = -1;
          s.splitBreakRemainingMs = 0L; s.splitBreakElapsedMs = 0L;
          if (d.schedule.find(resume) != null && !isComplete(d, resume)) {
            s.activeId = resume; s.splitPartIndex.put(resume, Math.max(0, nextPart));
            r.visualChanged = true;
          }
          if (left == 0L) break;
          continue;
        }
        break;
      }

      long taskRem = remainingMs(d, active.id);
      if (!flex && taskRem <= 0L) {
        if (isOther(d, active.id)) endOnOther(d, r, cursor);
        else finishTask(d, active, r, cursor);
        continue;
      }
      long partRem = flex ? Long.MAX_VALUE : taskRem;
      int partIndex = getPartIndex(d, active);
      if (active.automaticTransitions && active.isSplit()) {
        partRem = Math.min(partRem, partRemainingMs(d, active, partIndex));
      }
      long take = Math.min(left, partRem);
      if (take <= 0L) break;
      s.setConsumed(active.id, s.consumed(active.id) + take);
      left -= take; appendSegment(d, active.id, cursor, cursor + take, Segments.KIND_TRACKED);
      cursor += take; r.stateChanged = true;
      taskRem -= take; partRem -= take;

      if (!flex && taskRem <= 0L) {
        if (isOther(d, active.id)) endOnOther(d, r, cursor);
        else finishTask(d, active, r, cursor);
      } else if (partRem <= 0L && active.automaticTransitions && active.isSplit()) {
        int nextPart = partIndex + 1;
        if (nextPart < active.partsMinutes.length) {
          if (active.intervalMinutes > 0) {
            Task fallback = fallbackTask(d);
            s.splitResumeTaskId = active.id;
            s.splitResumePart = nextPart;
            s.splitBreakRemainingMs = active.intervalMinutes * MINUTE_MS;
            s.splitBreakElapsedMs = 0L;
            s.activeId = fallback == null ? null : fallback.id;
            r.visualChanged = true;
            if (!flex && (fallback == null || remainingMs(d, fallback.id) <= 0L)) {
              endOnOther(d, r, cursor); break;
            }
          } else {
            s.splitPartIndex.put(active.id, nextPart);
          }
        }
      }
    }
    // Any tracked time left over because the day closed records nothing; User Left time is
    // carried by settle() so every elapsed millisecond lands in exactly one bucket.
    if (left > 0L && s.phase == Phase.USER_LEFT) {
      appendSegment(d, null, cursor, cursor + left, Segments.KIND_LEFT);
    }
  }

  private static void finishTask(Data d, Task task, Result r, long at) {
    State s = d.state;
    s.splitResumeTaskId = null; s.splitResumePart = -1;
    s.splitBreakRemainingMs = 0L; s.splitBreakElapsedMs = 0L;
    Task fallback = fallbackTask(d);
    if (fallback == null) { endOnOther(d, r, at); return; }
    s.activeId = fallback.id;
    r.visualChanged = true;
    if (remainingMs(d, fallback.id) <= 0L && !flexible(d)) endOnOther(d, r, at);
  }

  private static void endOnOther(Data d, Result r, long at) {
    State s = d.state;
    if (flexible(d) || allTasksComplete(d)) {
      s.phase = Phase.COMPLETED; s.activeId = null; s.completedAt = at;
      s.unresolvedUserLeft = false;
    } else {
      s.phase = Phase.USER_LEFT; s.activeId = null; s.completedAt = 0L;
      s.unresolvedUserLeft = true;
    }
    s.splitResumeTaskId = null; s.splitResumePart = -1;
    s.splitBreakRemainingMs = 0L; s.splitBreakElapsedMs = 0L;
    r.visualChanged = true; r.stateChanged = true;
  }

  /** Selects an unfinished task without resetting its elapsed time. */
  public static Result select(Data d, String id, long now, long elapsed, TimeZone tz) {
    Result r = settle(d, now, elapsed, false, tz);
    State s = d.state;
    if (s.phase != Phase.TRACKING || d.schedule.find(id) == null || isComplete(d, id)) return r;
    if (id.equals(s.activeId)) return r;
    Task old = d.schedule.find(s.activeId);
    if (old != null && !isOther(d, old.id) && !isComplete(d, old.id)) {
      s.lastInterruptedTaskId = old.id;
      s.lastInterruptedRemainingMs = remainingMs(d, old.id);
      markDayTaskInterrupted(s, old.id);
    }
    // A deliberate user switch cancels an automatic split break, but preserves its progress.
    if (s.splitResumeTaskId != null && d.schedule.find(s.splitResumeTaskId) != null) {
      s.splitPartIndex.put(s.splitResumeTaskId, Math.max(0, s.splitResumePart));
    }
    s.splitResumeTaskId = null; s.splitResumePart = -1;
    s.splitBreakRemainingMs = 0L; s.splitBreakElapsedMs = 0L;
    s.activeId = id; s.lastSettleWall = now; s.lastSettleElapsed = elapsed;
    r.visualChanged = true; r.stateChanged = true;
    return r;
  }

  public static boolean isActive(Data d, String id) {
    return d != null && d.state.phase == Phase.TRACKING && id != null
        && id.equals(d.state.activeId);
  }

  public static boolean isComplete(Data d, String id) {
    Task task = d == null ? null : d.schedule.find(id);
    return task == null || d.state.consumed(id) >= task.durationMinutes * MINUTE_MS;
  }

  public static long remainingMs(Data d, String id) {
    Task task = d == null ? null : d.schedule.find(id);
    if (task == null) return 0L;
    return Math.max(0L, task.durationMinutes * MINUTE_MS - d.state.consumed(id));
  }

  /** Time until the next real transition, evaluated from the persisted settle anchor. */
  public static long nextTransitionRemainingMs(Data d) {
    if (d == null || d.state.phase != Phase.TRACKING) return 0L;
    State s = d.state;
    Task active = d.schedule.find(s.activeId);
    if (active == null) return 0L;
    if (isOther(d, active.id) && s.splitResumeTaskId != null) {
      return Math.min(remainingMs(d, active.id), Math.max(0L, s.splitBreakRemainingMs));
    }
    long rem = remainingMs(d, active.id);
    if (active.automaticTransitions && active.isSplit()) {
      rem = Math.min(rem, partRemainingMs(d, active, getPartIndex(d, active)));
    }
    return Math.max(0L, rem);
  }

  /** Remaining time as of wall clock now, for in-app display without a drifting counter. */
  public static long liveRemainingMs(Data d, long now) {
    long remaining = nextTransitionRemainingMs(d);
    if (d == null || d.state.phase != Phase.TRACKING) return remaining;
    long elapsed = now - d.state.lastSettleWall;
    return Math.max(0L, remaining - Math.max(0L, elapsed));
  }

  public static int progressPermille(Data d, String id) {
    Task task = d == null ? null : d.schedule.find(id);
    if (task == null || task.durationMinutes <= 0) return 0;
    double p = 1000.0 * d.state.consumed(id) / (task.durationMinutes * MINUTE_MS);
    return (int) Math.min(1000L, Math.max(0L, Math.round(p)));
  }

  public static int availableMinutes(Data d, String id) {
    Task task = d == null ? null : d.schedule.find(id);
    if (task == null) return 0;
    long free = task.durationMinutes * MINUTE_MS - d.state.consumed(id);
    int timeLeft = (int) Math.max(0L, free / MINUTE_MS);
    // Keep every editable task at a positive allocation; elapsed time is never borrowed.
    return Math.min(timeLeft, Math.max(0, task.durationMinutes - 1));
  }

  public static int currentPartIndex(Data d, String id) {
    Task task = d == null ? null : d.schedule.find(id);
    if (task == null || !task.isSplit()) return 0;
    if (id.equals(d.state.splitResumeTaskId)) return Math.max(0, d.state.splitResumePart - 1);
    return getPartIndex(d, task);
  }

  public static String splitBar(Data d, String id) {
    Task task = d == null ? null : d.schedule.find(id);
    if (task == null || !task.isSplit()) return "";
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < task.partsMinutes.length; i++) {
      if (i > 0) b.append('|');
      b.append("━━━━");
    }
    return b.toString();
  }

  /** 2 = completed part, 1 = current part, 0 = upcoming part. */
  public static int splitPartStatus(Data d, String id, int index) {
    Task task = d == null ? null : d.schedule.find(id);
    if (task == null || !task.isSplit() || index < 0 || index >= task.partsMinutes.length) return 0;
    if (isComplete(d, id)) return 2;
    if (id.equals(d.state.splitResumeTaskId)) {
      return index < d.state.splitResumePart ? 2 : 0;
    }
    int current = getPartIndex(d, task);
    if (index < current) return 2;
    if (index == current) return 1;
    return 0;
  }

  public static boolean allTasksComplete(Data d) {
    if (d == null) return false;
    for (Task task : d.schedule.tasks) if (!isComplete(d, task.id)) return false;
    return true;
  }

  private static boolean isOther(Data d, String id) {
    if (id == null) return false;
    String fallback = resolveFallbackId(d);
    if (fallback != null) return fallback.equals(id);
    return id.equals(d.schedule.otherId);
  }

  private static Task firstIncomplete(Data d) {
    for (Task task : d.schedule.tasks) if (!isComplete(d, task.id)) return task;
    return null;
  }

  private static int getPartIndex(Data d, Task task) {
    Integer stored = d.state.splitPartIndex.get(task.id);
    int idx = stored == null ? partIndexForConsumed(task, d.state.consumed(task.id)) : stored.intValue();
    idx = Math.max(0, Math.min(idx, Math.max(0, task.partsMinutes.length - 1)));
    // If old persisted state predates split settings, derive the part from total consumed.
    if (d.state.consumed(task.id) > 0L && (stored == null || idx == 0)) {
      idx = partIndexForConsumed(task, d.state.consumed(task.id));
    }
    return Math.max(0, Math.min(idx, Math.max(0, task.partsMinutes.length - 1)));
  }

  private static int partIndexForConsumed(Task task, long consumed) {
    return partIndexForConsumed(task.partsMinutes, consumed);
  }

  private static int partIndexForConsumed(int[] parts, long consumed) {
    if (parts == null || parts.length <= 1) return 0;
    long cursor = 0L;
    for (int i = 0; i < parts.length; i++) {
      cursor += parts[i] * MINUTE_MS;
      if (consumed < cursor) return i;
    }
    return parts.length - 1;
  }

  private static long partRemainingMs(Data d, Task task, int partIndex) {
    if (task.partsMinutes == null || task.partsMinutes.length == 0) return remainingMs(d, task.id);
    int idx = Math.max(0, Math.min(partIndex, task.partsMinutes.length - 1));
    long before = 0L;
    for (int i = 0; i < idx; i++) before += task.partsMinutes[i] * MINUTE_MS;
    long within = Math.max(0L, d.state.consumed(task.id) - before);
    return Math.max(0L, task.partsMinutes[idx] * MINUTE_MS - within);
  }

  private static void markDayTaskInterrupted(State s, String id) {
    for (DayTask t : s.dayTasks) if (id.equals(t.id)) t.interrupted = true;
  }

  // ---------------------------------------------------------------- schedule editing

  /**
   * Changes a task duration, borrowing only from a task's future/unelapsed allocation.
   * Increasing uses Other by default; decreasing returns time to Other by default.
   */
  public static Operation editTask(Data d, String id, String newName, int icon,
      int newDurationMinutes, String counterpartyId, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    Task task = d.schedule.find(id);
    if (task == null) return Operation.error("That task is no longer in this schedule.");
    if (newDurationMinutes < 1 || newDurationMinutes > DAY_MINUTES)
      return Operation.error("Choose a duration from 1 minute to 24 hours.");
    if (icon < 0 || icon > 4) return Operation.error("Choose one of the available task icons.");
    if (newName == null || newName.trim().length() == 0)
      return Operation.error("A task needs a name.");

    int delta = newDurationMinutes - task.durationMinutes;
    if (newDurationMinutes * MINUTE_MS < d.state.consumed(id))
      return Operation.error("This task already has elapsed time beyond that duration. Choose a longer duration.");
    Task other = d.schedule.other();
    if (delta != 0) {
      String donorId = counterpartyId;
      if (donorId == null || d.schedule.find(donorId) == null || donorId.equals(id)) {
        Task fallback = fallbackTask(d);
        donorId = fallback == null ? (other == null ? null : other.id) : fallback.id;
      }
      Task counterparty = d.schedule.find(donorId);
      if (counterparty == null || counterparty.id.equals(id))
        return Operation.error("Choose another task to provide or receive the time.");
      if (delta < 0 && isComplete(d, counterparty.id))
        return Operation.error(counterparty.name + " is already complete. Return time to an unfinished task instead.");
      if (delta > 0 && availableMinutes(d, donorId) < delta)
        return Operation.error(counterparty.name + " has only " + availableMinutes(d, donorId)
            + " unelapsed minutes available. Choose another donor or reduce the change.");
      if (delta < 0 && newDurationMinutes < 1)
        return Operation.error("A task must keep at least one minute allocated.");
      if (counterparty.durationMinutes - delta < 1)
        return Operation.error("The selected task would have no time left to allocate.");
      Task targetProbe = task.copy();
      targetProbe.durationMinutes = newDurationMinutes;
      Task counterpartyProbe = counterparty.copy();
      counterpartyProbe.durationMinutes -= delta;
      if (!resizeParts(targetProbe, delta, d.state.consumed(id)))
        return Operation.error("The split parts would no longer fit. Adjust the parts first.");
      if (!resizeParts(counterpartyProbe, -delta, d.state.consumed(counterparty.id)))
        return Operation.error(counterparty.name + " cannot provide that time without changing its elapsed split part.");
      Data candidate = d.copy();
      Task candidateTarget = candidate.schedule.find(id);
      candidateTarget.durationMinutes = targetProbe.durationMinutes;
      candidateTarget.partsMinutes = targetProbe.partsMinutes;
      candidateTarget.name = newName.trim(); candidateTarget.icon = icon;
      Task candidateCounterparty = candidate.schedule.find(counterparty.id);
      candidateCounterparty.durationMinutes = counterpartyProbe.durationMinutes;
      candidateCounterparty.partsMinutes = counterpartyProbe.partsMinutes;
      if (!validSchedule(candidate))
        return Operation.error("This change would violate the 1,440-minute schedule.");
      if (!splitIntervalsFit(candidate))
        return Operation.error("This change would leave too little unelapsed Other time for configured split intervals.");
      counterparty.durationMinutes = counterpartyProbe.durationMinutes;
      counterparty.partsMinutes = counterpartyProbe.partsMinutes;
      task.durationMinutes = targetProbe.durationMinutes;
      task.partsMinutes = targetProbe.partsMinutes;
      adjustDayTask(d.state, id, delta);
      adjustDayTask(d.state, donorId, -delta);
      addAdjustment(d.state, task.name + (delta > 0 ? " +" : " ") + delta
          + "m; " + counterparty.name + (delta > 0 ? " -" : " +") + Math.abs(delta) + "m");
    } else if (!validSchedule(d)) {
      return Operation.error("This change would violate the 1,440-minute schedule.");
    }
    task.name = newName.trim(); task.icon = icon;
    normalizeActiveAfterEdit(d);
    return Operation.ok(delta == 0 ? "Task updated." : "Time reallocated without changing elapsed progress.");
  }

  public static Operation addTask(Data d, String name, int icon, int minutes,
      String donorId, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    if (d.schedule.tasks.size() >= MAX_TASKS) return Operation.error("A schedule can contain up to " + MAX_TASKS + " tasks.");
    if (name == null || name.trim().length() == 0) return Operation.error("A task needs a name.");
    if (icon < 0 || icon > 4) return Operation.error("Choose one of the available task icons.");
    if (minutes < 1 || minutes > DAY_MINUTES) return Operation.error("Choose a duration from 1 minute to 24 hours.");
    if (donorId == null || d.schedule.find(donorId) == null) donorId = d.schedule.otherId;
    Task donor = d.schedule.find(donorId);
    if (donor == null || donor.durationMinutes <= minutes || availableMinutes(d, donorId) < minutes)
      return Operation.error("The selected task does not have enough unelapsed time for this allocation.");
    Task donorProbe = donor.copy(); donorProbe.durationMinutes -= minutes;
    if (!resizeParts(donorProbe, -minutes, d.state.consumed(donor.id)))
      return Operation.error(donor.name + " cannot provide that time without changing its elapsed split part.");
    Task added = new Task("task-" + UUID.randomUUID().toString(), name.trim(), icon, minutes);
    Data candidate = d.copy();
    Task candidateDonor = candidate.schedule.find(donor.id);
    candidateDonor.durationMinutes = donorProbe.durationMinutes;
    candidateDonor.partsMinutes = donorProbe.partsMinutes;
    candidate.schedule.tasks.add(added.copy());
    candidate.state.consumedMs.put(added.id, 0L);
    if (!validSchedule(candidate))
      return Operation.error("This change would violate the 1,440-minute schedule.");
    if (!splitIntervalsFit(candidate))
      return Operation.error("This task would leave too little unelapsed Other time for configured split intervals.");
    donor.durationMinutes = donorProbe.durationMinutes; donor.partsMinutes = donorProbe.partsMinutes;
    d.schedule.tasks.add(added);
    d.state.consumedMs.put(added.id, 0L); d.state.splitPartIndex.put(added.id, 0);
    DayTask snap = new DayTask(); snap.id = added.id; snap.name = added.name;
    snap.icon = added.icon; snap.plannedMinutes = minutes; d.state.dayTasks.add(snap);
    adjustDayTask(d.state, donor.id, -minutes);
    addAdjustment(d.state, added.name + " +" + minutes + "m; " + donor.name + " -" + minutes + "m");
    normalizeActiveAfterEdit(d);
    return Operation.ok("Task added; " + minutes + " minutes borrowed from " + donor.name + ".");
  }

  public static Operation duplicateTask(Data d, String sourceId, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    Task source = d.schedule.find(sourceId);
    if (source == null) return Operation.error("That task no longer exists.");
    int amount = Math.min(30, availableMinutes(d, d.schedule.otherId));
    if (amount < 1) return Operation.error("Other has no unelapsed time available to duplicate this task.");
    String name = source.name + " copy";
    return addTask(d, name, source.icon, amount, d.schedule.otherId, now, elapsed, tz);
  }

  /** Delete future allocation only; elapsed time stays in today's history and budget. */
  public static Operation deleteTask(Data d, String id, String recipientId,
      long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    Task task = d.schedule.find(id);
    if (task == null) return Operation.error("That task is no longer in this schedule.");
    if (d.schedule.tasks.size() <= 1) return Operation.error("A schedule must keep at least one task.");
    if (id.equals(d.schedule.otherId)) return Operation.error("Other is the daily safety buffer and cannot be removed.");
    if (recipientId == null || d.schedule.find(recipientId) == null || id.equals(recipientId))
      recipientId = d.schedule.otherId;
    Task recipient = d.schedule.find(recipientId);
    if (recipient == null) return Operation.error("Choose where the unused time should go.");
    long used = d.state.consumed(id);
    int retired = (int) Math.min(task.durationMinutes,
        (used + MINUTE_MS - 1L) / MINUTE_MS);
    int returned = Math.max(0, task.durationMinutes - retired);
    if (returned > 0 && isComplete(d, recipient.id))
      return Operation.error(recipient.name + " is already complete. Return time to an unfinished task instead.");
    Task recipientProbe = recipient.copy(); recipientProbe.durationMinutes += returned;
    if (!resizeParts(recipientProbe, returned, d.state.consumed(recipient.id)))
      return Operation.error(recipient.name + " cannot receive the time without changing its elapsed split part.");
    Data candidate = d.copy();
    Task candidateRecipient = candidate.schedule.find(recipient.id);
    candidateRecipient.durationMinutes = recipientProbe.durationMinutes;
    candidateRecipient.partsMinutes = recipientProbe.partsMinutes;
    candidate.schedule.tasks.remove(candidate.schedule.find(id));
    candidate.retiredMinutes += retired;
    if (!validSchedule(candidate))
      return Operation.error("This deletion would violate the 1,440-minute schedule.");
    if (!splitIntervalsFit(candidate))
      return Operation.error("This deletion would leave too little unelapsed Other time for configured split intervals.");
    recipient.durationMinutes = recipientProbe.durationMinutes;
    recipient.partsMinutes = recipientProbe.partsMinutes;
    d.retiredMinutes += retired;
    d.schedule.tasks.remove(task);
    setDayTaskPlanned(d.state, id, retired);
    adjustDayTask(d.state, recipient.id, returned);
    addAdjustment(d.state, task.name + " removed; " + returned + "m unelapsed returned to " + recipient.name);
    if (id.equals(d.state.activeId)) {
      d.state.activeId = recipient.id;
      d.state.splitResumeTaskId = null; d.state.splitResumePart = -1;
      d.state.splitBreakRemainingMs = 0L;
      normalizeActiveAfterEdit(d);
    }
    if (id.equals(d.state.splitResumeTaskId)) {
      d.state.splitResumeTaskId = null; d.state.splitResumePart = -1;
      d.state.splitBreakRemainingMs = 0L;
    }
    if (d.state.phase == Phase.USER_LEFT && allTasksComplete(d)) {
      d.state.phase = Phase.COMPLETED; d.state.activeId = null;
      d.state.unresolvedUserLeft = false; d.state.completedAt = d.state.lastSettleWall;
    }
    return Operation.ok("Task removed; its " + returned + " unelapsed minutes were returned to " + recipient.name + ". History is preserved.");
  }

  public static Operation reorder(Data d, String id, int direction) {
    int from = d.schedule.indexOf(id);
    int to = from + (direction < 0 ? -1 : 1);
    if (from < 0 || to < 0 || to >= d.schedule.tasks.size()) return Operation.error("That task cannot move farther.");
    Task t = d.schedule.tasks.remove(from); d.schedule.tasks.add(to, t);
    return Operation.ok("Task order updated.");
  }

  public static Operation configureSplit(Data d, String id, int[] parts, int intervalMinutes,
      boolean automatic, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    Task task = d.schedule.find(id);
    if (task == null) return Operation.error("That task is no longer in this schedule.");
    if (id.equals(d.schedule.otherId)) return Operation.error("Other is reserved for split-task intervals.");
    if (parts == null || parts.length < 2 || parts.length > MAX_SPLIT_PARTS)
      return Operation.error("Choose between 2 and " + MAX_SPLIT_PARTS + " parts.");
    if (intervalMinutes < 0 || intervalMinutes > 240) return Operation.error("The interval must be between 0 and 240 minutes.");
    long total = 0L;
    for (int part : parts) {
      if (part < 1 || part > DAY_MINUTES)
        return Operation.error("Each part must be between one minute and 24 hours.");
      total += part;
    }
    if (total != task.durationMinutes)
      return Operation.error("Parts total " + total + " minutes; " + task.name + " is allocated "
          + task.durationMinutes + " minutes.");
    Task other = d.schedule.other();
    int required = futureSplitIntervalMinutes(d, task, parts, intervalMinutes, automatic);
    int available = other == null ? 0 : availableMinutes(d, other.id);
    if (automatic && required > available)
      return Operation.error("Split breaks need " + required + " minutes from "
          + (other == null ? "Other" : other.name) + ", but only " + available
          + " unelapsed minutes remain. Reduce the intervals or free more time.");

    task.partsMinutes = parts.clone(); task.intervalMinutes = intervalMinutes;
    task.automaticTransitions = automatic;
    int idx = partIndexForConsumed(task, d.state.consumed(id));
    d.state.splitPartIndex.put(id, idx);
    if (id.equals(d.state.splitResumeTaskId)) {
      int next = Math.min(parts.length - 1, Math.max(1, d.state.splitResumePart));
      d.state.splitResumePart = next;
      long configured = automatic ? intervalMinutes * MINUTE_MS : 0L;
      d.state.splitBreakRemainingMs = Math.max(0L, configured - d.state.splitBreakElapsedMs);
      if (!automatic || d.state.splitBreakRemainingMs == 0L) {
        d.state.splitResumeTaskId = null; d.state.splitResumePart = -1;
        d.state.splitBreakRemainingMs = 0L; d.state.activeId = id;
        d.state.splitPartIndex.put(id, next);
      }
    }
    addAdjustment(d.state, task.name + " split into " + parts.length + " parts");
    return Operation.ok("Split settings saved. Break intervals use " + (other == null ? "Other" : other.name) + " time.");
  }

  public static Operation clearSplit(Data d, String id, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    Task task = d.schedule.find(id);
    if (task == null) return Operation.error("That task is no longer in this schedule.");
    if (id.equals(d.schedule.otherId)) return Operation.error("Other is reserved for split-task intervals.");
    task.partsMinutes = new int[] { task.durationMinutes };
    task.intervalMinutes = 0; task.automaticTransitions = false;
    if (id.equals(d.state.splitResumeTaskId)) {
      d.state.activeId = id; d.state.splitPartIndex.put(id, 0);
      d.state.splitResumeTaskId = null; d.state.splitResumePart = -1;
      d.state.splitBreakRemainingMs = 0L; d.state.splitBreakElapsedMs = 0L;
    }
    addAdjustment(d.state, task.name + " split settings removed");
    return Operation.ok("Split settings removed.");
  }

  private static int futureSplitIntervalMinutes(Data d, Task changed, int[] newParts,
      int newInterval, boolean newAutomatic) {
    long requiredMs = 0L;
    for (Task task : d.schedule.tasks) {
      int[] parts = task == changed ? newParts : task.partsMinutes;
      boolean automatic = task == changed ? newAutomatic : task.automaticTransitions;
      int interval = task == changed ? newInterval : task.intervalMinutes;
      requiredMs += remainingSplitIntervalMs(d, task.id, parts, interval, automatic);
    }
    return (int) ((requiredMs + MINUTE_MS - 1L) / MINUTE_MS);
  }

  /**
   * Remaining Other time reserved for this task's automatic split transitions. Completed
   * intervals are represented by the consumed part index, not by subtracting their old
   * duration: a preset or split edit may change the interval length mid-day.
   */
  private static long remainingSplitIntervalMs(Data d, String taskId, int[] parts,
      int intervalMinutes, boolean automatic) {
    if (!automatic || parts == null || parts.length <= 1 || intervalMinutes <= 0) return 0L;
    long intervalMs = (long) intervalMinutes * MINUTE_MS;
    if (taskId != null && taskId.equals(d.state.splitResumeTaskId)) {
      int nextPart = Math.max(1, Math.min(parts.length - 1, d.state.splitResumePart));
      long current = Math.max(0L, intervalMs - d.state.splitBreakElapsedMs);
      long later = (long) (parts.length - 1 - nextPart) * intervalMs;
      return current + later;
    }
    int currentPart = partIndexForConsumed(parts, d.state.consumed(taskId));
    int transitions = Math.max(0, parts.length - 1 - currentPart);
    return (long) transitions * intervalMs;
  }

  private static boolean splitIntervalsFit(Data d) {
    Task other = d.schedule.other();
    if (other == null) return false;
    long requiredMs = 0L;
    for (Task task : d.schedule.tasks) {
      requiredMs += remainingSplitIntervalMs(d, task.id, task.partsMinutes,
          task.intervalMinutes, task.automaticTransitions);
    }
    long availableMs = (long) availableMinutes(d, other.id) * MINUTE_MS;
    return requiredMs <= availableMs;
  }

  private static boolean resizeParts(Task task, int deltaMinutes, long consumed) {
    if (task.partsMinutes == null || task.partsMinutes.length == 0) {
      if (task.durationMinutes < 1) return false;
      task.partsMinutes = new int[] { task.durationMinutes };
      return true;
    }
    if (task.partsMinutes.length == 1) {
      if (task.durationMinutes < 1) return false;
      task.partsMinutes = new int[] { task.durationMinutes };
      return true;
    }
    if (deltaMinutes == 0) return true;
    int[] old = task.partsMinutes;
    int[] next = old.clone();
    int last = next.length - 1;
    next[last] += deltaMinutes;
    if (next[last] < 1) return false;
    long beforeLast = 0L;
    for (int i = 0; i < last; i++) beforeLast += old[i] * MINUTE_MS;
    long consumedInLast = Math.max(0L, consumed - beforeLast);
    if (next[last] * MINUTE_MS < consumedInLast) return false;
    task.partsMinutes = next;
    return true;
  }

  /** Validate a recovery on a detached copy and return the exact donor allocation preview. */
  public static Operation previewRecovery(Data d, String targetId, int missedMinutes,
      List<String> selectedDonors, long now, long elapsed, TimeZone tz) {
    if (d == null) return Operation.error("Tracker data is unavailable.");
    return recover(d.copy(), targetId, missedMinutes, selectedDonors, now, elapsed, tz);
  }

  /** Recovery atomically expands the affected task and debits future donor allocations. */
  public static Operation recover(Data d, String targetId, int missedMinutes,
      List<String> selectedDonors, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    if (d.state.phase == Phase.WAITING || d.state.phase == Phase.COMPLETED || d.state.dayStart <= 0L)
      return Operation.error("Recovery is available only during an unfinished tracked day.");
    Task target = d.schedule.find(targetId);
    if (target == null) return Operation.error("Choose a task that is still in this schedule.");
    if (missedMinutes < 1 || missedMinutes > DAY_MINUTES)
      return Operation.error("Enter the missed time in whole minutes.");
    int newTarget = target.durationMinutes + missedMinutes;
    if (newTarget > DAY_MINUTES || newTarget * MINUTE_MS < d.state.consumed(targetId))
      return Operation.error("That recovery does not fit the remaining daily budget.");

    Task targetProbe = target.copy(); targetProbe.durationMinutes = newTarget;
    if (!resizeParts(targetProbe, missedMinutes, d.state.consumed(targetId)))
      return Operation.error("The target task's split parts need to be adjusted before recovery.");

    ArrayList<String> order = new ArrayList<String>();
    order.add(d.schedule.otherId);
    if (selectedDonors != null) for (String donor : selectedDonors)
      if (donor != null && !order.contains(donor)) order.add(donor);
    ArrayList<Task> donorProbes = new ArrayList<Task>();
    ArrayList<Integer> amounts = new ArrayList<Integer>();
    int available = 0;
    for (String donorId : order) {
      Task donor = d.schedule.find(donorId);
      if (donor == null || donor.id.equals(targetId)) continue;
      int a = availableMinutes(d, donor.id);
      if (a > 0) available += a;
    }
    if (available < missedMinutes)
      return Operation.error("Full recovery needs " + missedMinutes + " minutes, but only "
          + available + " unelapsed donor minutes remain. Choose more future tasks or a smaller recovery.");

    int left = missedMinutes;
    for (String donorId : order) {
      if (left <= 0) break;
      Task donor = d.schedule.find(donorId);
      if (donor == null || donor.id.equals(targetId)) continue;
      int take = Math.min(left, availableMinutes(d, donor.id));
      if (take <= 0) continue;
      Task probe = donor.copy(); probe.durationMinutes -= take;
      if (!resizeParts(probe, -take, d.state.consumed(donor.id)))
        return Operation.error(donor.name + " cannot donate that much without changing its elapsed split part.");
      donorProbes.add(probe); amounts.add(take); left -= take;
    }
    if (left != 0) return Operation.error("The selected future tasks cannot provide the full recovery amount.");
    Data candidate = d.copy();
    Task candidateTarget = candidate.schedule.find(targetId);
    candidateTarget.durationMinutes = targetProbe.durationMinutes;
    candidateTarget.partsMinutes = targetProbe.partsMinutes;
    for (Task probe : donorProbes) {
      Task candidateDonor = candidate.schedule.find(probe.id);
      candidateDonor.durationMinutes = probe.durationMinutes;
      candidateDonor.partsMinutes = probe.partsMinutes;
    }
    if (!validSchedule(candidate))
      return Operation.error("Recovery would violate the 1,440-minute schedule.");
    if (!splitIntervalsFit(candidate))
      return Operation.error("That recovery would use time reserved by a split interval. Choose different donors.");

    // Commit only after every target/donor adjustment has passed validation.
    ArrayList<String> changes = new ArrayList<String>();
    for (int i = 0; i < donorProbes.size(); i++) {
      Task probe = donorProbes.get(i);
      Task donor = d.schedule.find(probe.id);
      donor.durationMinutes = probe.durationMinutes; donor.partsMinutes = probe.partsMinutes;
      int take = amounts.get(i);
      adjustDayTask(d.state, donor.id, -take);
      changes.add(donor.name + " -" + take + "m");
    }
    target.durationMinutes = targetProbe.durationMinutes; target.partsMinutes = targetProbe.partsMinutes;
    adjustDayTask(d.state, targetId, missedMinutes);
    d.state.recoveredMinutes += missedMinutes;
    changes.add(0, target.name + " +" + missedMinutes + "m");
    String message = join(changes, " · ");
    addAdjustment(d.state, "Recovered: " + message);

    if (d.state.unresolvedUserLeft) {
      d.state.unresolvedUserLeft = false;
      d.state.phase = Phase.TRACKING;
      d.state.activeId = targetId;
      d.state.lastSettleWall = now; d.state.lastSettleElapsed = elapsed;
      d.state.completedAt = 0L;
    }
    normalizeActiveAfterEdit(d);
    return Operation.ok("Recovered " + missedMinutes + " minutes: " + message + ".");
  }

  /** Restore immutable defaults, preserving the day, elapsed time and all saved history. */
  public static Operation restoreDefaults(Data d, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    return applySchedule(d, defaultSchedule(),
        "Restored original v1.2 task schedule",
        "Original v1.2 tasks restored. History and elapsed time were kept.");
  }

  public static Operation savePreset(Data d, String name) {
    if (name == null || name.trim().length() == 0) return Operation.error("Enter a preset name.");
    Schedule s = d.schedule.copy();
    if (d.retiredMinutes > 0) {
      Task other = s.other();
      if (other != null) {
        other.durationMinutes += d.retiredMinutes;
        if (!resizeParts(other, d.retiredMinutes, 0L)) {
          other.partsMinutes = new int[] { other.durationMinutes };
          other.intervalMinutes = 0; other.automaticTransitions = false;
        }
      }
    }
    if (s.totalMinutes() != DAY_MINUTES) return Operation.error("The schedule is not exactly 24 hours yet.");
    for (Preset p : d.presets) if (p.name.equalsIgnoreCase(name.trim())) {
      p.schedule = s; return Operation.ok("Preset updated.");
    }
    if (d.presets.size() >= 12) return Operation.error("You can save up to 12 custom presets.");
    Preset p = new Preset(); p.name = name.trim(); p.schedule = s; d.presets.add(p);
    return Operation.ok("Preset saved.");
  }

  public static Operation loadPreset(Data d, String name, long now, long elapsed, TimeZone tz) {
    settle(d, now, elapsed, looksLikeReboot(d.state, now, elapsed), tz);
    Preset found = null;
    for (Preset p : d.presets) if (p.name.equals(name)) { found = p; break; }
    if (found == null) return Operation.error("That preset was not found.");
    if (found.schedule == null) return Operation.error("This preset is invalid; the active schedule was not changed.");
    return applySchedule(d, found.schedule, "Loaded preset: " + found.name,
        "Loaded “" + found.name + "”. Elapsed time and history were retained.");
  }

  private static Operation applySchedule(Data d, Schedule source, String adjustment,
      String successMessage) {
    if (d == null || d.state == null || source == null)
      return Operation.error("The replacement schedule is unavailable.");
    Schedule replacement = source.copy();
    Data scheduleCheck = new Data(); scheduleCheck.schedule = replacement;
    if (!validSchedule(scheduleCheck))
      return Operation.error("The replacement schedule is invalid; the active schedule was not changed.");

    int retired = 0;
    if (d.state.dayStart > 0L) {
      for (DayTask snapshot : d.state.dayTasks) {
        if (replacement.find(snapshot.id) == null) {
          long used = d.state.consumed(snapshot.id);
          retired += (int) ((used + MINUTE_MS - 1L) / MINUTE_MS);
        }
      }
    }
    int growth = 0;
    for (Task task : replacement.tasks) {
      long used = d.state.consumed(task.id);
      int minimum = (int) ((used + MINUTE_MS - 1L) / MINUTE_MS);
      if (d.state.dayStart > 0L && task.durationMinutes < minimum) {
        int delta = minimum - task.durationMinutes;
        task.durationMinutes = minimum;
        if (!resizeParts(task, delta, used)) {
          // A saved split shape may not fit elapsed time from a different schedule revision.
          task.partsMinutes = new int[] { task.durationMinutes };
          task.intervalMinutes = 0; task.automaticTransitions = false;
        }
        growth += delta;
      }
    }

    int reduction = retired + growth;
    ArrayList<String> donorOrder = new ArrayList<String>();
    donorOrder.add(replacement.otherId);
    for (Task task : replacement.tasks) if (!donorOrder.contains(task.id)) donorOrder.add(task.id);
    for (String donorId : donorOrder) {
      if (reduction <= 0) break;
      Task donor = replacement.find(donorId);
      if (donor == null) continue;
      long used = d.state.consumed(donor.id);
      int minimum = Math.max(1, (int) ((used + MINUTE_MS - 1L) / MINUTE_MS));
      int capacity = Math.max(0, donor.durationMinutes - minimum);
      int take = Math.min(reduction, capacity);
      if (take <= 0) continue;
      Task probe = donor.copy(); probe.durationMinutes -= take;
      if (!resizeParts(probe, -take, used)) continue;
      donor.durationMinutes = probe.durationMinutes; donor.partsMinutes = probe.partsMinutes;
      reduction -= take;
    }
    if (reduction > 0)
      return Operation.error("This schedule cannot be applied without taking time from elapsed tasks. Keep the current schedule or adjust the replacement first.");
    if (replacement.totalMinutes() + retired != DAY_MINUTES)
      return Operation.error("The replacement schedule could not preserve the 24-hour budget; the current schedule was not changed.");
    Data candidate = d.copy(); candidate.schedule = replacement; candidate.retiredMinutes = retired;
    // Applying a preset cancels any in-progress automatic break. Validate only the split
    // intervals that remain under the replacement schedule and today's consumed progress.
    candidate.state.splitResumeTaskId = null; candidate.state.splitResumePart = -1;
    candidate.state.splitBreakRemainingMs = 0L; candidate.state.splitBreakElapsedMs = 0L;
    for (Task task : replacement.tasks)
      candidate.state.splitPartIndex.put(task.id,
          partIndexForConsumed(task, candidate.state.consumed(task.id)));
    if (!validSchedule(candidate))
      return Operation.error("The replacement schedule cannot preserve a valid 1,440-minute budget.");
    if (!splitIntervalsFit(candidate))
      return Operation.error("The replacement schedule leaves too little unelapsed Other time for its split intervals.");

    // Keep today's immutable names/history, while updating its final planned allocation snapshot.
    for (DayTask snapshot : d.state.dayTasks) {
      Task replacementTask = replacement.find(snapshot.id);
      if (replacementTask != null) snapshot.plannedMinutes = replacementTask.durationMinutes;
      else snapshot.plannedMinutes = (int) ((d.state.consumed(snapshot.id) + MINUTE_MS - 1L) / MINUTE_MS);
    }
    for (Task task : replacement.tasks) {
      boolean foundSnapshot = false;
      for (DayTask snapshot : d.state.dayTasks) if (task.id.equals(snapshot.id)) {
        snapshot.plannedMinutes = task.durationMinutes; foundSnapshot = true; break;
      }
      if (!foundSnapshot && d.state.dayStart > 0L) {
        DayTask snapshot = new DayTask(); snapshot.id = task.id; snapshot.name = task.name;
        snapshot.icon = task.icon; snapshot.plannedMinutes = task.durationMinutes;
        d.state.dayTasks.add(snapshot);
      }
      if (!d.state.consumedMs.containsKey(task.id)) d.state.consumedMs.put(task.id, 0L);
      d.state.splitPartIndex.put(task.id, partIndexForConsumed(task, d.state.consumed(task.id)));
    }
    d.schedule = replacement; d.retiredMinutes = retired;
    d.state.splitResumeTaskId = null; d.state.splitResumePart = -1;
    d.state.splitBreakRemainingMs = 0L; d.state.splitBreakElapsedMs = 0L;
    if (d.state.phase == Phase.TRACKING) {
      normalizeActiveAfterEdit(d);
    } else if (d.state.phase == Phase.USER_LEFT && allTasksComplete(d)) {
      d.state.phase = Phase.COMPLETED; d.state.activeId = null;
      d.state.unresolvedUserLeft = false; d.state.completedAt = d.state.lastSettleWall;
    }
    addAdjustment(d.state, adjustment);
    return Operation.ok(successMessage);
  }

  // ---------------------------------------------------------------- history

  public static void updateTodayRecord(Data d, TimeZone tz) {
    if (d == null || d.state == null || d.state.dayStart <= 0L || d.state.dayTasks.isEmpty()) return;
    State s = d.state;
    DailyRecord record = new DailyRecord();
    record.dayStart = s.dayStart;
    record.recoveryMinutes = s.recoveredMinutes;
    record.finalized = s.dayFinalized;
    record.qualifying = s.phase == Phase.COMPLETED && !s.unresolvedUserLeft && allTasksComplete(d);
    for (DayTask snapshot : s.dayTasks) {
      DayTask task = snapshot.copy(); task.actualMs = s.consumed(task.id);
      if (s.dayFinalized && task.actualMs < task.plannedMinutes * MINUTE_MS) task.interrupted = true;
      record.tasks.add(task);
    }
    boolean unfinished = false;
    for (DayTask task : record.tasks)
      if (task.actualMs < task.plannedMinutes * MINUTE_MS) unfinished = true;
    record.userLeft = s.unresolvedUserLeft || s.phase == Phase.USER_LEFT || s.dayFinalized && unfinished;
    record.adjustments.addAll(s.adjustments);
    record.segments.clear();
    for (Segments.Segment segment : s.segments) record.segments.add(segment.copy());
    record.totalsOnly = s.segmentsLost;
    long actual = 0L;
    int planned = 0;
    for (DayTask task : record.tasks) {
      actual += task.actualMs;
      planned += task.plannedMinutes;
    }
    record.completionPercent = planned <= 0 ? 0
        : (int) Math.min(100L, Math.max(0L, Math.round(100.0 * actual / (planned * MINUTE_MS))));
    int replace = -1;
    for (int i = 0; i < d.history.size(); i++)
      if (sameLocalDay(d.history.get(i).dayStart, record.dayStart, tz)) { replace = i; break; }
    if (replace >= 0) d.history.set(replace, record); else d.history.add(record);
    Collections.sort(d.history, new Comparator<DailyRecord>() {
      @Override public int compare(DailyRecord a, DailyRecord b) {
        return a.dayStart < b.dayStart ? -1 : a.dayStart == b.dayStart ? 0 : 1;
      }
    });
    int retention = d.settings == null ? 14 : d.settings.retentionDays;
    if (retention <= 0) retention = 3660;          // 0 = keep forever, hard-capped
    if (retention > 3660) retention = 3660;
    int ds = d.settings == null ? 0 : d.settings.dayStartMinutes;
    long today = startOfDay(s.lastSettleWall > 0L ? s.lastSettleWall : record.dayStart, tz, ds);
    Calendar c = Calendar.getInstance(tz); c.setTimeInMillis(today); c.add(Calendar.DAY_OF_YEAR, -(retention - 1));
    long keepFrom = c.getTimeInMillis();
    for (int i = d.history.size() - 1; i >= 0; i--) {
      if (d.history.get(i).dayStart < keepFrom) d.history.remove(i);
    }
    while (d.history.size() > retention) d.history.remove(0);
  }

  private static boolean sameLocalDay(long a, long b, TimeZone tz) {
    Calendar ca = Calendar.getInstance(tz); ca.setTimeInMillis(a);
    Calendar cb = Calendar.getInstance(tz); cb.setTimeInMillis(b);
    return ca.get(Calendar.ERA) == cb.get(Calendar.ERA)
        && ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR)
        && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR);
  }

  /** Streak bucketed at midnight. Prefer {@link #visibleStreak(List, TimeZone, long, int)}. */
  public static int visibleStreak(List<DailyRecord> history, TimeZone tz, long now) {
    return visibleStreak(history, tz, now, 0);
  }

  /**
   * Streak bucketed at the configured day start, matching how days are opened/settled.
   * Uses raw local-date comparison against records (a record's dayStart is a boundary
   * instant in the zone that created it), so a history written under a different
   * dayStartMinutes setting still merges by wall date instead of duplicating entries.
   */
  public static int visibleStreak(List<DailyRecord> history, TimeZone tz, long now, int dayStartMinutes) {
    if (history == null || history.isEmpty()) return 0;
    long expected = startOfDay(now, tz, dayStartMinutes);
    DailyRecord today = recordForDay(history, expected, tz);
    // An unresolved User Left breaks the streak immediately. An unfinished but still-live
    // day does not erase the run earned on the preceding completed days.
    if (today != null && today.userLeft && !today.qualifying) return 0;
    if (today == null || !today.qualifying) {
      Calendar c = Calendar.getInstance(tz); c.setTimeInMillis(expected); c.add(Calendar.DAY_OF_YEAR, -1);
      expected = c.getTimeInMillis();
    }

    int count = 0;
    while (true) {
      DailyRecord record = recordForDay(history, expected, tz);
      if (record == null || !record.qualifying) break;
      count++;
      Calendar c = Calendar.getInstance(tz); c.setTimeInMillis(expected); c.add(Calendar.DAY_OF_YEAR, -1);
      expected = c.getTimeInMillis();
    }
    return count >= 3 ? count : 0;
  }

  private static DailyRecord recordForDay(List<DailyRecord> history, long day, TimeZone tz) {
    for (int i = history.size() - 1; i >= 0; i--) {
      DailyRecord record = history.get(i);
      if (sameLocalDay(record.dayStart, day, tz)) return record;
    }
    return null;
  }

  // ---------------------------------------------------------------- validation/helpers

  /**
   * Structural validation for decode/import. Settings are deliberately tolerant: every
   * settings field degrades to a safe in-engine default or clamp when out of range
   * (dayStartMinutes/retentionDays are clamped at use; ids fall back via the resolve*
   * helpers), so only the one field whose wrong value changes engine semantics rather
   * than presentation is rejected: an unknown dayMode. Absent settings are valid
   * (legacy payloads default to STRICT).
   */
  public static boolean validSchedule(Data d) {
    if (d == null || d.schedule == null || d.schedule.tasks.isEmpty()
        || d.schedule.tasks.size() > MAX_TASKS || d.schedule.other() == null
        || d.retiredMinutes < 0) return false;
    if (d.settings != null && d.settings.dayMode != null
        && !Settings.MODE_STRICT.equals(d.settings.dayMode)
        && !Settings.MODE_FLEXIBLE.equals(d.settings.dayMode)) return false;
    long scheduled = 0L;
    for (Task task : d.schedule.tasks) scheduled += task.durationMinutes;
    if (scheduled + d.retiredMinutes != DAY_MINUTES) return false;
    Set<String> ids = new HashSet<String>();
    for (Task task : d.schedule.tasks) {
      if (task.id == null || task.id.length() == 0 || !ids.add(task.id)) return false;
      if (task.name == null || task.name.trim().length() == 0) return false;
      if (task.durationMinutes < 1 || task.durationMinutes > DAY_MINUTES) return false;
      if (task.icon < 0 || task.icon > 4) return false;
      if (task.partsMinutes == null || task.partsMinutes.length < 1
          || task.partsMinutes.length > MAX_SPLIT_PARTS) return false;
      long sum = 0L;
      for (int part : task.partsMinutes) { if (part < 1 || part > DAY_MINUTES) return false; sum += part; }
      if (sum != task.durationMinutes) return false;
      if (task.intervalMinutes < 0 || task.intervalMinutes > 240) return false;
      if (task.automaticTransitions && task.partsMinutes.length < 2) return false;
      if (task.id.equals(d.schedule.otherId) && (task.partsMinutes.length > 1
          || task.automaticTransitions || task.intervalMinutes > 0)) return false;
    }
    return true;
  }

  private static void normalizeActiveAfterEdit(Data d) {
    State s = d.state;
    if (s.phase != Phase.TRACKING) return;
    Task active = d.schedule.find(s.activeId);
    if (active != null && !isComplete(d, active.id)) return;
    Task other = d.schedule.other();
    if (other != null && !isComplete(d, other.id)) {
      s.activeId = other.id;
      s.splitResumeTaskId = null; s.splitResumePart = -1;
      s.splitBreakRemainingMs = 0L; s.splitBreakElapsedMs = 0L;
    } else if (allTasksComplete(d)) {
      s.phase = Phase.COMPLETED; s.activeId = null; s.completedAt = s.lastSettleWall;
    } else {
      s.phase = Phase.USER_LEFT; s.activeId = null; s.unresolvedUserLeft = true;
    }
  }

  private static void adjustDayTask(State s, String id, int delta) {
    for (DayTask t : s.dayTasks) if (id.equals(t.id)) {
      t.plannedMinutes = Math.max(1, t.plannedMinutes + delta); return;
    }
  }

  private static void setDayTaskPlanned(State s, String id, int minutes) {
    for (DayTask t : s.dayTasks) if (id.equals(t.id)) {
      t.plannedMinutes = Math.max(0, minutes); return;
    }
  }

  private static void addAdjustment(State s, String text) {
    if (text != null && text.length() > 0) s.adjustments.add(text);
    if (s.adjustments.size() > 50) s.adjustments.remove(0);
  }

  private static String join(List<String> values, String delimiter) {
    StringBuilder b = new StringBuilder();
    for (String value : values) { if (b.length() > 0) b.append(delimiter); b.append(value); }
    return b.toString();
  }

  public static int totalPlannedMinutes(Data d) {
    return d == null ? 0 : d.schedule.totalMinutes() + d.retiredMinutes;
  }
}
