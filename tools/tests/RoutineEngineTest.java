import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.Segments;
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
    streakRespectsConfiguredDayStart();
    scheduleValidationToleratesSettingsButRejectsUnknownDayMode();
    segmentLogCoversEveryElapsedMillisecond();
    userLeftGapsBecomeLeftSegments();
    rebootDowntimeIsRecordedAsBootSegment();
    segmentsSurviveDayRolloverIntoHistory();
    flexibleModeRunsOverTargetWithoutLeaving();
    flexibleModeStillHonoursSplitBreaks();
    configurableDayStartBoundaries();
    configurableFirstTaskAndFallback();
    invalidConfiguredRolesFallBackToScheduleOrder();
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
    // Plan section 6.1: a fresh install tracks immediately instead of waiting for midnight.
    // The partial first day opens at the local boundary and charges the elapsed part to the
    // fallback activity through the reboot-downtime rule (clamped to Other's budget).
    eq(d.state.phase, Phase.TRACKING, "fresh install tracks immediately");
    eq(d.state.activeId, "sleep", "fresh install starts with Sleep");
    eq(d.state.dayStart, time("2026-01-01 00:00"), "partial first day opens at local midnight");
    eq(d.state.consumed("other"), 120 * MIN, "partial first day clamps its charge to Other");
    long midnight = time("2026-01-02 00:00");
    RoutineEngine.settle(d, midnight, midnight, false, UTC);
    eq(d.state.phase, Phase.TRACKING, "rollover keeps tracking");
    eq(d.state.activeId, "sleep", "new day starts with Sleep");
    eq(d.state.consumed("sleep"), 0L, "new day Sleep starts from zero");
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
    eq(d.history.size(), 1, "timezone change replaces rather than duplicates today's history row");
    eq(d.history.get(0).dayStart, newDayStart, "today's history follows the new local-day anchor");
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
    eq(backward.history.size(), 1, "backward date change replaces the current history row");
    eq(backward.history.get(0).dayStart, time("2026-01-01 00:00"), "current history follows the reanchored date");

    Data forward = running(midnight);
    RoutineEngine.settle(forward, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);
    long nextMidnight = forward.state.nextMidnight;
    RoutineEngine.onTimeChanged(forward, nextMidnight + 5 * MIN,
        nextMidnight + 5 * MIN, UTC);
    eq(forward.state.dayStart, nextMidnight, "forward date change settles at the crossed midnight");
    eq(forward.state.phase, Phase.TRACKING, "forward date change starts the new tracking day");
    eq(forward.state.consumed("sleep"), 5 * MIN, "post-midnight time accrues to the new day");
    eq(forward.history.size(), 2, "forward date change preserves yesterday and today's history");
    eq(forward.history.get(0).dayStart, midnight, "prior day remains in history after the date change");
    check(forward.history.get(0).finalized, "prior day is finalized at the crossed midnight");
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
    DailyRecord record = d.history.get(0);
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

    long today = time("2026-01-20 00:00");
    Data bounded = running(today);
    for (int i = 0; i < 101; i++) {
      DailyRecord record = new DailyRecord(); record.dayStart = today - (101L - i) * 24L * 60L * MIN;
      bounded.history.add(record);
    }
    RoutineEngine.updateTodayRecord(bounded, UTC);
    eq(bounded.history.size(), 90, "history retains no more than the latest 90 local days");
    eq(bounded.history.get(0).dayStart, today - 89L * 24L * 60L * MIN,
        "history cutoff includes today and the prior 89 days");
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

  private static void streakRespectsConfiguredDayStart() throws Exception {
    // Records bucketed at a 05:00 day start (boundary instants, as the engine writes them).
    List<DailyRecord> records = new ArrayList<DailyRecord>();
    long boundary = time("2026-03-02 05:00");
    for (int i = 0; i < 4; i++) {
      DailyRecord r = new DailyRecord(); r.dayStart = boundary + i * 24L * 60L * MIN; r.qualifying = true;
      records.add(r);
    }
    eq(RoutineEngine.visibleStreak(records, UTC, time("2026-03-05 23:30"), 300), 4,
        "05:00-bucketed history yields the streak when measured at the 05:00 day start");
    eq(RoutineEngine.visibleStreak(records, UTC, time("2026-03-05 23:30")), 4,
        "midnight-bucketed callers still match the same wall-dated days");
    records.get(3).qualifying = false;
    eq(RoutineEngine.visibleStreak(records, UTC, time("2026-03-05 23:30"), 300), 3,
        "an incomplete current day preserves the earlier completed run");
    records.get(3).userLeft = true; // qualifying stays false: an unresolved day is not accounted for
    eq(RoutineEngine.visibleStreak(records, UTC, time("2026-03-05 23:30"), 300), 0,
        "unresolved User Left breaks the run even in 05:00-bucketed history");
  }

  private static void scheduleValidationToleratesSettingsButRejectsUnknownDayMode() throws Exception {
    Data d = new Data();
    check(RoutineEngine.validSchedule(d), "default settings are valid");
    d.settings.dayStartMinutes = 99999;
    check(RoutineEngine.validSchedule(d), "out-of-range day start is tolerated (clamped at use)");
    d.settings.dayStartMinutes = 0;
    d.settings.retentionDays = -5;
    check(RoutineEngine.validSchedule(d), "negative retention is tolerated (clamped at use)");
    d.settings.retentionDays = 90;
    d.settings.firstTaskId = "does-not-exist";
    check(RoutineEngine.validSchedule(d), "unknown first task id is tolerated (resolveFirstTaskId falls back)");
    d.settings.firstTaskId = RoutineEngine.SLEEP_ID;
    d.settings.fallbackTaskId = "does-not-exist";
    check(RoutineEngine.validSchedule(d), "unknown fallback id is tolerated (resolveFallbackId falls back)");
    d.settings.fallbackTaskId = null;
    d.settings.dayMode = RoutineEngine.Settings.MODE_FLEXIBLE;
    check(RoutineEngine.validSchedule(d), "flexible mode is valid");
    d.settings.dayMode = "rogue-mode";
    check(!RoutineEngine.validSchedule(d), "unknown day mode is rejected at decode/import");
    d.settings.dayMode = null;
    check(RoutineEngine.validSchedule(d), "null day mode is valid (defaults to strict at use)");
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

  private static void segmentLogCoversEveryElapsedMillisecond() throws Exception {
    long midnight = time("2026-02-01 00:00");
    Data d = running(midnight);
    RoutineEngine.settle(d, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);
    RoutineEngine.select(d, "study", midnight + 10 * MIN, midnight + 10 * MIN, UTC);
    RoutineEngine.settle(d, midnight + 70 * MIN, midnight + 70 * MIN, false, UTC);
    long total = 0L;
    for (Segments.Segment segment : d.state.segments) total += segment.lengthMs();
    eq(total, 70 * MIN, "every elapsed millisecond lands in exactly one segment");
    eq(d.state.segments.size(), 2, "segments merge per activity");
    eq(d.state.segments.get(0).activityId, "sleep", "first segment records Sleep");
    eq(d.state.segments.get(0).endMs, midnight + 10 * MIN, "sleep segment closes at the switch");
    eq(d.state.segments.get(1).activityId, "study", "second segment records Study");
  }

  private static void userLeftGapsBecomeLeftSegments() throws Exception {
    long midnight = time("2026-02-02 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "other", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 3 * 60 * MIN, midnight + 3 * 60 * MIN, false, UTC);
    eq(d.state.phase, Phase.USER_LEFT, "exhausting Other while unfinished ends in User Left");
    Segments.Segment left = null;
    for (Segments.Segment segment : d.state.segments)
      if (segment.kind == Segments.KIND_LEFT) left = segment;
    check(left != null, "a User Left gap segment is recorded");
    eq(left.activityId, null, "User Left segments carry no activity");
    eq(left.lengthMs(), 60 * MIN, "the whole over-budget stretch is one LEFT segment");
    // Settling further extends, never duplicates, the gap.
    RoutineEngine.settle(d, midnight + 5 * 60 * MIN, midnight + 5 * 60 * MIN, false, UTC);
    long leftMs = 0L;
    int leftCount = 0;
    for (Segments.Segment segment : d.state.segments)
      if (segment.kind == Segments.KIND_LEFT) { leftMs += segment.lengthMs(); leftCount++; }
    eq(leftMs, 3 * 60 * MIN, "the gap accounts for all untracked time");
    eq(leftCount, 1, "concurrent User Left time merges into one segment");
  }

  private static void rebootDowntimeIsRecordedAsBootSegment() throws Exception {
    long midnight = time("2026-02-03 00:00");
    Data d = running(midnight);
    RoutineEngine.settle(d, midnight + 30 * MIN, midnight + 30 * MIN, false, UTC);
    RoutineEngine.settle(d, midnight + 120 * MIN, midnight + 45 * MIN, true, UTC);
    Segments.Segment boot = null;
    for (Segments.Segment segment : d.state.segments)
      if (segment.kind == Segments.KIND_BOOT) boot = segment;
    check(boot != null, "reboot downtime is recorded as a BOOT segment");
    eq(boot.activityId, "other", "downtime is charged to the fallback activity");
    eq(boot.lengthMs(), 90 * MIN, "the whole gap is one boot segment");
    eq(d.state.consumed("sleep"), 30 * MIN, "the active activity keeps its progress across a reboot");
  }

  private static void segmentsSurviveDayRolloverIntoHistory() throws Exception {
    long midnight = time("2026-02-04 00:00");
    Data d = running(midnight);
    RoutineEngine.settle(d, midnight + 30 * MIN, midnight + 30 * MIN, false, UTC);
    RoutineEngine.settle(d, midnight + 24 * 60 * MIN, midnight + 24 * 60 * MIN, false, UTC);
    DailyRecord yesterday = null;
    for (DailyRecord record : d.history) if (record.dayStart == midnight) yesterday = record;
    check(yesterday != null, "the closed day lands in history");
    check(!yesterday.totalsOnly, "new days carry a real segment log");
    long sum = 0L;
    long tracked = 0L;
    for (Segments.Segment segment : yesterday.segments) {
      sum += segment.lengthMs();
      if (segment.kind == Segments.KIND_TRACKED) tracked += segment.lengthMs();
    }
    eq(sum, 24 * 60 * MIN, "the closed day accounts for every millisecond exactly once");
    eq(tracked, 8 * 60 * MIN, "tracked time covers Sleep and the fallback task exactly once");
    check(yesterday.segments.size() >= 1, "the closed day stores its segments");
  }

  private static void flexibleModeRunsOverTargetWithoutLeaving() throws Exception {
    long midnight = time("2026-02-05 00:00");
    Data d = new Data();
    d.settings.dayMode = RoutineEngine.Settings.MODE_FLEXIBLE;
    RoutineEngine.freshInstall(d, midnight, UTC);
    RoutineEngine.select(d, "walk", midnight + 1 * MIN, midnight + 1 * MIN, UTC);
    RoutineEngine.settle(d, midnight + 40 * MIN, midnight + 40 * MIN, false, UTC);
    eq(d.state.phase, Phase.TRACKING, "flexible targets never force a switch");
    eq(d.state.activeId, "walk", "the active task keeps running over its target");
    eq(d.state.consumed("walk"), 39 * MIN, "consumed time grows past the target");
    RoutineEngine.select(d, "other", midnight + 40 * MIN, midnight + 40 * MIN, UTC);
    RoutineEngine.settle(d, midnight + 4 * 60 * MIN, midnight + 4 * 60 * MIN, false, UTC);
    eq(d.state.phase, Phase.TRACKING, "exhausting the fallback target cannot User Left in flexible mode");
    eq(d.state.activeId, "other", "the fallback task runs over its target too");
    check(d.state.consumed("other") > 120 * MIN, "fallback consumed exceeds its budget");
    long tracked = 0L;
    for (Segments.Segment segment : d.state.segments)
      if (segment.kind == Segments.KIND_TRACKED) tracked += segment.lengthMs();
    eq(tracked, 4 * 60 * MIN, "flexible mode accounts for every millisecond exactly once");
  }

  private static void flexibleModeStillHonoursSplitBreaks() throws Exception {
    long midnight = time("2026-02-06 00:00");
    Data d = new Data();
    d.settings.dayMode = RoutineEngine.Settings.MODE_FLEXIBLE;
    RoutineEngine.freshInstall(d, midnight, UTC);
    RoutineEngine.configureSplit(d, "eat", new int[] { 15, 15 }, 5, true,
        midnight, midnight, UTC);
    RoutineEngine.select(d, "eat", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 15 * MIN, midnight + 15 * MIN, false, UTC);
    eq(d.state.splitResumeTaskId, "eat", "a split break fires at part completion in flexible mode");
    eq(d.state.activeId, "other", "the break switches to the fallback task");
    RoutineEngine.settle(d, midnight + 20 * MIN, midnight + 20 * MIN, false, UTC);
    eq(d.state.activeId, "eat", "the task resumes after its break");
    eq(d.state.phase, Phase.TRACKING, "breaks never hard-lock a flexible day");
  }

  private static void configurableDayStartBoundaries() throws Exception {
    long midnight = time("2026-02-07 00:00");
    long fiveAM = time("2026-02-07 05:00");
    eq(RoutineEngine.startOfDay(time("2026-02-07 22:30"), UTC, 300), fiveAM,
        "evening belongs to the 05:00-started day");
    eq(RoutineEngine.startOfDay(time("2026-02-07 04:59"), UTC, 300), time("2026-02-06 05:00"),
        "early morning belongs to the previous 05:00-started day");
    eq(RoutineEngine.nextBoundary(fiveAM, UTC, 300), time("2026-02-08 05:00"),
        "the next boundary is the following day at 05:00");
    eq(RoutineEngine.nextBoundary(fiveAM - 1, UTC, 300), fiveAM,
        "the boundary itself is the next boundary from just before it");

    Data d = new Data();
    d.settings.dayStartMinutes = 300;
    RoutineEngine.freshInstall(d, fiveAM + 2 * 60 * MIN, UTC);
    eq(d.state.dayStart, fiveAM, "a 07:00 install opens the 05:00-started day");
    eq(d.state.consumed("other"), 120 * MIN, "partial-day downtime is measured from the configured boundary");
    RoutineEngine.settle(d, time("2026-02-08 05:00"), time("2026-02-08 05:00"), false, UTC);
    eq(d.state.dayStart, time("2026-02-08 05:00"), "rollover happens at 05:00, not 00:00");
    eq(d.state.consumed("sleep"), 0L, "the new configured day starts Sleep from zero");
  }

  private static void configurableFirstTaskAndFallback() throws Exception {
    long midnight = time("2026-02-08 00:00");
    Data d = new Data();
    d.settings.firstTaskId = "study";
    RoutineEngine.freshInstall(d, midnight, UTC);
    eq(d.state.activeId, "study", "the configured first task starts the day");
    RoutineEngine.settle(d, midnight + 5 * MIN, midnight + 5 * MIN, false, UTC);
    eq(d.state.activeId, "study", "the configured first task persists after settlement");

    Data b = new Data();
    b.settings.fallbackTaskId = "study";
    RoutineEngine.freshInstall(b, midnight, UTC);
    RoutineEngine.settle(b, midnight + 10 * MIN, midnight + 10 * MIN, false, UTC);
    RoutineEngine.settle(b, midnight + 100 * MIN, midnight + 25 * MIN, true, UTC);
    eq(b.state.consumed("study"), 90 * MIN, "the wall-clock gap (not the monotonic clock) is charged to the configured fallback");
    eq(b.state.consumed("other"), 0L, "the default fallback is untouched when one is configured");
    eq(b.state.consumed("sleep"), 10 * MIN, "the active task keeps its elapsed progress");
  }

  private static void invalidConfiguredRolesFallBackToScheduleOrder() throws Exception {
    long midnight = time("2026-02-09 00:00");
    Data d = new Data();
    d.settings.firstTaskId = "nosuchtask";
    d.settings.fallbackTaskId = "nosuchtask";
    RoutineEngine.freshInstall(d, midnight, UTC);
    eq(d.state.activeId, "sleep", "an unknown first task falls back to Sleep");
    RoutineEngine.settle(d, midnight + 5 * MIN, midnight + 5 * MIN, false, UTC);
    RoutineEngine.settle(d, midnight + 60 * MIN, midnight + 10 * MIN, true, UTC);
    eq(d.state.consumed("other"), 55 * MIN, "an unknown fallback falls back to the schedule's fallback");
  }


  private static Data running(long midnight) {
    // Install exactly at the boundary: day opens immediately with zero downtime charged.
    return RoutineEngine.freshData(midnight, UTC);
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
