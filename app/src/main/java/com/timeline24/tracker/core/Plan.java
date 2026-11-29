package com.timeline24.tracker.core;

/**
 * The customizable 24-hour task plan. Pure data + invariants — no Android imports,
 * so it is fully JVM-testable.
 *
 * <p>Invariants enforced by the constructor:
 * <ul>
 *   <li>2..MAX_TASKS tasks, unique non-empty ids and non-empty names;</li>
 *   <li>every limit is &ge; 0 and the limits sum to <b>exactly</b> {@link #DAY_MS}
 *       (24 hours) — time can never be created or destroyed, only moved;</li>
 *   <li>boundaryMinute is a minute-of-day in [0, 1439] (the local wall-clock instant the
 *       tracking day starts at; 0 = 00:00, the shipped default);</li>
 *   <li>overflowId (the catch-all that absorbs everything else) and autoStartId (the task
 *       that starts each new day) both reference tasks present in the plan;</li>
 *   <li>partCount[i] &ge; 1 and partLimits[i] sums to exactly limit[i] — split parts
 *       subdivide a task's budget without changing the 24 h total.</li>
 * </ul>
 *
 * <p>Instances are immutable. Budget edits go through {@link TrackerEngine#moveBudget},
 * which moves milliseconds between two tasks while preserving the total.
 */
public final class Plan {

  public static final long DAY_MS = 24L * 3_600_000L;
  public static final int MAX_TASKS = 12;
  public static final int MIN_TASKS = 2;
  /** Smallest budget the editor will assign to a task (nothing forbids a 0 ms slice in the
      engine itself — that merely completes the task — but the editor stays away from one). */
  public static final long MIN_TASK_MS = 5L * 60_000L;

  public final String[] id;
  public final String[] name;
  public final String[] icon;   // glyph key into the shipped icon palette
  public final String[] style;  // colour palette key (walk/study/eat/sleep/other)
  public final long[] limit;    // milliseconds; total == DAY_MS exactly
  public final int boundaryMinute; // minute of day 0..1439; 0 == 00:00 (shipped default)
  public final String overflowId;
  public final String autoStartId;

  /** Number of parts each task is split into (1 = not split). */
  public final int[] partCount;
  /** partLimits[i][j] = duration of part j of task i; sums to limit[i]. */
  public final long[][] partLimits;

  public Plan(String[] id, String[] name, String[] icon, String[] style, long[] limit,
              int boundaryMinute, String overflowId, String autoStartId) {
    this(id, name, icon, style, limit, boundaryMinute, overflowId, autoStartId, null, null);
  }

  /** Full constructor including split parts. */
  public Plan(String[] id, String[] name, String[] icon, String[] style, long[] limit,
              int boundaryMinute, String overflowId, String autoStartId,
              int[] partCount, long[][] partLimits) {
    if (id == null || name == null || icon == null || style == null || limit == null) {
      throw new IllegalArgumentException("plan arrays must not be null");
    }
    int n = id.length;
    if (n < MIN_TASKS || n > MAX_TASKS) {
      throw new IllegalArgumentException("plan needs " + MIN_TASKS + ".." + MAX_TASKS + " tasks");
    }
    if (name.length != n || icon.length != n || style.length != n || limit.length != n) {
      throw new IllegalArgumentException("plan array lengths differ");
    }
    long total = 0L;
    for (int i = 0; i < n; i++) {
      if (id[i] == null || id[i].trim().isEmpty()) {
        throw new IllegalArgumentException("empty task id at " + i);
      }
      if (name[i] == null || name[i].trim().isEmpty()) {
        throw new IllegalArgumentException("empty task name at " + i);
      }
      if (icon[i] == null || icon[i].trim().isEmpty()) {
        throw new IllegalArgumentException("empty task icon at " + i);
      }
      if (style[i] == null || style[i].trim().isEmpty()) {
        throw new IllegalArgumentException("empty task style at " + i);
      }
      if (limit[i] < 0L) {
        throw new IllegalArgumentException("negative limit at " + i);
      }
      for (int j = i + 1; j < n; j++) {
        if (id[i].equals(id[j])) {
          throw new IllegalArgumentException("duplicate task id " + id[i]);
        }
      }
      total += limit[i];
    }
    if (total != DAY_MS) {
      throw new IllegalArgumentException("plan must total exactly 24h, got " + total + " ms");
    }
    if (boundaryMinute < 0 || boundaryMinute > 1439) {
      throw new IllegalArgumentException("boundary minute out of range: " + boundaryMinute);
    }
    if (!containsId(id, overflowId)) {
      throw new IllegalArgumentException("overflow task not in plan: " + overflowId);
    }
    if (!containsId(id, autoStartId)) {
      throw new IllegalArgumentException("auto-start task not in plan: " + autoStartId);
    }

    // ---- split parts
    int[] pc;
    long[][] pl;
    if (partCount == null || partLimits == null) {
      pc = new int[n];
      pl = new long[n][];
      for (int i = 0; i < n; i++) {
        pc[i] = 1;
        pl[i] = new long[]{limit[i]};
      }
    } else {
      pc = partCount.clone();
      pl = new long[n][];
      for (int i = 0; i < n; i++) {
        if (pc[i] < 1) pc[i] = 1;
        if (partLimits[i] == null || partLimits[i].length != pc[i]) {
          pl[i] = new long[]{limit[i]};
          pc[i] = 1;
        } else {
          pl[i] = partLimits[i].clone();
          long partTotal = 0L;
          for (long p : pl[i]) partTotal += p;
          if (partTotal != limit[i]) {
            // rescale the last part to absorb rounding differences
            long diff = limit[i] - partTotal;
            pl[i][pc[i] - 1] += diff;
          }
        }
      }
    }
    this.id = id.clone();
    this.name = name.clone();
    this.icon = icon.clone();
    this.style = style.clone();
    this.limit = limit.clone();
    this.boundaryMinute = boundaryMinute;
    this.overflowId = overflowId;
    this.autoStartId = autoStartId;
    this.partCount = pc;
    this.partLimits = pl;
  }

  static boolean containsId(String[] ids, String taskId) {
    if (taskId == null) return false;
    for (String v : ids) {
      if (taskId.equals(v)) return true;
    }
    return false;
  }

  public int count() {
    return id.length;
  }

  /** -1 when absent. */
  public int indexOf(String taskId) {
    if (taskId == null) return -1;
    for (int i = 0; i < id.length; i++) {
      if (id[i].equals(taskId)) return i;
    }
    return -1;
  }

  /** Index of the catch-all (absorbs fallback / downtime / deleted tasks' budgets). */
  public int overflowIndex() {
    int i = indexOf(overflowId);
    return i >= 0 ? i : id.length - 1; // constructor guarantees >= 0; defensive
  }

  /** Index of the task that starts every new tracking day. */
  public int autoStartIndex() {
    int i = indexOf(autoStartId);
    return i >= 0 ? i : 0; // constructor guarantees >= 0; defensive
  }

  public long totalMs() {
    long t = 0L;
    for (long l : limit) t += l;
    return t;
  }

  /** True when task {@code i} is split into more than one part. */
  public boolean isSplit(int i) {
    return i >= 0 && i < partCount.length && partCount[i] > 1;
  }

  /** Duration of part {@code j} of task {@code i}. */
  public long partLimit(int i, int j) {
    if (i < 0 || i >= partLimits.length) return 0L;
    if (j < 0 || j >= partLimits[i].length) return 0L;
    return partLimits[i][j];
  }

  /** Shipped defaults = exactly the v1.2 out-of-the-box behaviour (no splits). */
  public static Plan shipped() {
    return new Plan(
        new String[]{"walk", "study", "eat", "sleep", "other"},
        new String[]{"Walk", "Study", "Eat", "Sleep", "Other"},
        new String[]{"walk", "study", "eat", "sleep", "other"},
        new String[]{"walk", "study", "eat", "sleep", "other"},
        new long[]{
            30L * 60_000L,        // Walk  — 30 minutes
            15L * 3_600_000L,     // Study — 15 hours
            30L * 60_000L,        // Eat   — 30 minutes
            6L * 3_600_000L,      // Sleep — 6 hours
            2L * 3_600_000L,      // Other — 2 hours
        },
        0, "other", "sleep");
  }

  /**
   * Rebuilds a valid plan from stored values, repairing mild corruption instead of failing.
   * Structure problems (wrong lengths, bad ids, out-of-range counts) fall back to the shipped
   * plan; a budget-total mismatch is absorbed into (or trimmed from) the overflow task and,
   * when that is impossible, trimmed from the largest tasks — the 24 h total always holds.
   */
  public static Plan repair(String[] id, String[] name, String[] icon, String[] style,
                            long[] limit, int boundaryMinute,
                            String overflowId, String autoStartId) {
    return repair(id, name, icon, style, limit, boundaryMinute, overflowId, autoStartId,
        null, null);
  }

  public static Plan repair(String[] id, String[] name, String[] icon, String[] style,
                            long[] limit, int boundaryMinute,
                            String overflowId, String autoStartId,
                            int[] partCount, long[][] partLimits) {
    if (id == null || name == null || icon == null || style == null || limit == null) {
      return shipped();
    }
    int n = id.length;
    if (n < MIN_TASKS || n > MAX_TASKS) return shipped();
    if (name.length != n || icon.length != n || style.length != n || limit.length != n) {
      return shipped();
    }
    String[] i2 = new String[n], nm2 = new String[n], ic2 = new String[n], st2 = new String[n];
    long[] lm2 = new long[n];
    for (int i = 0; i < n; i++) {
      String v = id[i];
      if (v == null || v.trim().isEmpty()) return shipped();
      v = v.trim();
      for (int j = 0; j < i; j++) {
        if (v.equals(i2[j])) return shipped(); // duplicate ids
      }
      i2[i] = v;
      nm2[i] = (name[i] == null || name[i].trim().isEmpty()) ? "Task " + (i + 1) : name[i].trim();
      ic2[i] = (icon[i] == null || icon[i].trim().isEmpty()) ? "other" : icon[i].trim();
      st2[i] = (style[i] == null || style[i].trim().isEmpty()) ? "other" : style[i].trim();
      lm2[i] = Math.max(0L, limit[i]);
    }
    int min = boundaryMinute < 0 ? 0 : (boundaryMinute > 1439 ? 1439 : boundaryMinute);
    String ov = null, as = null;
    for (String i2s : i2) {
      if (overflowId != null && overflowId.equals(i2s)) ov = i2s;
      if (autoStartId != null && autoStartId.equals(i2s)) as = i2s;
    }
    if (ov == null) ov = i2[n - 1];
    if (as == null) as = i2[0];

    long total = 0L;
    for (long l : lm2) total += l;
    int ovIdx = -1;
    for (int i = 0; i < n; i++) if (i2[i].equals(ov)) ovIdx = i;
    long delta = DAY_MS - total; // positive: add budget; negative: remove
    if (delta > 0L) {
      lm2[ovIdx] += delta;
    } else if (delta < 0L) {
      long need = -delta;
      long take = Math.min(need, lm2[ovIdx]);
      lm2[ovIdx] -= take;
      need -= take;
      while (need > 0L) {
        int best = -1;
        for (int i = 0; i < n; i++) {
          if (i == ovIdx) continue;
          if (best < 0 || lm2[i] > lm2[best]) best = i;
        }
        if (best < 0 || lm2[best] <= 0L) return shipped(); // cannot shrink far enough
        long t = Math.min(need, lm2[best]);
        lm2[best] -= t;
        need -= t;
      }
    }

    // Normalize split parts to match the (possibly repaired) limits.
    int[] pc2 = new int[n];
    long[][] pl2 = new long[n][];
    if (partCount != null && partLimits != null) {
      for (int i = 0; i < n; i++) {
        int c = i < partCount.length ? partCount[i] : 1;
        if (c < 1) c = 1;
        long[] parts = i < partLimits.length && partLimits[i] != null
            ? partLimits[i].clone() : new long[]{lm2[i]};
        if (parts.length != c) {
          parts = new long[]{lm2[i]};
          c = 1;
        }
        long partTotal = 0L;
        for (long p : parts) partTotal += p;
        long diff = lm2[i] - partTotal;
        if (c > 0) parts[c - 1] += diff;
        pc2[i] = c;
        pl2[i] = parts;
      }
    } else {
      for (int i = 0; i < n; i++) {
        pc2[i] = 1;
        pl2[i] = new long[]{lm2[i]};
      }
    }
    return new Plan(i2, nm2, ic2, st2, lm2, min, ov, as, pc2, pl2);
  }

  /** Deep copy (draft editing). */
  public Plan copy() {
    return new Plan(id, name, icon, style, limit, boundaryMinute, overflowId, autoStartId,
        partCount, partLimits);
  }

  public String describe() {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < id.length; i++) {
      if (i > 0) b.append(" · ");
      b.append(name[i]).append(' ').append(limit[i] / 3_600_000L).append('h');
    }
    return b.toString();
  }
}
