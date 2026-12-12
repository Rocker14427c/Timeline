package com.timeline24.tracker.core;

import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DayTask;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Read-only aggregates over retained history: CSV export, weekly bars and per-task trends.
 *
 * <p>Pure Java and allocation-light so the charts and the on-device export can share one
 * implementation that the JVM test suite can verify. Nothing here fabricates data: a day with
 * no record contributes zeros, and only days the engine actually retained are ever reported.
 */
public final class Reports {

  private Reports() {}

  /** A planned-vs-actual pair, in minutes. */
  public static final class Totals {
    public long plannedMinutes;
    public long actualMinutes;
  }

  // ------------------------------------------------------------------ export

  /**
   * CSV of every retained day: one row per planned task with the day-level columns repeated,
   * so the file opens directly in a spreadsheet. RFC-4180 quoting; UTF-8; CRLF-free.
   */
  public static String exportCsv(Data d, TimeZone tz) {
    StringBuilder out = new StringBuilder();
    out.append("date,day_start_local,task_id,task_name,planned_minutes,actual_minutes,")
        .append("interrupted,day_completed,day_user_left,recovery_minutes,adjustments\n");
    if (d == null || d.history.isEmpty()) return out.toString();
    SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
    SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
    date.setTimeZone(tz);
    stamp.setTimeZone(tz);
    for (DailyRecord record : d.history) {
      String day = date.format(new Date(record.dayStart));
      String start = stamp.format(new Date(record.dayStart));
      String notes = join(record.adjustments, " | ");
      if (record.tasks.isEmpty()) {
        appendRow(out, day, start, "", "", 0, 0, false, record, notes);
        continue;
      }
      for (DayTask task : record.tasks) {
        appendRow(out, day, start, task.id, task.name, task.plannedMinutes,
            Math.round(task.actualMs / RoutineEngine.MINUTE_MS), task.interrupted, record, notes);
      }
    }
    return out.toString();
  }

  private static void appendRow(StringBuilder out, String day, String start, String id,
      String name, long planned, long actual, boolean interrupted, DailyRecord record,
      String notes) {
    out.append(quote(day)).append(',')
        .append(quote(start)).append(',')
        .append(quote(id)).append(',')
        .append(quote(name)).append(',')
        .append(planned).append(',')
        .append(actual).append(',')
        .append(interrupted ? "yes" : "no").append(',')
        .append(record.qualifying ? "yes" : "no").append(',')
        .append(record.userLeft ? "yes" : "no").append(',')
        .append(record.recoveryMinutes).append(',')
        .append(quote(notes)).append('\n');
  }

  /** JSON export body (the same versioned payload the app persists, plus a readable header). */
  public static String exportJsonHeader(long exportedAt, TimeZone tz, int dayCount) {
    SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
    stamp.setTimeZone(tz);
    return "{\"app\":\"24H Activity Tracker\",\"exportedAt\":\"" + stamp.format(new Date(exportedAt))
        + "\",\"timeZone\":\"" + escape(tz.getID()) + "\",\"days\":" + dayCount + ",";
  }

  // ------------------------------------------------------------------ charts

  /** Day boundaries of the last {@code days} tracking days, oldest first. */
  public static long[] recentDayStarts(Data d, TimeZone tz, long now, int days) {
    int count = Math.max(1, days);
    int hour = d == null ? 0 : d.dayStartHour;
    long[] out = new long[count];
    long cursor = RoutineEngine.startOfDay(now, tz, hour);
    for (int i = count - 1; i >= 0; i--) {
      out[i] = cursor;
      cursor = previousDay(cursor, tz, hour);
    }
    return out;
  }

  private static long previousDay(long dayStart, TimeZone tz, int hour) {
    Calendar c = Calendar.getInstance(tz);
    c.setTimeInMillis(dayStart);
    c.add(Calendar.DAY_OF_YEAR, -1);
    return RoutineEngine.startOfDay(c.getTimeInMillis(), tz, hour);
  }

  private static DailyRecord recordFor(Data d, long dayStart) {
    if (d == null) return null;
    for (int i = d.history.size() - 1; i >= 0; i--) {
      DailyRecord record = d.history.get(i);
      if (record.dayStart == dayStart) return record;
    }
    return null;
  }

  /** Minutes actually tracked per day for the last {@code days} tracking days. */
  public static int[] actualMinutesPerDay(Data d, TimeZone tz, long now, int days) {
    long[] starts = recentDayStarts(d, tz, now, days);
    int[] out = new int[starts.length];
    for (int i = 0; i < starts.length; i++) {
      DailyRecord record = recordFor(d, starts[i]);
      if (record == null) continue;
      long total = 0L;
      for (DayTask task : record.tasks) total += task.actualMs;
      out[i] = (int) Math.min(Integer.MAX_VALUE, total / RoutineEngine.MINUTE_MS);
    }
    return out;
  }

  /** Minutes planned per day for the last {@code days} tracking days. */
  public static int[] plannedMinutesPerDay(Data d, TimeZone tz, long now, int days) {
    long[] starts = recentDayStarts(d, tz, now, days);
    int[] out = new int[starts.length];
    for (int i = 0; i < starts.length; i++) {
      DailyRecord record = recordFor(d, starts[i]);
      if (record == null) continue;
      long total = 0L;
      for (DayTask task : record.tasks) total += task.plannedMinutes;
      out[i] = (int) Math.min(Integer.MAX_VALUE, total);
    }
    return out;
  }

  /** Completion percentage per day (0 when the day has no record). */
  public static int[] completionPerDay(Data d, TimeZone tz, long now, int days) {
    long[] starts = recentDayStarts(d, tz, now, days);
    int[] out = new int[starts.length];
    for (int i = 0; i < starts.length; i++) {
      DailyRecord record = recordFor(d, starts[i]);
      out[i] = record == null ? 0 : Math.max(0, Math.min(100, record.completionPercent));
    }
    return out;
  }

  /** Planned/actual minutes per task id, summed over the retained history (oldest first). */
  public static LinkedHashMap<String, Totals> perTaskTotals(Data d) {
    LinkedHashMap<String, Totals> out = new LinkedHashMap<String, Totals>();
    if (d == null) return out;
    for (DailyRecord record : d.history) {
      for (DayTask task : record.tasks) {
        Totals totals = out.get(task.id);
        if (totals == null) { totals = new Totals(); out.put(task.id, totals); }
        totals.plannedMinutes += task.plannedMinutes;
        totals.actualMinutes += task.actualMs / RoutineEngine.MINUTE_MS;
      }
    }
    return out;
  }

  /** Most recent display name and identity per task id, for labelling the trend rows. */
  public static LinkedHashMap<String, DayTask> latestTaskSnapshots(Data d) {
    LinkedHashMap<String, DayTask> out = new LinkedHashMap<String, DayTask>();
    if (d == null) return out;
    for (DailyRecord record : d.history) {
      for (DayTask task : record.tasks) out.put(task.id, task);
    }
    return out;
  }

  /** Completed ("qualifying") days in the retained window — the weekly summary card. */
  public static int qualifyingDays(Data d) {
    if (d == null) return 0;
    int count = 0;
    for (DailyRecord record : d.history) if (record.qualifying) count++;
    return count;
  }

  /** Days in the retained window that ended unresolved (User Left). */
  public static int unresolvedDays(Data d) {
    if (d == null) return 0;
    int count = 0;
    for (DailyRecord record : d.history) if (record.userLeft && !record.qualifying) count++;
    return count;
  }

  /** Minutes recovered across the retained window. */
  public static int recoveredMinutes(Data d) {
    if (d == null) return 0;
    int total = 0;
    for (DailyRecord record : d.history) total += record.recoveryMinutes;
    return total;
  }

  /** The longest run of consecutive qualifying days in the retained window. */
  public static int bestStreak(Data d) {
    if (d == null) return 0;
    int best = 0;
    int run = 0;
    for (DailyRecord record : d.history) {
      if (record.qualifying) { run++; if (run > best) best = run; } else run = 0;
    }
    return best;
  }

  /** 24-hour donut segments for one day: {task index, start minute, end minute}. */
  public static List<int[]> donutSegments(DailyRecord record) {
    List<int[]> out = new ArrayList<int[]>();
    if (record == null) return out;
    int cursor = 0;
    for (int i = 0; i < record.tasks.size(); i++) {
      DayTask task = record.tasks.get(i);
      int minutes = (int) Math.min(1440, Math.max(0, Math.round(task.actualMs
          / (float) RoutineEngine.MINUTE_MS)));
      if (minutes <= 0) continue;
      out.add(new int[] { i, cursor, cursor + minutes });
      cursor += minutes;
    }
    return out;
  }

  // ------------------------------------------------------------------ helpers

  private static String join(List<String> values, String separator) {
    StringBuilder out = new StringBuilder();
    if (values == null) return "";
    for (String value : values) {
      if (value == null || value.length() == 0) continue;
      if (out.length() > 0) out.append(separator);
      out.append(value);
    }
    return out.toString();
  }

  private static String quote(String value) {
    String text = value == null ? "" : value;
    if (text.indexOf(',') < 0 && text.indexOf('"') < 0 && text.indexOf('\n') < 0) return text;
    return "\"" + escape(text) + "\"";
  }

  private static String escape(String value) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '"') out.append("\"\"");
      else if (c == '\n' || c == '\r') out.append(' ');
      else out.append(c);
    }
    return out.toString();
  }
}
