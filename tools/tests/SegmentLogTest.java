package com.timeline24.tracker.core;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Segment;
import com.timeline24.tracker.core.RoutineEngine.State;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;

/**
 * Segment-log invariants (docs/IMPROVEMENT_PLAN.md §c, problem 4): the chain covers the
 * recorded day contiguously, consumedMs is derived from it, edits validate overlaps and
 * exact fill, deletes un-track (never fabricate) time, and none of it creates overlap.
 */
public final class SegmentLogTest {

  static final TimeZone UTC = TimeZone.getTimeZone("UTC");
  static final long BASE = 1_767_225_600_000L; // 2026-01-01 00:00 UTC
  static final long MIN = 60_000L;
  static final long ELAPSED = 777_000L;

  static int checks = 0;
  static int fails = 0;

  static void check(boolean ok, String msg) {
    checks++;
    if (!ok) { fails++; System.out.println("FAIL: " + msg); }
  }

  static void eq(Object got, Object want, String msg) {
    checks++;
    boolean same = want == null ? got == null : want.equals(got);
    if (!same) {
      fails++;
      System.out.println("FAIL: " + msg + " — expected " + want + ", got " + got);
    }
  }

  /** Chain invariant helper: contiguous, anchored, consumed == Σ attributed. */
  static void chainOk(Data d, String msg) {
    check(RoutineEngine.segmentsConsistent(d), msg + " (segmentsConsistent)");
  }

  static void chainInvariantsUnderTracking() {
    Data d = RoutineEngine.freshData(BASE, UTC);
    RoutineEngine.freshInstall(d, BASE, UTC);
    RoutineEngine.select(d, "study", BASE, ELAPSED, UTC);
    chainOk(d, "after first select");
    for (int i = 1; i <= 6; i++) {
      long now = BASE + i * 30 * MIN;
      String task = i % 2 == 0 ? "sleep" : "study";
      if (i % 3 == 0) RoutineEngine.select(d, task, now, ELAPSED + i * 30 * MIN, UTC);
      RoutineEngine.settle(d, now, ELAPSED + i * 30 * MIN, false, UTC);
      chainOk(d, "step " + i + " with " + task);
    }
    long sum = 0L;
    for (Segment s : d.state.segments) sum += s.lengthMs();
    eq(sum, 6 * 30 * MIN, "chain covers exactly the elapsed day so far");
    eq(d.state.consumed("study") + d.state.consumed("sleep"), 6 * 30 * MIN,
        "consumed total equals chain total");
  }

  static void replaceRangeValidation() {
    Data d = RoutineEngine.freshData(BASE, UTC);
    RoutineEngine.freshInstall(d, BASE, UTC);
    RoutineEngine.select(d, "study", BASE, ELAPSED, UTC);
    RoutineEngine.settle(d, BASE + 120 * MIN, ELAPSED + 120 * MIN, false, UTC);
    chainOk(d, "setup");

    // Overlapping replacement that sums to the right length must be rejected.
    List<Segment> overlapping = Arrays.asList(
        new Segment("study", BASE, BASE + 50 * MIN),
        new Segment("sleep", BASE + 20 * MIN, BASE + 30 * MIN));
    Operation rejected = RoutineEngine.replaceRange(d, BASE, BASE + 60 * MIN, overlapping);
    check(!rejected.ok, "overlapping replacement is rejected");
    chainOk(d, "state unchanged after overlap rejection");

    // Non-exact fill rejected.
    List<Segment> shortFill = Arrays.asList(new Segment("study", BASE, BASE + 30 * MIN));
    check(!RoutineEngine.replaceRange(d, BASE, BASE + 60 * MIN, shortFill).ok,
        "underfill is rejected");
    check(!RoutineEngine.replaceRange(d, BASE, BASE + 60 * MIN, new ArrayList<Segment>()).ok,
        "empty replacement for a non-empty range is rejected");
    chainOk(d, "state unchanged after fill rejection");

    // Out-of-range rejected.
    check(!RoutineEngine.backfillSegment(d, "study", BASE - MIN, BASE + MIN).ok,
        "range outside the chain is rejected");
    chainOk(d, "state unchanged after range rejection");

    // Unknown activity rejected.
    check(!RoutineEngine.backfillSegment(d, "nope", BASE, BASE + MIN).ok,
        "unknown activity is rejected");

    // Happy path: re-attribute the first hour to sleep; exact fill accepted.
    List<Segment> good = Arrays.asList(new Segment("sleep", BASE, BASE + 60 * MIN));
    Operation ok = RoutineEngine.replaceRange(d, BASE, BASE + 60 * MIN, good);
    check(ok.ok, "exact-fill replacement accepted");
    eq(d.state.consumed("sleep"), 60 * MIN, "consumption follows the replacement");
    eq(d.state.consumed("study"), 60 * MIN, "the untouched hour is unaffected");
    chainOk(d, "chain consistent after replacement");
  }

  static void editSplitDeleteBackfill() {
    Data d = RoutineEngine.freshData(BASE, UTC);
    RoutineEngine.freshInstall(d, BASE, UTC);
    d.settings.dayMode = RoutineEngine.MODE_FLEXIBLE_LOG;
    RoutineEngine.select(d, "study", BASE, ELAPSED, UTC);
    RoutineEngine.settle(d, BASE + 120 * MIN, ELAPSED + 120 * MIN, false, UTC);
    chainOk(d, "setup");

    // Edit: re-attribute segment 0 (study hour+), same span, no overlap introduced.
    Segment before = d.state.segments.get(0).copy();
    Operation edit = RoutineEngine.editSegment(d, 0, "eat");
    check(edit.ok, "edit accepted");
    eq(d.state.segments.get(0).startMs, before.startMs, "edit keeps the start");
    eq(d.state.segments.get(0).endMs, before.endMs, "edit keeps the end");
    eq(d.state.segments.get(0).activityId, "eat", "edit re-attributes");
    chainOk(d, "chain consistent after edit");

    // Split: two spans at an interior point.
    Segment now = d.state.segments.get(0).copy();
    long at = now.startMs + 30 * MIN;
    check(RoutineEngine.splitSegment(d, 0, at, "walk", "sleep").ok, "split accepted");
    eq(d.state.segments.size(), 2, "split grows the chain by one");
    eq(d.state.segments.get(0).endMs, at, "split left span ends at the split point");
    eq(d.state.segments.get(1).startMs, at, "split right span starts at the split point");
    check(!RoutineEngine.splitSegment(d, 0, now.startMs, "walk", "sleep").ok,
        "split at the boundary is rejected");
    chainOk(d, "chain consistent after split");

    // Delete: attribution removed → untracked span, no fabricated activity time.
    long deletedSpan = d.state.segments.get(0).lengthMs();
    long walkBefore = d.state.consumed("walk");
    check(RoutineEngine.deleteSegment(d, 0).ok, "delete accepted");
    eq(d.state.segments.get(0).activityId, null, "delete leaves an untracked gap");
    eq(d.state.consumed("walk"), walkBefore - deletedSpan, "delete drops the attribution");
    chainOk(d, "chain consistent after delete");
    long sum = 0L;
    for (Segment s : d.state.segments) sum += s.lengthMs();
    eq(sum, 120 * MIN, "the chain stays complete after delete (span kept as untracked)");

    // Backfill: fill the untracked gap back to a task.
    Segment gap = d.state.segments.get(0);
    long gapLen = gap.lengthMs();
    check(RoutineEngine.backfillSegment(d, "walk", gap.startMs, gap.endMs).ok,
        "backfill accepted");
    eq(d.state.segments.get(0).activityId, "walk", "gap is attributed again");
    eq(d.state.consumed("walk"), gapLen, "backfill credits the target");
    chainOk(d, "chain consistent after backfill");

    // Bad edit/split/delete indices rejected without damage.
    check(!RoutineEngine.editSegment(d, 99, "walk").ok, "edit out-of-index rejected");
    check(!RoutineEngine.deleteSegment(d, -1).ok, "delete out-of-index rejected");
    chainOk(d, "chain consistent after rejected ops");
  }

  static void archiveTaskSemantics() {
    Data d = RoutineEngine.freshData(BASE, UTC);
    RoutineEngine.freshInstall(d, BASE, UTC);
    RoutineEngine.select(d, "study", BASE, ELAPSED, UTC);
    RoutineEngine.settle(d, BASE + 30 * MIN, ELAPSED + 30 * MIN, false, UTC);
    RoutineEngine.onTimezoneChanged(d, BASE + 31 * MIN, ELAPSED + 31 * MIN,
        TimeZone.getTimeZone("GMT+00:00")); // snapshot history with study in it

    check(!RoutineEngine.archiveTask(d, d.schedule.otherId, "study", BASE, ELAPSED, UTC).ok,
        "fallback cannot be archived");
    check(!RoutineEngine.archiveTask(d, "study", "sleep", BASE, ELAPSED, UTC).ok,
        "active task cannot be archived");
    check(!RoutineEngine.archiveTask(d, "walk", "nope", BASE, ELAPSED, UTC).ok,
        "archive to unknown recipient rejected");
    eq(d.archived.size(), 0, "no archiving happened");

    RoutineEngine.select(d, "sleep", BASE + 32 * MIN, ELAPSED + 32 * MIN, UTC);
    Operation ok = RoutineEngine.archiveTask(d, "walk", "study", BASE + 32 * MIN,
        ELAPSED + 32 * MIN, UTC);
    check(ok.ok, "archive accepted");
    eq(d.schedule.find("walk"), null, "archived task leaves the live schedule");
    eq(d.archived.size(), 1, "archived task is retained");
    eq(d.archived.get(0).id, "walk", "archived definition keeps identity");
    // History identity: rows keep the id/name in dayTasks.
    boolean historyKeepsIdentity = false;
    for (RoutineEngine.DailyRecord row : d.history)
      for (RoutineEngine.DayTask t : row.tasks)
        if ("walk".equals(t.id)) historyKeepsIdentity = true;
    check(historyKeepsIdentity, "history rows keep the archived task's identity");
    chainOk(d, "chain consistent after archive");
  }

  public static void main(String[] args) {
    chainInvariantsUnderTracking();
    replaceRangeValidation();
    editSplitDeleteBackfill();
    archiveTaskSemantics();
    System.out.println("SegmentLog: " + checks + " checks, " + fails + " failures");
    if (fails > 0) System.exit(1);
    System.out.println("SEGMENT LOG TESTS PASSED");
  }
}
