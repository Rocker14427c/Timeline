import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Pure-JVM regression tests for the dynamic schedule, split and recovery rules. */
public final class RoutineEngineTest {
  private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
  private static final long MIN = RoutineEngine.MINUTE_MS;
  private static int assertions;

  public static void main(String[] args) throws Exception {
    defaultsAndMidnight();
    timestampAndRebootSettlement();
    timezoneChangeReanchorsWithoutResettingProgress();
    clockChangeReanchorsMidnightAndHistory();
    borrowingPreservesElapsed();
    returnedTimeNeverReopensCompletedTasks();
    zeroMinuteDeletionCanUseCompletedRecipient();
    addDeleteAndHistorySnapshot();
    unfinishedDayIsFinalizedAndHistoryIsBounded();
    splitTransitionsUseOtherBudget();
    splitIntervalCannotResumePastOtherExhaustion();
    splitIntervalsValidateOtherAvailability();
    splitIntervalReservationsFollowProgressAndEdits();
    allocationChangesNormalizeAnExhaustedActiveTask();
    recoveryIsAtomicAndClearsUserLeftOnlyWhenFunded();
    customPresetsAndRestore();
    restoreDefaultsPreservesElapsedBudget();
    streakThreshold();
    settingsOperations();
    archiveAndRestoreRoundTrip();
    appearanceAndDayClosed();
    System.out.println("RoutineEngine: " + assertions + " assertions passed");
  }

  private static void defaultsAndMidnight() throws Exception {
    Data d = RoutineEngine.freshData(time("2026-01-01 14:00"), UTC);
    String[] names = { "Walk", "Study", "Eat", "Sleep", "Other" };
    int[] icons = { RoutineEngine.ICON_WALK, RoutineEngine.ICON_STUDY,
        RoutineEngine.ICON_EAT, RoutineEngine.ICON_SLEEP, RoutineEngine.ICON_OTHER };
    int[] minutes = { 30, 900, 30, 360, 120 };
    eq(d.schedule.tasks.size(), 5, "five original tasks");
    for (int i = 0; i < names.length; i++) {
      Task task = d.schedule.tasks.get(i);
      eq(task.name, names[i], "default name/order " + i);
      eq(task.icon, icons[i], "default icon " + i);
      eq(task.durationMinutes, minutes[i], "default duration " + i);
      check(!task.isSplit() && !task.automaticTransitions && task.intervalMinutes == 0,
          "default split settings " + i);
    }
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "default schedule exactly 24 hours");
    // Behaviour change (†5), documented in docs/IMPROVEMENT_PLAN.md §d: first launch now
    // opens the current local day immediately. The elapsed pre-install span (14 h) is
    // charged to the fallback activity via the reboot-downtime rule, which fills Other's
    // 2 h budget and — in Strict mode — ends the day in USER_LEFT (recoverable).
    eq(d.state.phase, Phase.USER_LEFT, "first install tracks immediately (pre-install span charged to fallback)");
    eq(d.state.dayStart, time("2026-01-01 00:00"), "the current local day opens at install");
    eq(d.state.consumed("other"), 120 * MIN, "pre-install span is capped at the fallback budget");
    check(RoutineEngine.segmentsConsistent(d), "segment chain covers the pre-install span");
    long midnight = time("2026-01-02 00:00");
    RoutineEngine.settle(d, midnight, midnight, false, UTC);
    eq(d.state.phase, Phase.TRACKING, "tracking starts at midnight");
    eq(d.state.activeId, "sleep", "Sleep starts first");
    eq(d.state.consumed("sleep"), 0L, "Sleep starts from zero");
  }

  private static void timestampAndRebootSettlement() throws Exception {
    long midnight = time("2026-01-02 00:00");
    Data d = running(midnight);
    RoutineEngine.settle(d, midnight + 50 * MIN, midnight + 50 * MIN, false, UTC);
    eq(d.state.consumed("sleep"), 50 * MIN, "ordinary timestamp gap is charged to the active task");
    eq(d.state.consumed("other"), 0L, "ordinary gap does not borrow reboot downtime to Other");

    Data reboot = running(midnight);
    long rebootWall = midnight + 20 * MIN;
    RoutineEngine.settle(reboot, rebootWall, 1_000L, true, UTC);
    eq(reboot.state.consumed("sleep"), 0L, "reboot downtime preserves active-task progress");
    eq(reboot.state.consumed("other"), 20 * MIN, "reboot downtime is charged to Other");
    eq(reboot.state.activeId, "sleep", "previous active task resumes after reboot");
    RoutineEngine.settle(reboot, rebootWall + 5 * MIN, 5 * MIN + 1_000L, false, UTC);
    eq(reboot.state.consumed("sleep"), 5 * MIN, "active task accrues again after reboot recovery");

    Data acrossMidnight = running(midnight);
    long nextMidnight = acrossMidnight.state.nextMidnight;
    RoutineEngine.settle(acrossMidnight, nextMidnight + 30 * MIN, 2_000L, true, UTC);
    eq(acrossMidnight.state.dayStart, nextMidnight, "reboot crossing midnight starts the new local day");
    eq(acrossMidnight.state.phase, Phase.TRACKING, "new day remains available after reboot");
    eq(acrossMidnight.state.activeId, "sleep", "new day restarts with Sleep after reboot");
    eq(acrossMidnight.state.consumed("sleep"), 0L, "new-day Sleep is not charged for boot downtime");
    eq(acrossMidnight.state.consumed("other"), 30 * MIN, "post-midnight downtime uses the new Other budget");
  }

  private static void timezoneChangeReanchorsWithoutResettingProgress() throws Exception {
    long midnight = time("2026-01-02 00:00");
    Data d = running(midnight);
    RoutineEngine.settle(d, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);

    TimeZone west = TimeZone.getTimeZone("GMT-08:00");
    RoutineEngine.Result result = RoutineEngine.onTimezoneChanged(d,
        midnight + 20 * MIN, midnight + 20 * MIN, west);
    long newDayStart = time("2026-01-01 08:00");
    eq(d.state.dayStart, newDayStart, "timezone change reanchors the current local day");
    eq(d.state.nextMidnight, time("2026-01-02 08:00"), "timezone change reanchors next midnight");
    eq(d.state.phase, Phase.TRACKING, "timezone change does not reset the tracking phase");
    eq(d.state.activeId, "sleep", "timezone change preserves the active task");
    eq(d.state.consumed("sleep"), 20 * MIN, "timezone change settles elapsed progress exactly once");
    // (†5) fallout: the pre-install day (install landed 1 ms before midnight) is now recorded
    // too, so today's-row uniqueness is asserted by targeting the row instead of the size.
    int todayRows = 0;
    for (DailyRecord record : d.history) if (record.dayStart == newDayStart) todayRows++;
    eq(todayRows, 1, "timezone change replaces rather than duplicates today's history row");
    boolean todayFollows = false;
    for (DailyRecord record : d.history)
      if (record.dayStart == newDayStart) todayFollows = true;
    check(todayFollows, "today's history follows the new local-day anchor");
    check(result.visualChanged && result.stateChanged, "timezone change requests a synchronized repaint");
  }

  private static void clockChangeReanchorsMidnightAndHistory() throws Exception {
    long midnight = time("2026-01-02 00:00");
    Data backward = running(midnight);
    RoutineEngine.settle(backward, midnight + 10 * MIN,
        midnight + 10 * MIN, false, UTC);
    backward.state.nextMidnight = time("2026-01-03 06:00"); // stale boundary after a wall-clock adjustment
    long previousDate = time("2026-01-01 23:00");
    RoutineEngine.onTimeChanged(backward, previousDate, midnight + 11 * MIN, UTC);
    eq(backward.state.dayStart, time("2026-01-01 00:00"), "backward date change reanchors the unfinished local day");
    eq(backward.state.nextMidnight, midnight, "backward date change recalculates local midnight");
    eq(backward.state.consumed("sleep"), 10 * MIN, "backward wall-clock adjustment does not subtract progress");
    // (†5) fallout: assert the reanchored row is unique and present (extra pre-install rows ok).
    int reanchoredRows = 0;
    for (DailyRecord record : backward.history)
      if (record.dayStart == time("2026-01-01 00:00")) reanchoredRows++;
    eq(reanchoredRows, 1, "backward date change replaces the current history row");
    boolean reanchoredFound = false;
    for (DailyRecord record : backward.history)
      if (record.dayStart == time("2026-01-01 00:00")) reanchoredFound = true;
    check(reanchoredFound, "current history follows the reanchored date");

    Data forward = running(midnight);
    RoutineEngine.settle(forward, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);
    long nextMidnight = forward.state.nextMidnight;
    RoutineEngine.onTimeChanged(forward, nextMidnight + 5 * MIN,
        nextMidnight + 5 * MIN, UTC);
    eq(forward.state.dayStart, nextMidnight, "forward date change settles at the crossed midnight");
    eq(forward.state.phase, Phase.TRACKING, "forward date change starts the new tracking day");
    eq(forward.state.consumed("sleep"), 5 * MIN, "post-midnight time accrues to the new day");
    // (†5) fallout: presence-based assertions (an extra pre-install day row may exist).
    DailyRecord priorDay = null;
    DailyRecord newDay = null;
    for (DailyRecord record : forward.history) {
      if (record.dayStart == midnight) priorDay = record;
      if (record.dayStart == nextMidnight) newDay = record;
    }
    check(priorDay != null, "prior day remains in history after the date change");
    check(priorDay != null && priorDay.finalized, "prior day is finalized at the crossed midnight");
    check(newDay != null, "new day is recorded after the date change");
  }

  private static void borrowingPreservesElapsed() throws Exception {
    long midnight = time("2026-01-02 00:00");
    Data d = running(midnight);
    RoutineEngine.settle(d, midnight + 60 * MIN, midnight + 60 * MIN, false, UTC);
    long sleepElapsed = d.state.consumed("sleep");
    Operation op = RoutineEngine.editTask(d, "sleep", "Sleep", RoutineEngine.ICON_SLEEP,
        390, "other", midnight + 60 * MIN, midnight + 60 * MIN, UTC);
    check(op.ok, "increase active task duration");
    eq(d.schedule.find("sleep").durationMinutes, 390, "sleep gains 30m");
    eq(d.schedule.find("other").durationMinutes, 90, "Other lends 30m");
    eq(d.state.consumed("sleep"), sleepElapsed, "active elapsed time is not restarted");
    eq(RoutineEngine.remainingMs(d, "sleep"), 330 * MIN, "active remaining time recalculated");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "borrow keeps exact day total");
    check(RoutineEngine.validSchedule(d), "edited schedule valid");

    Operation tooMuch = RoutineEngine.editTask(d, "study", "Study", RoutineEngine.ICON_STUDY,
        1100, "other", midnight + 60 * MIN, midnight + 60 * MIN, UTC);
    check(!tooMuch.ok, "insufficient donor rejected");
    eq(d.schedule.find("study").durationMinutes, 900, "failed borrow is atomic");

    Operation elapsed = RoutineEngine.editTask(d, "sleep", "Sleep", RoutineEngine.ICON_SLEEP,
        59, "other", midnight + 60 * MIN, midnight + 60 * MIN, UTC);
    check(!elapsed.ok, "duration cannot be reduced below elapsed time");
    eq(d.state.consumed("sleep"), sleepElapsed, "failed edit preserves elapsed time");
  }

  private static void returnedTimeNeverReopensCompletedTasks() throws Exception {
    long midnight = time("2026-01-02 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "other", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 120 * MIN, midnight + 120 * MIN, false, UTC);
    eq(d.state.phase, Phase.USER_LEFT, "Other is complete before time is returned");
    Operation edit = RoutineEngine.editTask(d, "study", "Study", RoutineEngine.ICON_STUDY,
        899, "other", midnight + 120 * MIN, midnight + 120 * MIN, UTC);
    check(!edit.ok, "duration decrease cannot return minutes to a completed task");
    eq(d.schedule.find("study").durationMinutes, 900, "rejected return preserves source duration");
    check(RoutineEngine.isComplete(d, "other"), "completed Other stays completed after rejected edit");
    Operation delete = RoutineEngine.deleteTask(d, "study", "other",
        midnight + 120 * MIN, midnight + 120 * MIN, UTC);
    check(!delete.ok, "deletion cannot return minutes to a completed task");
    check(d.schedule.find("study") != null, "rejected deletion preserves the task");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "rejected returns preserve the 24-hour budget");
  }

  private static void zeroMinuteDeletionCanUseCompletedRecipient() throws Exception {
    long midnight = time("2026-01-02 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "other", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 120 * MIN, midnight + 120 * MIN, false, UTC);
    eq(d.state.phase, Phase.USER_LEFT, "Other is exhausted before zero-minute deletion");
    d.state.setConsumed("walk", 30 * MIN - 30_000L);
    d.state.setConsumed("study", 900 * MIN);
    d.state.setConsumed("eat", 30 * MIN);
    d.state.setConsumed("sleep", 360 * MIN);
    Operation removed = RoutineEngine.deleteTask(d, "walk", "other",
        midnight + 120 * MIN, midnight + 120 * MIN, UTC);
    check(removed.ok, "near-complete task can be deleted when no whole allocation is returned");
    eq(d.retiredMinutes, 30, "deleted task remains budgeted as elapsed retired time");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "zero-minute deletion preserves the daily budget");
    eq(d.state.phase, Phase.COMPLETED, "removing the last unfinished task resolves User Left");
    check(!d.state.unresolvedUserLeft, "completed schedule clears unresolved User Left");
  }

  private static void addDeleteAndHistorySnapshot() throws Exception {
    long midnight = time("2026-01-03 00:00");
    Data d = running(midnight);
    Operation added = RoutineEngine.addTask(d, "Meditate", RoutineEngine.ICON_STUDY,
        30, "other", midnight, midnight, UTC);
    check(added.ok, "add task borrows from Other");
    Task meditate = d.schedule.tasks.get(d.schedule.tasks.size() - 1);
    eq(meditate.name, "Meditate", "new task name");
    eq(d.schedule.find("other").durationMinutes, 90, "Other reduced for new task");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "add preserves 24-hour total");

    RoutineEngine.select(d, meditate.id, midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);
    Operation removed = RoutineEngine.deleteTask(d, meditate.id, "other",
        midnight + 10 * MIN, midnight + 10 * MIN, UTC);
    check(removed.ok, "delete active task succeeds");
    eq(d.state.consumed(meditate.id), 10 * MIN, "deleted task elapsed history retained");
    eq(d.state.activeId, "other", "deleting active task hands off to Other");
    eq(d.schedule.totalMinutes() + d.retiredMinutes, 1440, "delete preserves current 24-hour budget");
    RoutineEngine.updateTodayRecord(d, UTC);
    // (†5) fallout: pick today's row explicitly (an extra pre-install day row may precede it).
    DailyRecord record = null;
    for (DailyRecord candidate : d.history) if (candidate.dayStart == midnight) record = candidate;
    check(record != null, "current day has a history snapshot");
    if (record == null) return;
    boolean found = false;
    for (com.timeline24.tracker.core.RoutineEngine.DayTask task : record.tasks) {
      if (task.id.equals(meditate.id)) {
        found = true; eq(task.name, "Meditate", "deleted name retained in history");
        eq(task.actualMs, 10 * MIN, "deleted actual duration retained");
      }
    }
    check(found, "deleted task remains in daily history snapshot");

    long nextMidnight = d.state.nextMidnight;
    RoutineEngine.settle(d, nextMidnight, nextMidnight, false, UTC);
    eq(d.retiredMinutes, 0, "retired elapsed allocation rolls into next day");
    eq(d.schedule.totalMinutes(), 1440, "next day's schedule remains exactly 24 hours");
    check(d.schedule.find(meditate.id) == null, "deleted task stays deleted next day");
  }

  private static void unfinishedDayIsFinalizedAndHistoryIsBounded() throws Exception {
    long midnight = time("2026-01-08 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "study", midnight, midnight, UTC);
    long nextMidnight = d.state.nextMidnight;
    RoutineEngine.settle(d, nextMidnight, nextMidnight, false, UTC);
    DailyRecord yesterday = null;
    for (DailyRecord record : d.history)
      if (record.dayStart == midnight) yesterday = record;
    check(yesterday != null, "previous day is saved to history at rollover");
    check(yesterday.finalized && yesterday.userLeft && !yesterday.qualifying,
        "unfinished finalized day is recorded as unresolved and non-qualifying");
    boolean interrupted = false;
    for (com.timeline24.tracker.core.RoutineEngine.DayTask task : yesterday.tasks)
      if (task.id.equals("sleep")) interrupted = task.interrupted;
    check(interrupted, "unfinished task is marked interrupted in history");

    // Behaviour change (†10), documented in docs/IMPROVEMENT_PLAN.md §d: the fixed 14-day
    // bound is replaced by the history-retention setting (30/90/365/forever, default 30).
    long today = time("2026-01-20 00:00");
    Data bounded = running(today);
    eq(bounded.settings.retentionDays, 30, "default history retention is 30 days");
    bounded.history.clear(); // deterministic rows only (the pre-install day row is irrelevant here)
    for (int i = 0; i < 35; i++) {
      DailyRecord record = new DailyRecord(); record.dayStart = today - (35L - i) * 24L * 60L * MIN;
      bounded.history.add(record);
    }
    RoutineEngine.updateTodayRecord(bounded, UTC);
    eq(bounded.history.size(), 30, "history retains no more than the retention window");
    eq(bounded.history.get(0).dayStart, today - 29L * 24L * 60L * MIN,
        "history cutoff includes today and the prior 29 days");
    bounded.settings.retentionDays = 7;
    RoutineEngine.updateTodayRecord(bounded, UTC);
    eq(bounded.history.size(), 7, "retention setting prunes history to 7 days");
    bounded.settings.retentionDays = 0;
    for (int i = 0; i < 40; i++) {
      DailyRecord record = new DailyRecord(); record.dayStart = today - (60L - i) * 24L * 60L * MIN;
      bounded.history.add(record);
    }
    RoutineEngine.updateTodayRecord(bounded, UTC);
    check(bounded.history.size() > 30, "forever retention keeps every recorded day");
  }

  private static void splitTransitionsUseOtherBudget() throws Exception {
    long midnight = time("2026-01-04 00:00");
    Data d = running(midnight);
    Operation split = RoutineEngine.configureSplit(d, "eat", new int[] { 10, 10, 10 },
        5, true, midnight, midnight, UTC);
    check(split.ok, "three-part eating split accepted");
    RoutineEngine.select(d, "eat", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);
    eq(d.state.activeId, "other", "part 1 switches to Other");
    eq(d.state.splitResumeTaskId, "eat", "split resume is persisted");
    eq(RoutineEngine.splitPartStatus(d, "eat", 0), 2, "first part complete during break");
    eq(RoutineEngine.splitPartStatus(d, "eat", 1), 0, "second part upcoming during break");
    RoutineEngine.settle(d, midnight + 15 * MIN, midnight + 15 * MIN, false, UTC);
    eq(d.state.activeId, "eat", "part 2 resumes automatically");
    eq(RoutineEngine.currentPartIndex(d, "eat"), 1, "part index advances");
    eq(d.state.consumed("other"), 5 * MIN, "first interval deducted from Other");

    RoutineEngine.settle(d, midnight + 25 * MIN, midnight + 25 * MIN, false, UTC);
    eq(d.state.activeId, "other", "second split interval starts");
    RoutineEngine.settle(d, midnight + 30 * MIN, midnight + 30 * MIN, false, UTC);
    eq(d.state.activeId, "eat", "part 3 resumes automatically");
    eq(d.state.consumed("other"), 10 * MIN, "both intervals are charged to Other");
    RoutineEngine.settle(d, midnight + 40 * MIN, midnight + 40 * MIN, false, UTC);
    eq(d.state.consumed("eat"), 30 * MIN, "part durations total parent allocation");
    eq(d.state.activeId, "other", "completed split task follows default Other fallback");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "split intervals do not extend the daily allocation");
  }

  private static void splitIntervalCannotResumePastOtherExhaustion() throws Exception {
    long midnight = time("2026-01-04 00:00");
    Data d = running(midnight);
    check(RoutineEngine.editTask(d, "other", "Other", RoutineEngine.ICON_OTHER,
        7, "study", midnight, midnight, UTC).ok, "shrink Other to a small interval budget");
    check(RoutineEngine.configureSplit(d, "eat", new int[] { 10, 20 },
        5, true, midnight, midnight, UTC).ok, "one five-minute split interval fits");
    RoutineEngine.select(d, "other", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 2 * MIN, midnight + 2 * MIN, false, UTC);
    eq(d.state.consumed("other"), 2 * MIN, "Other has five minutes left before the split");
    RoutineEngine.select(d, "eat", midnight + 2 * MIN, midnight + 2 * MIN, UTC);
    RoutineEngine.settle(d, midnight + 12 * MIN, midnight + 12 * MIN, false, UTC);
    eq(d.state.activeId, "other", "split enters Other for its interval");
    RoutineEngine.settle(d, midnight + 17 * MIN, midnight + 17 * MIN, false, UTC);
    eq(d.state.phase, Phase.USER_LEFT, "exhausting Other at interval end ends the day");
    eq(d.state.activeId, null, "split task is not resumed beyond Other's allocation");
  }

  private static void splitIntervalsValidateOtherAvailability() throws Exception {
    long midnight = time("2026-01-05 00:00");
    Data d = running(midnight);
    Operation changeOther = RoutineEngine.editTask(d, "other", "Other", RoutineEngine.ICON_OTHER,
        5, "study", midnight, midnight, UTC);
    check(changeOther.ok, "shrink Other while returning time to Study");
    Operation split = RoutineEngine.configureSplit(d, "eat", new int[] { 10, 10, 10 },
        3, true, midnight, midnight, UTC);
    check(!split.ok, "split break budget cannot exceed Other's remaining time");
    check(!d.schedule.find("eat").isSplit(), "invalid split is not partially applied");
    check(RoutineEngine.validSchedule(d), "failed split leaves valid allocation");
  }

  private static void splitIntervalReservationsFollowProgressAndEdits() throws Exception {
    long midnight = time("2026-01-05 00:00");
    Data cancelled = running(midnight);
    check(RoutineEngine.configureSplit(cancelled, "eat", new int[] { 10, 10, 10 },
        10, true, midnight, midnight, UTC).ok, "split plan reserves both automatic intervals");
    RoutineEngine.select(cancelled, "eat", midnight, midnight, UTC);
    RoutineEngine.settle(cancelled, midnight + 12 * MIN, midnight + 12 * MIN, false, UTC);
    eq(cancelled.state.consumed("other"), 2 * MIN, "first split interval has partially elapsed");
    RoutineEngine.select(cancelled, "study", midnight + 12 * MIN, midnight + 12 * MIN, UTC);
    eq(cancelled.state.splitResumeTaskId, null, "manual task switch cancels the pending split interval");
    Operation shrinkAfterCancel = RoutineEngine.editTask(cancelled, "other", "Other",
        RoutineEngine.ICON_OTHER, 12, "study", midnight + 12 * MIN, midnight + 12 * MIN, UTC);
    check(shrinkAfterCancel.ok, "only the later split interval remains reserved after cancellation");
    eq(cancelled.schedule.find("other").durationMinutes, 12,
        "unused remainder of the cancelled interval can be reallocated");
    eq(RoutineEngine.totalPlannedMinutes(cancelled), 1440, "cancelled interval edit preserves daily budget");

    Data changed = running(midnight + 24L * 60L * MIN);
    check(RoutineEngine.editTask(changed, "other", "Other", RoutineEngine.ICON_OTHER,
        21, "study", changed.state.dayStart, changed.state.lastSettleWall, UTC).ok,
        "create a limited Other budget for the interval edit regression");
    long day2 = changed.state.dayStart;
    check(RoutineEngine.configureSplit(changed, "eat", new int[] { 10, 10, 10 },
        10, true, day2, day2, UTC).ok, "original split interval fits the limited budget");
    RoutineEngine.select(changed, "eat", day2, day2, UTC);
    RoutineEngine.settle(changed, day2 + 20 * MIN, day2 + 20 * MIN, false, UTC);
    eq(changed.state.consumed("other"), 10 * MIN, "first interval has been fully consumed");
    check(RoutineEngine.configureSplit(changed, "eat", new int[] { 10, 10, 10 },
        5, true, day2 + 20 * MIN, day2 + 20 * MIN, UTC).ok,
        "new interval length is checked against only future split transitions");
    check(RoutineEngine.savePreset(changed, "Short break").ok,
        "preset captures a replacement split interval");
    check(RoutineEngine.configureSplit(changed, "eat", new int[] { 10, 10, 10 },
        10, true, day2 + 20 * MIN, day2 + 20 * MIN, UTC).ok,
        "current schedule can restore the longer interval while Other has room");
    check(RoutineEngine.loadPreset(changed, "Short break", day2 + 20 * MIN,
        day2 + 20 * MIN, UTC).ok,
        "loading the shorter-interval preset preserves only its future reservation");
    Operation overShrink = RoutineEngine.editTask(changed, "other", "Other",
        RoutineEngine.ICON_OTHER, 10, "study", day2 + 20 * MIN, day2 + 20 * MIN, UTC);
    check(!overShrink.ok, "Other cannot be reduced below the one future five-minute interval");
    eq(changed.schedule.find("other").durationMinutes, 21,
        "rejected interval donor edit leaves Other unchanged");
  }

  private static void allocationChangesNormalizeAnExhaustedActiveTask() throws Exception {
    long midnight = time("2026-01-05 00:00");
    Data added = running(midnight);
    check(RoutineEngine.editTask(added, "other", "Other", RoutineEngine.ICON_OTHER,
        2, "study", midnight, midnight, UTC).ok,
        "small Other allocation makes the last-minute donation reproducible");
    RoutineEngine.select(added, "other", midnight, midnight, UTC);
    RoutineEngine.settle(added, midnight + MIN, midnight + MIN, false, UTC);
    check(RoutineEngine.addTask(added, "Buffer", RoutineEngine.ICON_STUDY,
        1, "other", midnight + MIN, midnight + MIN, UTC).ok,
        "new task can borrow Other's final unelapsed minute");
    eq(added.state.phase, Phase.USER_LEFT,
        "donating the active Other task's last minute immediately locks the day");
    eq(added.state.activeId, null, "exhausted active Other does not remain selected");

    Data recovered = running(midnight + 24L * 60L * MIN);
    long day2 = recovered.state.dayStart;
    check(RoutineEngine.editTask(recovered, "other", "Other", RoutineEngine.ICON_OTHER,
        1, "study", day2, day2, UTC).ok,
        "Other keeps one minute allocated so recovery must draw from Study");
    RoutineEngine.select(recovered, "study", day2, day2, UTC);
    RoutineEngine.settle(recovered, day2 + 1018 * MIN, day2 + 1018 * MIN, false, UTC);
    Operation shift = RoutineEngine.recover(recovered, "walk", 1, Arrays.asList("study"),
        day2 + 1018 * MIN, day2 + 1018 * MIN, UTC);
    check(shift.ok, "recovery may borrow the active task's final unelapsed minute");
    eq(recovered.state.phase, Phase.TRACKING, "recovery keeps the remaining day trackable");
    eq(recovered.state.activeId, "other",
        "recovery immediately falls back when its active donor becomes complete");
    check(RoutineEngine.isComplete(recovered, "study"), "active donor is completed by the change");
    eq(RoutineEngine.totalPlannedMinutes(recovered), 1440, "both changes preserve the 24-hour budget");
  }

  private static void recoveryIsAtomicAndClearsUserLeftOnlyWhenFunded() throws Exception {
    long midnight = time("2026-01-06 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "other", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 120 * MIN, midnight + 120 * MIN, false, UTC);
    eq(d.state.phase, Phase.USER_LEFT, "Other exhaustion sets User Left");
    int studyBefore = d.schedule.find("study").durationMinutes;
    Operation previewFailure = RoutineEngine.previewRecovery(d, "walk", 20, new ArrayList<String>(),
        midnight + 120 * MIN, midnight + 120 * MIN, UTC);
    check(!previewFailure.ok, "preview rejects recovery without donors");
    eq(d.state.phase, Phase.USER_LEFT, "preview does not clear User Left");
    eq(d.schedule.find("study").durationMinutes, studyBefore, "preview does not change donor allocation");

    Operation unfunded = RoutineEngine.recover(d, "walk", 20, new ArrayList<String>(),
        midnight + 120 * MIN, midnight + 120 * MIN, UTC);
    check(!unfunded.ok, "recovery without donors is rejected");
    eq(d.state.phase, Phase.USER_LEFT, "unfunded recovery does not clear User Left");
    eq(d.schedule.find("study").durationMinutes, studyBefore, "failed recovery leaves donor unchanged");

    Operation preview = RoutineEngine.previewRecovery(d, "walk", 20, Arrays.asList("study"),
        midnight + 120 * MIN, midnight + 120 * MIN, UTC);
    check(preview.ok, "fully funded recovery can be previewed");
    check(preview.message.contains("Walk +20m") && preview.message.contains("Study -20m"),
        "preview shows the exact target and donor changes");
    eq(d.state.phase, Phase.USER_LEFT, "successful preview still leaves User Left untouched");
    eq(d.schedule.find("study").durationMinutes, studyBefore, "successful preview remains non-mutating");

    Operation recovered = RoutineEngine.recover(d, "walk", 20, Arrays.asList("study"),
        midnight + 120 * MIN, midnight + 120 * MIN, UTC);
    check(recovered.ok, "funded recovery accepted");
    eq(d.state.phase, Phase.TRACKING, "fully accounted recovery resumes tracker");
    eq(d.state.activeId, "walk", "recovery resumes the affected task");
    check(!d.state.unresolvedUserLeft, "recovery resolves User Left only after donor allocation");
    eq(d.schedule.find("walk").durationMinutes, 50, "affected task receives missed 20m");
    eq(d.schedule.find("study").durationMinutes, studyBefore - 20, "future donor loses 20m");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "recovery keeps the exact daily total");
    check(d.state.adjustments.size() > 0, "recovery adjustment recorded");
  }

  private static void customPresetsAndRestore() throws Exception {
    long midnight = time("2026-01-07 00:00");
    Data d = running(midnight);
    Operation edit = RoutineEngine.editTask(d, "study", "Focus", RoutineEngine.ICON_STUDY,
        14 * 60, "other", midnight, midnight, UTC);
    check(edit.ok, "custom schedule edit for preset");
    check(RoutineEngine.savePreset(d, "Workday").ok, "custom preset saved");
    check(RoutineEngine.editTask(d, "study", "Deep Work", RoutineEngine.ICON_STUDY,
        13 * 60, "other", midnight, midnight, UTC).ok, "second schedule edit");
    check(RoutineEngine.loadPreset(d, "Workday", midnight, midnight, UTC).ok, "custom preset loaded");
    eq(d.schedule.find("study").name, "Focus", "preset restores task name");
    eq(d.schedule.find("study").durationMinutes, 14 * 60, "preset restores allocation");
    check(RoutineEngine.validSchedule(d), "loaded preset remains valid");

    DailyRecord previous = new DailyRecord(); previous.dayStart = time("2026-01-06 00:00");
    d.history.add(previous);
    int historyCount = d.history.size();
    Operation restored = RoutineEngine.restoreDefaults(d, midnight, midnight, UTC);
    check(restored.ok, "built-in defaults restored");
    eq(d.history.size(), historyCount, "restore does not delete history");
    check(d.history.contains(previous), "restore retains the existing prior-day record");
    eq(d.presets.size(), 1, "restore does not delete custom presets");
    eq(d.schedule.tasks.get(0).name, "Walk", "built-in task order restored");
    eq(d.schedule.find("study").name, "Study", "built-in name restored");
    eq(d.schedule.find("study").durationMinutes, 900, "built-in duration restored");
    eq(d.schedule.find("other").durationMinutes, 120, "built-in Other restored");
  }

  private static void restoreDefaultsPreservesElapsedBudget() throws Exception {
    long midnight = time("2026-01-21 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "walk", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);
    Operation added = RoutineEngine.addTask(d, "Custom", RoutineEngine.ICON_STUDY,
        20, "other", midnight + 10 * MIN, midnight + 10 * MIN, UTC);
    check(added.ok, "custom task added before restoring defaults");
    Task custom = d.schedule.tasks.get(d.schedule.tasks.size() - 1);
    RoutineEngine.select(d, custom.id, midnight + 10 * MIN, midnight + 10 * MIN, UTC);
    RoutineEngine.settle(d, midnight + 15 * MIN, midnight + 15 * MIN, false, UTC);
    Operation removed = RoutineEngine.deleteTask(d, custom.id, "other",
        midnight + 15 * MIN, midnight + 15 * MIN, UTC);
    check(removed.ok, "partially elapsed custom task deleted before restore");
    eq(d.retiredMinutes, 5, "deleted task time is budgeted as retired");
    long walkElapsed = d.state.consumed("walk");
    long customElapsed = d.state.consumed(custom.id);

    Operation restored = RoutineEngine.restoreDefaults(d, midnight + 15 * MIN,
        midnight + 15 * MIN, UTC);
    check(restored.ok, "defaults restore succeeds with retired elapsed work");
    check(RoutineEngine.validSchedule(d), "restored schedule remains budget-valid");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "restore retains an exact 24-hour budget");
    eq(d.retiredMinutes, 5, "restore retains the removed task's elapsed budget");
    eq(d.schedule.find("other").durationMinutes, 115, "Other funds the retained retired minutes");
    eq(d.state.consumed("walk"), walkElapsed, "restore preserves default task progress");
    eq(d.state.consumed(custom.id), customElapsed, "restore preserves removed task progress");
    boolean customHistory = false;
    for (DayTask task : d.state.dayTasks) if (task.id.equals(custom.id)) {
      customHistory = true; eq(task.plannedMinutes, 5, "removed task's immutable history remains planned");
    }
    check(customHistory, "restore keeps the removed task in today's history");
  }

  private static void streakThreshold() throws Exception {
    List<DailyRecord> records = new ArrayList<DailyRecord>();
    long day = time("2026-01-01 00:00");
    for (int i = 0; i < 4; i++) {
      DailyRecord r = new DailyRecord(); r.dayStart = day + i * 24L * 60L * MIN; r.qualifying = true;
      records.add(r);
      if (i == 0) eq(RoutineEngine.visibleStreak(records, UTC, r.dayStart), 0, "one day does not show streak");
      if (i == 1) eq(RoutineEngine.visibleStreak(records, UTC, r.dayStart), 0, "two days do not show streak");
      if (i == 2) eq(RoutineEngine.visibleStreak(records, UTC, r.dayStart), 3, "three days start streak");
      if (i == 3) eq(RoutineEngine.visibleStreak(records, UTC, r.dayStart), 4, "four days extend streak");
    }
    records.get(3).qualifying = false;
    eq(RoutineEngine.visibleStreak(records, UTC, day + 3 * 24L * 60L * MIN), 3,
        "an unfinished current day preserves the previous completed streak");
    records.get(3).userLeft = true;
    eq(RoutineEngine.visibleStreak(records, UTC, day + 3 * 24L * 60L * MIN), 0,
        "unresolved User Left breaks the streak immediately");
  }

  private static void settingsOperations() throws Exception {
    long midnight = time("2026-03-02 00:00");
    Data d = running(midnight);
    long now = midnight + 60 * MIN;

    // Day mode: invalid rejected; switching is honest and reversible.
    check(!RoutineEngine.setDayMode(d, 7, now, now, UTC).ok, "unknown day mode rejected");
    check(RoutineEngine.setDayMode(d, RoutineEngine.MODE_FLEXIBLE_LOG, now, now, UTC).ok,
        "flexible mode accepted");
    eq(d.settings.dayMode, RoutineEngine.MODE_FLEXIBLE_LOG, "mode stored");
    check(RoutineEngine.setDayMode(d, RoutineEngine.MODE_STRICT_BUDGET, now, now, UTC).ok,
        "strict mode accepted");
    eq(d.settings.dayMode, RoutineEngine.MODE_STRICT_BUDGET, "mode restored");

    // Day start: validation + boundary follows.
    check(!RoutineEngine.setDayStartMinutes(d, 2000, now, now, UTC).ok, "invalid day start rejected");
    eq(d.settings.dayStartMinutes, 0, "day start unchanged after rejection");
    check(RoutineEngine.setDayStartMinutes(d, 22 * 60 + 30, now, now, UTC).ok, "day start accepted");
    eq(d.settings.dayStartMinutes, 22 * 60 + 30, "day start stored");
    check(d.state.nextMidnight > now, "next boundary is in the future after the change");

    // Retention: validation + immediate prune (choices are 30/90/365/forever).
    check(!RoutineEngine.setRetentionDays(d, 45).ok, "invalid retention rejected");
    check(!RoutineEngine.setRetentionDays(d, 7).ok, "7 days is not an offered window");
    for (int i = 0; i < 40; i++) {
      RoutineEngine.DailyRecord row = new RoutineEngine.DailyRecord();
      row.dayStart = midnight - i * 24L * 60 * MIN;
      row.finalized = true;
      d.history.add(row);
    }
    check(RoutineEngine.setRetentionDays(d, 30).ok, "retention 30 accepted");
    eq(d.settings.retentionDays, 30, "retention stored");
    check(d.history.size() <= 31, "history pruned to the retention window");

    // First activity: validation.
    check(!RoutineEngine.setFirstActivity(d, "missing").ok, "unknown first activity rejected");
    check(!RoutineEngine.setFirstActivity(d, d.schedule.otherId).ok,
        "fallback cannot be the first activity");
    check(RoutineEngine.setFirstActivity(d, "walk").ok, "first activity accepted");
    eq(d.settings.firstActivityId, "walk", "first activity stored");
  }

  private static void archiveAndRestoreRoundTrip() throws Exception {
    long midnight = time("2026-03-03 00:00");
    Data d = running(midnight);
    long now = midnight + 30 * MIN;
    RoutineEngine.select(d, "sleep", now, now, UTC);
    check(!RoutineEngine.archiveTask(d, "sleep", d.schedule.otherId, now, now, UTC).ok,
        "archiving the active task is rejected");
    Data d2 = running(midnight);
    long t2 = midnight + 5 * MIN;
    RoutineEngine.select(d2, "sleep", t2, t2, UTC);
    check(RoutineEngine.archiveTask(d2, "walk", d2.schedule.otherId, t2, t2, UTC).ok,
        "archive accepted when the task is inactive");
    eq(d2.schedule.find("walk"), null, "archived task left the schedule");
    eq(d2.archived.size(), 1, "archived task retained");
    check(RoutineEngine.unarchiveTask(d2, "walk", t2, t2, UTC).ok, "restore accepted");
    check(d2.schedule.find("walk") != null, "restore returned the task to the schedule");
    eq(d2.archived.size(), 0, "archive list empties after restore");
    int walkIndex = -1, otherIndex = -1;
    for (int i = 0; i < d2.schedule.tasks.size(); i++) {
      if ("walk".equals(d2.schedule.tasks.get(i).id)) walkIndex = i;
      if (d2.schedule.tasks.get(i).id.equals(d2.schedule.otherId)) otherIndex = i;
    }
    check(walkIndex >= 0 && walkIndex < otherIndex,
        "restored task lands before the fallback");
    check(!RoutineEngine.unarchiveTask(d2, "walk", t2, t2, UTC).ok,
        "restoring a live task is rejected");
  }

  private static void appearanceAndDayClosed() throws Exception {
    long midnight = time("2026-03-04 00:00");
    Data d = running(midnight);
    check(!RoutineEngine.updateAppearance(d, "missing", "star", 0xFFFF0000).ok,
        "appearance on a missing task rejected");
    check(RoutineEngine.updateAppearance(d, "study", "heart", 0xFF123456).ok,
        "appearance accepted");
    eq(d.schedule.find("study").iconKey, "heart", "icon key stored");
    eq(d.schedule.find("study").color, 0xFF123456, "colour stored");
    eq(d.schedule.find("study").icon, 4, "legacy family stays in sync");

    long beforeMidnight = time("2026-03-04 23:50");
    RoutineEngine.settle(d, beforeMidnight, beforeMidnight, false, UTC);
    RoutineEngine.Result result = RoutineEngine.settle(d,
        time("2026-03-05 00:10"), time("2026-03-05 00:10"), false, UTC);
    check(result.dayClosed, "crossing midnight reports the day close");
    boolean closedFinalized = false;
    for (RoutineEngine.DailyRecord row : d.history) {
      if (row.dayStart == time("2026-03-04 00:00") && row.finalized) closedFinalized = true;
    }
    check(closedFinalized, "the closed day is finalized in history");
  }

  private static Data running(long midnight) {
    Data d = RoutineEngine.freshData(midnight - 1, UTC);
    RoutineEngine.settle(d, midnight, midnight, false, UTC);
    return d;
  }

  private static long time(String value) throws Exception {
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
    format.setTimeZone(UTC); return format.parse(value).getTime();
  }

  private static void check(boolean value, String message) {
    assertions++; if (!value) throw new AssertionError(message);
  }
  private static void eq(Object actual, Object expected, String message) {
    assertions++; if (actual == null ? expected != null : !actual.equals(expected))
      throw new AssertionError(message + " (expected " + expected + ", got " + actual + ")");
  }
  private static void eq(long actual, long expected, String message) {
    assertions++; if (actual != expected) throw new AssertionError(message + " (expected " + expected + ", got " + actual + ")");
  }
  private static void eq(int actual, int expected, String message) {
    assertions++; if (actual != expected) throw new AssertionError(message + " (expected " + expected + ", got " + actual + ")");
  }
}
