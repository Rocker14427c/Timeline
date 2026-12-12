package com.timeline24.tracker.ui;

import android.content.Context;
import android.text.format.DateFormat;

import com.timeline24.tracker.R;
import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.RoutineEngine;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;

/**
 * Locale- and preference-aware time formatting for the app layer.
 *
 * <p>The 12/24-hour choice follows the explicit user setting when one exists and the device
 * locale otherwise. Durations reuse {@link Fmt} so the app and the widget never disagree about
 * how much time is left.
 */
public final class TimeFmt {

  private TimeFmt() {}

  public static boolean use24Hour(Context c) {
    Boolean explicit = Prefs.use24HourFormat(c);
    if (explicit != null) return explicit.booleanValue();
    return DateFormat.is24HourFormat(c);
  }

  /** "14:05" or "2:05 PM". */
  public static String clock(Context c, long epochMs) {
    return format(c, epochMs, use24Hour(c) ? "HH:mm" : "h:mm a");
  }

  /** A whole hour rendered with the user's format, for the day-boundary picker. */
  public static String hourLabel(Context c, int hourOfDay) {
    Calendar calendar = Calendar.getInstance(Prefs.timeZone());
    calendar.set(Calendar.HOUR_OF_DAY, hourOfDay);
    calendar.set(Calendar.MINUTE, 0);
    calendar.set(Calendar.SECOND, 0);
    calendar.set(Calendar.MILLISECOND, 0);
    return clock(c, calendar.getTimeInMillis());
  }

  /** "Mon, 12 Feb". */
  public static String dayLabel(Context c, long epochMs) {
    return format(c, epochMs, "EEE, d MMM");
  }

  /** "Monday, 12 February 2026". */
  public static String dateFull(Context c, long epochMs) {
    return format(c, epochMs, "EEEE, d MMMM yyyy");
  }

  /** One weekday letter/abbreviation for chart axes. */
  public static String weekdayShort(Context c, long epochMs) {
    return format(c, epochMs, "EEE");
  }

  /** "Today" / "Yesterday" / the day label, measured in tracking days. */
  public static String relativeDay(Context c, long dayStart, long now, int dayStartHour) {
    long today = RoutineEngine.startOfDay(now, Prefs.timeZone(), dayStartHour);
    if (dayStart == today) return c.getString(R.string.today);
    Calendar calendar = Calendar.getInstance(Prefs.timeZone());
    calendar.setTimeInMillis(today);
    calendar.add(Calendar.DAY_OF_YEAR, -1);
    if (dayStart == RoutineEngine.startOfDay(calendar.getTimeInMillis(), Prefs.timeZone(),
        dayStartHour)) {
      return c.getString(R.string.yesterday);
    }
    return dayLabel(c, dayStart);
  }

  /** HH:MM:SS, used by the hero countdown (never negative, never padded beyond 24h). */
  public static String countdown(long ms) {
    long value = ms < 0L ? 0L : ms;
    long hours = Math.min(23L, value / RoutineEngine.HOUR_MS);
    long minutes = (value % RoutineEngine.HOUR_MS) / RoutineEngine.MINUTE_MS;
    long seconds = (value % RoutineEngine.MINUTE_MS) / 1000L;
    return pad(hours) + ":" + pad(minutes) + ":" + pad(seconds);
  }

  private static String pad(long value) {
    return value < 10L ? "0" + value : String.valueOf(value);
  }

  /** Duration such as "5h 20m" — identical to the widget's wording. */
  public static String hm(long ms) {
    return Fmt.hm(ms);
  }

  private static String format(Context c, long epochMs, String pattern) {
    SimpleDateFormat formatter = new SimpleDateFormat(pattern, Prefs.locale(c));
    formatter.setTimeZone(Prefs.timeZone());
    return formatter.format(new Date(epochMs));
  }
}
