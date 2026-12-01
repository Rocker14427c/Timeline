import com.timeline24.tracker.core.Segments;
import com.timeline24.tracker.core.Segments.Segment;

import java.util.ArrayList;
import java.util.List;

/** Pure-JVM unit tests for the Segments log primitive. */
public final class SegmentsTest {
  static int assertions;
  static final long MIN = 60_000L;

  public static void main(String[] args) {
    appendMergesContiguousSameIdentity();
    appendClampsOverlappingStart();
    appendIgnoresNonPositive();
    clipAtBoundsTheDay();
    totalForAndCopyOf();

    System.out.println("Segments: " + assertions + " assertions passed");
  }

  private static void appendMergesContiguousSameIdentity() {
    List<Segment> log = new ArrayList<Segment>();
    Segments.append(log, "sleep", 0L, 10 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "sleep", 10 * MIN, 20 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "sleep", 20 * MIN, 25 * MIN, Segments.KIND_BOOT);
    Segments.append(log, "eat", 25 * MIN, 30 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, null, 30 * MIN, 40 * MIN, Segments.KIND_LEFT);
    eq(log.size(), 4, "adjacent same-identity segments merge");
    eq(log.size(), 4, "boundaries keep distinct identities separate");
    eq(log.get(0).endMs, 20 * MIN, "merged segment grows to the latest end");
    eq(log.get(0).kind, Segments.KIND_TRACKED, "merge preserves kind");
    eq(log.get(3).activityId, null, "user-left gap keeps a null activity id");
    Segments.append(log, null, 40 * MIN, 50 * MIN, Segments.KIND_LEFT);
    eq(log.size(), 4, "user-left gaps merge too");
    eq(log.get(3).endMs, 50 * MIN, "left gap extended in place");
  }

  private static void appendClampsOverlappingStart() {
    List<Segment> log = new ArrayList<Segment>();
    Segments.append(log, "walk", 0L, 10 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "eat", 5 * MIN, 12 * MIN, Segments.KIND_TRACKED);
    eq(log.size(), 2, "overlapping append is clamped, not double-booked");
    eq(log.get(1).startMs, 10 * MIN, "clamped segment starts at the previous end");
    eq(log.get(1).endMs, 12 * MIN, "clamped segment keeps its own end");
  }

  private static void appendIgnoresNonPositive() {
    List<Segment> log = new ArrayList<Segment>();
    Segments.append(log, "walk", 0L, 0L, Segments.KIND_TRACKED);
    Segments.append(log, "walk", 5 * MIN, 5 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "walk", 9 * MIN, 4 * MIN, Segments.KIND_TRACKED);
    eq(log.size(), 0, "zero/negative length segments are ignored");
  }

  private static void clipAtBoundsTheDay() {
    List<Segment> log = new ArrayList<Segment>();
    Segments.append(log, "sleep", 0L, 60 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "eat", 60 * MIN, 120 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "other", 120 * MIN, 180 * MIN, Segments.KIND_TRACKED);
    Segments.clipAt(log, 90 * MIN);
    eq(log.size(), 2, "segments past the boundary are dropped");
    eq(log.get(1).endMs, 90 * MIN, "segment straddling the boundary is clipped");
  }

  private static void totalForAndCopyOf() {
    List<Segment> log = new ArrayList<Segment>();
    Segments.append(log, "sleep", 0L, 30 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "eat", 30 * MIN, 40 * MIN, Segments.KIND_TRACKED);
    Segments.append(log, "sleep", 40 * MIN, 55 * MIN, Segments.KIND_TRACKED);
    eq(Segments.totalFor(log, "sleep"), 45 * MIN, "totals sum across merged gaps");
    Segment copy = log.get(0).copy();
    copy.endMs = 999L;
    eq(log.get(0).endMs, 30 * MIN, "copy is a deep copy");
    List<Segment> copied = Segments.copyOf(log);
    copied.get(1).activityId = "mutated";
    eq(log.get(1).activityId, "eat", "copyOf is deep");
  }

  private static void eq(String got, String want, String msg) {
    assertions++;
    if (want == null ? got != null : !want.equals(got))
      throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  private static void eq(Object got, Object want, String msg) {
    assertions++;
    if (want == null ? got != null : !want.equals(got))
      throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  private static void eq(long got, long want, String msg) {
    assertions++;
    if (got != want) throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  private static void check(boolean got, String msg) { assertions++; if (!got) throw new AssertionError(msg); }
}
