import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.BackupCodec;
import com.timeline24.tracker.core.Palette;
import com.timeline24.tracker.core.Reports;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Schedule;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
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
    firstDayStartsAtInstall();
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
    expandedTaskIdentityAndNotes();
    duplicateCarriesTheSourceAllocation();
    duplicateCarriesTheSplitShape();
    customDayBoundary();
    templatesAreExactAndApplyAtomically();
    presetManagement();
    reportsAreDerivedNeverInvented();
    paletteKeepsTheLockedFamilyColours();
    backupEnvelopeRoundTripsExactly();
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
    eq(d.state.phase, Phase.WAITING, "first install waits for midnight");
    long midnight = time("2026-01-02 00:00");
    RoutineEngine.settle(d, midnight, midnight, false, UTC);
    eq(d.state.phase, Phase.TRACKING, "tracking starts at midnight");
    eq(d.state.activeId, "sleep", "Sleep starts first");
    eq(d.state.consumed("sleep"), 0L, "Sleep starts from zero");
  }

  /**
   * A first install has to be usable at once: somebody who installs at two in the afternoon must not
   * look at an app that does nothing until midnight. The wait itself is asserted above and stays for
   * every other path, so what is covered here is the explicit first-day request and its refusals.
   */
  private static void firstDayStartsAtInstall() throws Exception {
    long install = time("2026-01-01 14:00");
    Data d = RoutineEngine.freshData(install, UTC);
    eq(d.state.phase, Phase.WAITING, "freshData still waits, so no other path changes");

    Operation op = RoutineEngine.beginFirstDay(d, install, install, UTC);
    check(op.ok, "the first day begins on a fresh install: " + op.message);
    eq(d.state.phase, Phase.TRACKING, "a first install tracks immediately");
    eq(d.state.activeId, "sleep", "the first day starts with Sleep, like any other day");
    eq(d.state.dayStart, install, "the first day starts at the install moment");
    eq(d.state.nextMidnight, time("2026-01-02 00:00"), "and still ends at the coming midnight");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "the budget is still exactly 24 hours");
    eq(d.state.consumed("sleep"), 0L, "no time is invented for the part of the day already gone");
    eq(d.state.consumed("other"), 0L, "the elapsed hours are not charged to Other");
    eq(d.history.size(), 1, "today is recorded");

    RoutineEngine.settle(d, install + 50 * MIN, install + 50 * MIN, false, UTC);
    eq(d.state.consumed("sleep"), 50 * MIN, "the first day accrues from timestamps");

    Operation again = RoutineEngine.beginFirstDay(d, install + 60 * MIN, install + 60 * MIN, UTC);
    check(!again.ok, "the first day cannot begin twice");
    eq(d.state.consumed("sleep"), 50 * MIN, "a refused restart leaves progress untouched");
    eq(d.state.dayStart, install, "and leaves the day start untouched");

    long midnight = time("2026-01-02 00:00");
    RoutineEngine.settle(d, midnight, midnight, false, UTC);
    eq(d.state.dayStart, midnight, "the next day starts at the boundary, not 24 hours later");
    eq(d.state.phase, Phase.TRACKING, "and is a full tracked day");
    eq(d.state.activeId, "sleep", "starting with Sleep again");
    eq(d.state.consumed("sleep"), 0L, "the new day begins from zero");

    check(!RoutineEngine.beginFirstDay(running(midnight), midnight + MIN, midnight + MIN, UTC).ok,
        "a day already being tracked is left alone");
    Data withHistory = RoutineEngine.freshData(install, UTC);
    withHistory.history.add(new DailyRecord());
    check(!RoutineEngine.beginFirstDay(withHistory, install, install, UTC).ok,
        "a state carrying history is left alone");
    Data withRetired = RoutineEngine.freshData(install, UTC);
    withRetired.retiredMinutes = 30;
    check(!RoutineEngine.beginFirstDay(withRetired, install, install, UTC).ok,
        "a state carrying retired minutes is left alone");
    Data withProgress = RoutineEngine.freshData(install, UTC);
    withProgress.state.consumedMs.put("sleep", 5 * MIN);
    check(!RoutineEngine.beginFirstDay(withProgress, install, install, UTC).ok,
        "a state that already tracked time is left alone");
    check(!RoutineEngine.beginFirstDay(null, install, install, UTC).ok, "null data is refused");
    check(!RoutineEngine.beginFirstDay(RoutineEngine.freshData(install, UTC), install, install, null).ok,
        "a missing time zone is refused");
    check(!RoutineEngine.beginFirstDay(RoutineEngine.freshData(install, UTC), 0L, 0L, UTC).ok,
        "an invalid clock is refused");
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
    for (int i = 0; i < 19; i++) {
      DailyRecord record = new DailyRecord(); record.dayStart = today - (19L - i) * 24L * 60L * MIN;
      bounded.history.add(record);
    }
    RoutineEngine.updateTodayRecord(bounded, UTC);
    eq(bounded.history.size(), 14, "history retains no more than the latest 14 local days");
    eq(bounded.history.get(0).dayStart, today - 13L * 24L * 60L * MIN,
        "history cutoff includes today and the prior 13 days");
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

  // --------------------------------------------------------------- v1.3.5 upgrades

  /** Per-task glyph, accent colour and note; the v1.3 call signature must stay compatible. */
  private static void expandedTaskIdentityAndNotes() throws Exception {
    long midnight = time("2026-02-02 00:00");
    Data d = running(midnight);
    Operation styled = RoutineEngine.editTask(d, "walk", "Morning walk", RoutineEngine.ICON_RUN,
        6, "Shoes by the door", 30, "other", midnight, midnight, UTC);
    check(styled.ok, "edit accepts an extended glyph, an accent colour and a note");
    Task walk = d.schedule.find("walk");
    eq(walk.name, "Morning walk", "rename applied");
    eq(walk.icon, RoutineEngine.ICON_RUN, "glyph applied");
    eq(walk.color, 6, "accent colour stored");
    eq(walk.notes, "Shoes by the door", "note stored");
    eq(walk.durationMinutes, 30, "a zero delta leaves the allocation alone");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "appearance edits preserve the daily budget");
    check(RoutineEngine.validSchedule(d), "an extended glyph keeps the schedule valid");

    // The v1.3 signature (no colour/note arguments) must not erase stored appearance.
    check(RoutineEngine.editTask(d, "walk", "Walk", RoutineEngine.ICON_WALK, 45, "other",
        midnight, midnight, UTC).ok, "the v1.3 edit signature still reallocates time");
    eq(d.schedule.find("walk").color, 6, "the v1.3 signature preserves the accent colour");
    eq(d.schedule.find("walk").notes, "Shoes by the door", "the v1.3 signature preserves the note");
    eq(d.schedule.find("walk").durationMinutes, 45, "the v1.3 signature still edits the duration");
    eq(d.schedule.find("other").durationMinutes, 105, "the donor is debited once");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "budget intact after the legacy edit");

    // Out-of-range identity is rejected atomically.
    check(!RoutineEngine.editTask(d, "walk", "Walk", RoutineEngine.MAX_ICON + 1,
        RoutineEngine.COLOR_KEEP, null, 45, "other", midnight, midnight, UTC).ok,
        "an out-of-range glyph is rejected");
    check(!RoutineEngine.editTask(d, "walk", "Walk", RoutineEngine.ICON_WALK,
        RoutineEngine.MAX_COLOR + 1, null, 45, "other", midnight, midnight, UTC).ok,
        "an out-of-range colour is rejected");
    eq(d.schedule.find("walk").icon, RoutineEngine.ICON_WALK, "a rejected edit changes no identity");
    eq(d.schedule.find("walk").durationMinutes, 45, "a rejected edit changes no allocation");

    // An empty note clears it; COLOR_AUTO returns the task to its family colour.
    check(RoutineEngine.editTask(d, "walk", "Walk", RoutineEngine.ICON_WALK,
        RoutineEngine.COLOR_AUTO, "", 45, "other", midnight, midnight, UTC).ok,
        "appearance can be reset");
    eq(d.schedule.find("walk").color, RoutineEngine.COLOR_AUTO, "colour reset to the family value");
    eq(d.schedule.find("walk").notes, null, "an empty note clears the stored note");

    // New tasks accept identity up front.
    Operation added = RoutineEngine.addTask(d, "Meditate", RoutineEngine.ICON_REST, 8,
        "Breathe", 20, "other", midnight, midnight, UTC);
    check(added.ok, "add accepts an accent colour and a note");
    Task meditate = d.schedule.tasks.get(d.schedule.tasks.size() - 1);
    eq(meditate.icon, RoutineEngine.ICON_REST, "new task glyph");
    eq(meditate.color, 8, "new task accent colour");
    eq(meditate.notes, "Breathe", "new task note");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "add preserves the 24-hour budget");
  }

  /** Regression: v1.3 always copied a fixed 30 minutes regardless of the source task. */
  private static void duplicateCarriesTheSourceAllocation() throws Exception {
    long midnight = time("2026-02-03 00:00");
    Data d = running(midnight);
    int fundable = RoutineEngine.availableMinutes(d, "other");
    Operation tooBig = RoutineEngine.duplicateTask(d, "study", midnight, midnight, UTC);
    check(!tooBig.ok, "a copy the donor cannot fund is rejected instead of silently shrinking");
    check(tooBig.message.contains(String.valueOf(fundable)),
        "the rejection names the largest fundable amount so the UI can offer it");
    eq(d.schedule.find("study").durationMinutes, 900, "a rejected duplication changes nothing");
    eq(d.schedule.tasks.size(), 5, "a rejected duplication adds no task");

    Operation sized = RoutineEngine.duplicateTask(d, "study", 60, "other", midnight, midnight, UTC);
    check(sized.ok, "an explicitly sized copy is accepted when it is funded");
    Task studyCopy = d.schedule.tasks.get(d.schedule.tasks.size() - 1);
    eq(studyCopy.durationMinutes, 60, "the requested copy size is honoured");
    eq(studyCopy.name, "Study copy", "the copy is named after its source");
    eq(d.schedule.find("other").durationMinutes, 60, "the donor is debited by the copy size");

    check(RoutineEngine.editTask(d, "eat", "Eat", RoutineEngine.ICON_EAT, 9, "No snacks",
        30, "other", midnight, midnight, UTC).ok, "give Eat an accent and a note to copy");
    Operation copied = RoutineEngine.duplicateTask(d, "eat", midnight, midnight, UTC);
    check(copied.ok, "a copy the donor can fully fund succeeds");
    Task eatCopy = d.schedule.tasks.get(d.schedule.tasks.size() - 1);
    eq(eatCopy.durationMinutes, 30, "the copy carries the source allocation");
    eq(eatCopy.icon, RoutineEngine.ICON_EAT, "the copy carries the source glyph");
    eq(eatCopy.color, 9, "the copy carries the source accent colour");
    eq(eatCopy.notes, "No snacks", "the copy carries the source note");
    eq(eatCopy.name, "Eat copy", "copy names stay unique per source");
    eq(d.schedule.tasks.size(), 7, "both copies are live");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "duplication preserves the 24-hour budget");
    check(RoutineEngine.validSchedule(d), "duplicated tasks keep the schedule valid");
  }

  /** A duplicated split task keeps its parts when Other can still fund the breaks. */
  private static void duplicateCarriesTheSplitShape() throws Exception {
    long midnight = time("2026-02-04 00:00");
    Data d = running(midnight);
    check(RoutineEngine.configureSplit(d, "eat", new int[] { 10, 10, 10 }, 5, true,
        midnight, midnight, UTC).ok, "three-part split configured");
    check(RoutineEngine.editTask(d, "other", "Other", RoutineEngine.ICON_OTHER, 220, "study",
        midnight, midnight, UTC).ok, "grow Other so the copy's breaks are fundable");
    Operation copied = RoutineEngine.duplicateTask(d, "eat", midnight, midnight, UTC);
    check(copied.ok, "a split task can be duplicated");
    Task copy = d.schedule.tasks.get(d.schedule.tasks.size() - 1);
    check(copy.isSplit(), "the copy carries the split shape");
    eq(copy.partsMinutes.length, 3, "the copy carries every part");
    eq(copy.partsMinutes[0], 10, "part durations are copied");
    eq(copy.intervalMinutes, 5, "the interval is copied");
    check(copy.automaticTransitions, "automatic transitions are copied");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "split duplication preserves the budget");
    check(RoutineEngine.validSchedule(d), "split duplication keeps the schedule valid");
  }

  /** Advanced day-boundary setting; hour 0 must remain bit-for-bit the shipped behaviour. */
  private static void customDayBoundary() throws Exception {
    long boundary = time("2026-02-05 05:00");
    Data d = RoutineEngine.freshData(boundary - 1, UTC);
    eq(d.state.phase, Phase.WAITING, "a mid-night install still waits");
    check(RoutineEngine.setDayStartHour(d, 5, boundary - 1, boundary - 1, UTC).ok,
        "the day boundary can be moved");
    eq(d.dayStartHour, 5, "the boundary hour is stored");
    eq(d.state.nextMidnight, boundary, "a waiting day re-anchors to the custom boundary");

    RoutineEngine.settle(d, boundary, boundary, false, UTC);
    eq(d.state.phase, Phase.TRACKING, "tracking starts at the custom boundary");
    eq(d.state.dayStart, boundary, "the day is anchored at 05:00");
    eq(d.state.activeId, "sleep", "Sleep still starts first with a custom boundary");
    eq(d.state.consumed("sleep"), 0L, "the new day starts from zero");

    RoutineEngine.settle(d, boundary + 30 * MIN, boundary + 30 * MIN, false, UTC);
    eq(d.state.consumed("sleep"), 30 * MIN, "time accrues from the custom boundary");
    long next = d.state.nextMidnight;
    eq(next, time("2026-02-06 05:00"), "the next boundary is 24 hours later");

    RoutineEngine.settle(d, next + 10 * MIN, next + 10 * MIN, false, UTC);
    eq(d.state.dayStart, next, "the day rolls over at 05:00, not at midnight");
    eq(d.state.consumed("sleep"), 10 * MIN, "the new day accrues only its own time");
    eq(d.history.size(), 2, "both tracking days are retained");
    boolean yesterdayFound = false;
    for (DailyRecord record : d.history) if (record.dayStart == boundary) yesterdayFound = true;
    check(yesterdayFound, "history is keyed by the custom day boundary");
    eq(RoutineEngine.visibleStreak(d.history, UTC, next + 10 * MIN, 5), 0,
        "unfinished tracking days do not create a streak");

    // Streaks still count tracking days once they qualify.
    for (DailyRecord record : d.history) record.qualifying = true;
    eq(RoutineEngine.visibleStreak(d.history, UTC, next + 10 * MIN, 5), 0,
        "two qualifying days remain below the three-day threshold");

    Data defaultDay = running(time("2026-02-06 00:00"));
    eq(defaultDay.dayStartHour, 0, "the default boundary stays local midnight");
    eq(defaultDay.state.dayStart, time("2026-02-06 00:00"), "default days still start at 00:00");
    eq(defaultDay.state.nextMidnight, time("2026-02-07 00:00"), "default rollover stays midnight");

    check(RoutineEngine.setDayStartHour(d, 27, next + 10 * MIN, next + 10 * MIN, UTC).ok,
        "an out-of-range hour is normalised rather than rejected outright");
    eq(d.dayStartHour, 0, "an invalid hour falls back to midnight");
    check(RoutineEngine.validSchedule(d), "boundary changes never touch the schedule budget");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "boundary changes preserve the daily budget");
  }

  /** Templates are ordinary 1,440-minute schedules applied through the preset path. */
  private static void templatesAreExactAndApplyAtomically() throws Exception {
    String[] keys = RoutineEngine.templateKeys();
    check(keys.length >= 5, "the picker ships at least five templates");
    for (String key : keys) {
      Schedule schedule = RoutineEngine.templateSchedule(key);
      check(schedule != null, "template resolves: " + key);
      eq(schedule.totalMinutes(), 1440, "template is exactly 24 hours: " + key);
      check(schedule.other() != null, "template keeps the Other buffer: " + key);
      check(schedule.find(RoutineEngine.SLEEP_ID) != null,
          "template keeps Sleep so the day starts with it: " + key);
      Data probe = new Data();
      probe.schedule = schedule;
      check(RoutineEngine.validSchedule(probe), "template passes budget validation: " + key);
    }
    check(RoutineEngine.templateSchedule("nonsense") == null, "an unknown template is rejected");
    check(RoutineEngine.templateSchedule(null) == null, "a null template key is rejected");

    long midnight = time("2026-02-07 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "study", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 90 * MIN, midnight + 90 * MIN, false, UTC);
    long studyElapsed = d.state.consumed("study");
    Operation applied = RoutineEngine.applyTemplate(d, RoutineEngine.TEMPLATE_SHIFT,
        "Shift worker", midnight + 90 * MIN, midnight + 90 * MIN, UTC);
    check(applied.ok, "a template applies through the preset path");
    eq(RoutineEngine.totalPlannedMinutes(d), 1440, "a template keeps the exact daily budget");
    check(d.schedule.find("work") != null, "template tasks are live");
    check(d.schedule.find("study") == null, "a template replaces tasks it does not contain");
    eq(d.state.consumed("study"), studyElapsed, "elapsed time is never discarded by a template");
    eq(d.retiredMinutes, 90, "a removed task's elapsed time stays budgeted as retired");
    check(RoutineEngine.validSchedule(d), "the applied template is budget-valid");
    boolean retiredSnapshot = false;
    for (DayTask task : d.state.dayTasks)
      if (task.id.equals("study")) { retiredSnapshot = true; eq(task.plannedMinutes, 90,
          "today's log keeps the removed task at its elapsed size"); }
    check(retiredSnapshot, "today's immutable log survives a template change");
    check(d.state.adjustments.size() > 0, "the template change is recorded in the day log");

    // A brand-new day from a template still starts with Sleep at the boundary.
    long next = d.state.nextMidnight;
    RoutineEngine.settle(d, next, next, false, UTC);
    eq(d.state.phase, Phase.TRACKING, "the templated schedule tracks on the next day");
    eq(d.state.activeId, "sleep", "the templated day starts with Sleep");
    eq(d.retiredMinutes, 0, "retired elapsed time rolls into the new day's Other");
    eq(d.schedule.totalMinutes(), 1440, "the next day's schedule is exactly 24 hours");
  }

  /** Presets can be renamed and deleted without touching the live schedule. */
  private static void presetManagement() throws Exception {
    long midnight = time("2026-02-08 00:00");
    Data d = running(midnight);
    check(RoutineEngine.savePreset(d, "Morning").ok, "preset saved");
    eq(d.presets.size(), 1, "one preset stored");
    check(RoutineEngine.renamePreset(d, "Morning", "Sunrise").ok, "preset renamed");
    eq(d.presets.get(0).name, "Sunrise", "the new name is stored");
    check(!RoutineEngine.renamePreset(d, "Missing", "Anything").ok,
        "renaming an unknown preset is rejected");
    check(RoutineEngine.savePreset(d, "Evening").ok, "a second preset is saved");
    check(!RoutineEngine.renamePreset(d, "Evening", "sunrise").ok,
        "preset names stay unique, ignoring case");
    eq(d.presets.size(), 2, "a rejected rename changes nothing");
    int tasksBefore = d.schedule.tasks.size();
    check(RoutineEngine.deletePreset(d, "Sunrise").ok, "preset deleted");
    eq(d.presets.size(), 1, "one preset remains");
    eq(d.presets.get(0).name, "Evening", "the surviving preset is untouched");
    eq(d.schedule.tasks.size(), tasksBefore, "deleting a preset never touches the schedule");
    check(!RoutineEngine.deletePreset(d, "Sunrise").ok, "deleting the same preset twice is rejected");
    check(RoutineEngine.loadPreset(d, "Evening", midnight, midnight, UTC).ok,
        "presets still load after rename and delete");
  }

  /** Charts and exports derive from retained history only; missing days report zero. */
  private static void reportsAreDerivedNeverInvented() throws Exception {
    long midnight = time("2026-02-09 00:00");
    Data d = running(midnight);
    RoutineEngine.select(d, "walk", midnight, midnight, UTC);
    RoutineEngine.settle(d, midnight + 30 * MIN, midnight + 30 * MIN, false, UTC);
    RoutineEngine.settle(d, midnight + 60 * MIN, midnight + 60 * MIN, false, UTC);
    RoutineEngine.updateTodayRecord(d, UTC);

    String csv = Reports.exportCsv(d, UTC);
    check(csv.startsWith("date,day_start_local,task_id,task_name,planned_minutes,actual_minutes,"),
        "the CSV header is stable for spreadsheet import");
    check(csv.contains("2026-02-09"), "the CSV carries the local date");
    check(csv.contains("walk"), "the CSV carries task ids");
    eq(csv.split("\n").length, d.history.get(0).tasks.size() + 1,
        "one CSV row per planned task plus the header");

    int[] actual = Reports.actualMinutesPerDay(d, UTC, midnight + 60 * MIN, 7);
    eq(actual.length, 7, "the weekly chart covers seven days");
    eq(actual[6], 60, "today's tracked minutes are reported");
    eq(actual[5], 0, "a day without a record reports zero instead of invented data");
    int[] planned = Reports.plannedMinutesPerDay(d, UTC, midnight + 60 * MIN, 7);
    eq(planned[6], 1440, "today's planned minutes are the full budget");
    long[] starts = Reports.recentDayStarts(d, UTC, midnight + 60 * MIN, 7);
    eq(starts[6], midnight, "the newest bar is today's boundary");
    eq(starts[0], midnight - 6L * 24L * 60L * MIN, "bars are ordered oldest first");

    LinkedHashMap<String, Reports.Totals> totals = Reports.perTaskTotals(d);
    eq(totals.get("walk").actualMinutes, 30L, "per-task actual total");
    eq(totals.get("walk").plannedMinutes, 30L, "per-task planned total");
    eq(totals.get("sleep").actualMinutes, 0L, "an unused task reports zero");
    eq(Reports.qualifyingDays(d), 0, "no qualifying day yet");
    eq(Reports.bestStreak(d), 0, "no streak yet");
    check(Reports.donutSegments(d.history.get(0)).size() > 0,
        "the day donut has a segment for every tracked task");
  }

  /** The five shipped family colours are locked; accents layer on top of them. */
  private static void paletteKeepsTheLockedFamilyColours() {
    eq(Palette.SWATCHES.length, RoutineEngine.MAX_COLOR + 1,
        "the palette covers every storable colour index");
    eq(Palette.familyColor(RoutineEngine.ICON_WALK), 0xFFF5B942, "Walk keeps its locked amber");
    eq(Palette.familyColor(RoutineEngine.ICON_STUDY), 0xFFF06470, "Study keeps its locked coral");
    eq(Palette.familyColor(RoutineEngine.ICON_EAT), 0xFF36B779, "Eat keeps its locked emerald");
    eq(Palette.familyColor(RoutineEngine.ICON_SLEEP), 0xFFA78BFA, "Sleep keeps its locked lavender");
    eq(Palette.familyColor(RoutineEngine.ICON_OTHER), 0xFF94A3B8, "Other keeps its locked slate");
    eq(Palette.colorOf(RoutineEngine.ICON_WALK, RoutineEngine.COLOR_AUTO), 0xFFF5B942,
        "COLOR_AUTO resolves to the family colour");
    eq(Palette.colorOf(RoutineEngine.ICON_WALK, 6), Palette.SWATCHES[6],
        "a custom accent wins over the family colour");
    eq(Palette.colorOf(RoutineEngine.ICON_CODE, RoutineEngine.COLOR_AUTO),
        Palette.familyColor(RoutineEngine.ICON_CODE), "new glyphs resolve deterministically");
    check(Palette.onColor(Palette.AMBER) != Palette.onColor(0xFF111720),
        "contrast selection yields a readable foreground");
    eq(Palette.withAlpha(Palette.CORAL, 0x33), 0x33F06470, "alpha replacement keeps the channels");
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

  /**
   * Export/import is a data-integrity contract, so the envelope lives in core and is tested here:
   * a wrapped payload must come back byte-identical, metadata must survive, a bare payload must
   * still restore, and anything else must be refused rather than half-decoded.
   */
  private static void backupEnvelopeRoundTripsExactly() {
    String payload = "{\"schema\":3,\"retiredMinutes\":0,\"dayStartHour\":0,"
        + "\"schedule\":{\"otherId\":\"other\",\"tasks\":[{\"id\":\"study\","
        + "\"name\":\"Deep Work\",\"icon\":22,\"color\":0,\"notes\":\"quote \\\" \\u00e9\","
        + "\"duration\":480,\"interval\":0,\"automaticTransitions\":true,\"parts\":[]}]},"
        + "\"state\":{\"phase\":0},\"history\":[],\"presets\":[]}";

    String document = BackupCodec.wrap("1.3.5", 1_780_000_000_000L, "Asia/Kolkata", 14, payload);
    BackupCodec.Info info = BackupCodec.read(document);
    check(info != null, "envelope parses");
    check(!info.bare, "envelope is not treated as a bare payload");
    check(payload.equals(info.payload), "payload survives the envelope byte for byte");
    check("1.3.5".equals(info.version), "version metadata survives");
    check(info.exportedAt == 1_780_000_000_000L, "export timestamp survives");
    check("Asia/Kolkata".equals(info.timeZoneId), "time zone survives");
    check(info.days == 14, "retained day count survives");
    check(document.startsWith("{\"format\":\"24h-tracker-backup\""), "document is self identifying");
    check(BackupCodec.looksLikePayload(info.payload), "payload carries the schema markers");

    // A file written straight from the state store has no envelope and must still restore.
    BackupCodec.Info bare = BackupCodec.read(payload);
    check(bare != null && bare.bare, "bare payload is accepted");
    check(payload.equals(bare.payload), "bare payload is returned unchanged");
    check(payload.equals(BackupCodec.unwrap(payload)), "unwrap accepts a bare payload");

    // Pretty-printed documents still parse: a user may re-indent a backup before restoring it.
    String spacedPayload = payload.replace("{", "{\n  ").replace(",", ",\n  ");
    String spaced = "{\n  \"format\":\"24h-tracker-backup\",\n  \"version\":\"1.3.5\","
        + "\n  \"exportedAt\":1780000000000,\n  \"timeZone\":\"Asia/Kolkata\","
        + "\n  \"days\":14,\n  \"state\":" + spacedPayload + "\n}";
    BackupCodec.Info pretty = BackupCodec.read(spaced);
    check(pretty != null, "indented document parses");
    check(spacedPayload.equals(pretty.payload), "indented payload is returned verbatim");
    check("1.3.5".equals(pretty.version), "indented metadata still reads");

    // Refusals: nothing that is not a tracker backup may be handed to the decoder.
    check(BackupCodec.read(null) == null, "null document is refused");
    check(BackupCodec.read("") == null, "empty document is refused");
    check(BackupCodec.read("not json") == null, "plain text is refused");
    check(BackupCodec.read("[1,2,3]") == null, "a JSON array is refused");
    check(BackupCodec.read("{\"state\":null}") == null, "an empty state is refused");
    check(BackupCodec.read("{\"state\":{\"unrelated\":true}}") == null,
        "a JSON object without the schema markers is refused");
    check(BackupCodec.read("{\"state\":{\"schema\":3,\"schedule\":{") == null,
        "a truncated payload is refused");
    check(BackupCodec.unwrap("{\"format\":\"24h-tracker-backup\",\"state\":{\"schema\":3,"
        + "\"schedule\":{\"otherId\":\"other\",\"tasks\":[]}}}") != null,
        "a minimal but well formed payload is accepted");

    // Quoting must not let a version string break the envelope or smuggle a second state key.
    String hostile = BackupCodec.wrap("1.3\".5\",\"state\":{\"schema\":9,\"schedule\":{}",
        0L, "UTC", 0, payload);
    BackupCodec.Info parsedHostile = BackupCodec.read(hostile);
    check(parsedHostile != null, "hostile version string still parses");
    check(payload.equals(parsedHostile.payload), "hostile metadata cannot replace the payload");
    check(parsedHostile.version.startsWith("1.3\""), "the quoted version is decoded, not truncated");

    // Metadata keys must not be mistaken for payload keys when scanning for "state".
    check(BackupCodec.read("{\"stateNote\":\"x\",\"state\":" + payload + "}").payload
        .equals(payload), "a similarly named key does not shadow the payload");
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
