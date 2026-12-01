package com.timeline24.tracker.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Persisted segment log: the source of truth for what actually happened in a day.
 *
 * <p>Every interval of tracked time is recorded as a segment
 * {@code (activityId, startMs, endMs, kind)}. Gaps the user left in User Left are stored
 * with {@code activityId == null}. Adjacent segments with the same identity are merged so
 * the log stays tiny (roughly one entry per switch or boot).
 */
public final class Segments {
  public static final int KIND_TRACKED = 0;   // ordinary tracked time
  public static final int KIND_BOOT = 1;      // reboot / pre-install downtime charged to the fallback
  public static final int KIND_LEFT = 2;      // User Left gap (activityId == null)

  private Segments() {}

  public static final class Segment {
    /** Null during a User Left gap. */
    public String activityId;
    public long startMs;
    public long endMs;
    public int kind;

    public Segment() {}

    public Segment(String activityId, long startMs, long endMs, int kind) {
      this.activityId = activityId;
      this.startMs = startMs;
      this.endMs = endMs;
      this.kind = kind;
    }

    public long lengthMs() { return Math.max(0L, endMs - startMs); }

    public Segment copy() {
      Segment copy = new Segment();
      copy.activityId = activityId; copy.startMs = startMs; copy.endMs = endMs; copy.kind = kind;
      return copy;
    }

    static boolean sameIdentity(Segment a, Segment b) {
      if (a.kind != b.kind) return false;
      if (a.activityId == null) return b.activityId == null;
      return a.activityId.equals(b.activityId);
    }
  }

  /**
   * Appends {@code [startMs, endMs)} to the log, merging with the previous segment when it
   * is contiguous and has the same identity. Non-positive intervals are ignored.
   */
  public static void append(List<Segment> segments, String activityId, long startMs, long endMs,
      int kind) {
    if (segments == null || endMs <= startMs) return;
    if (!segments.isEmpty()) {
      Segment last = segments.get(segments.size() - 1);
      if (last.endMs == startMs && last.kind == kind
          && (last.activityId == null ? activityId == null : last.activityId.equals(activityId))) {
        last.endMs = endMs;
        return;
      }
      if (startMs < last.endMs) {
        // Overlap validation: clamp forward instead of writing a broken double-booking.
        startMs = last.endMs;
        if (endMs <= startMs) return;
      }
    }
    segments.add(new Segment(activityId, startMs, endMs, kind));
  }

  /** Trims the list so no segment extends beyond {@code endExclusive}; used at day close. */
  public static void clipAt(List<Segment> segments, long endExclusive) {
    if (segments == null) return;
    for (int i = segments.size() - 1; i >= 0; i--) {
      Segment segment = segments.get(i);
      if (segment.startMs >= endExclusive) segments.remove(i);
      else if (segment.endMs > endExclusive) segment.endMs = endExclusive;
    }
  }

  /** Total tracked milliseconds per activity across the given segments. */
  public static long totalFor(List<Segment> segments, String activityId) {
    long total = 0L;
    if (segments == null) return 0L;
    for (Segment segment : segments) {
      if (activityId == null ? segment.activityId == null : activityId.equals(segment.activityId)) {
        total += segment.lengthMs();
      }
    }
    return total;
  }

  public static List<Segment> copyOf(List<Segment> segments) {
    ArrayList<Segment> out = new ArrayList<Segment>();
    if (segments != null) for (Segment segment : segments) out.add(segment.copy());
    return out;
  }
}
