package com.timeline24.tracker.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import com.timeline24.tracker.core.Palette;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * User preferences: theme, accent, formatting, notifications, widget options and the
 * first-run gates.
 *
 * <p>Deliberately stored in its own SharedPreferences file, separate from the mirrored
 * tracker-state store, so a settings write can never interfere with the atomic state
 * persistence that protects time accounting.
 */
public final class Prefs {

  public static final int THEME_SYSTEM = 0;
  public static final int THEME_DARK = 1;
  public static final int THEME_LIGHT = 2;
  public static final int THEME_AMOLED = 3;

  public static final int WIDGET_THEME_AUTO = 0;
  public static final int WIDGET_THEME_DARK = 1;
  public static final int WIDGET_THEME_LIGHT = 2;

  public static final int WEEK_START_SUNDAY = 0;
  public static final int WEEK_START_MONDAY = 1;
  public static final int WEEK_START_SATURDAY = 6;

  /** Quiet hours are off when the start hour is negative. */
  public static final int QUIET_OFF = -1;

  private static final String FILE = "tracker_prefs";

  private Prefs() {}

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
  }

  // ------------------------------------------------------------------ appearance

  public static int theme(Context c) {
    return prefs(c).getInt("theme", THEME_DARK);
  }

  public static void setTheme(Context c, int theme) {
    prefs(c).edit().putInt("theme", theme).apply();
  }

  /** Accent as a {@link Palette#SWATCHES} index; 0 falls back to the theme's own accent. */
  public static int accentIndex(Context c) {
    return prefs(c).getInt("accent", 0);
  }

  public static void setAccentIndex(Context c, int index) {
    prefs(c).edit().putInt("accent", Math.max(0, Math.min(Palette.SWATCHES.length - 1, index))).apply();
  }

  /** True when the resolved theme (including "System") renders light surfaces. */
  public static boolean isLight(Context c) {
    int theme = theme(c);
    if (theme == THEME_LIGHT) return true;
    if (theme == THEME_DARK || theme == THEME_AMOLED) return false;
    return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_NO;
  }

  /** The widget renders with explicit colours; this resolves "match app" to dark or light. */
  public static boolean widgetIsLight(Context c) {
    int mode = prefs(c).getInt("widgetTheme", WIDGET_THEME_AUTO);
    if (mode == WIDGET_THEME_LIGHT) return true;
    if (mode == WIDGET_THEME_DARK) return false;
    return isLight(c);
  }

  public static int widgetThemeMode(Context c) {
    return prefs(c).getInt("widgetTheme", WIDGET_THEME_AUTO);
  }

  public static void setWidgetThemeMode(Context c, int mode) {
    prefs(c).edit().putInt("widgetTheme", mode).apply();
  }

  public static boolean widgetCompact(Context c) {
    return prefs(c).getBoolean("widgetCompact", false);
  }

  public static void setWidgetCompact(Context c, boolean compact) {
    prefs(c).edit().putBoolean("widgetCompact", compact).apply();
  }

  // ------------------------------------------------------------------ formatting

  /** Null means "follow the device locale", which is the default. */
  public static Boolean use24HourFormat(Context c) {
    if (!prefs(c).contains("time24")) return null;
    return prefs(c).getBoolean("time24", true);
  }

  public static void set24HourFormat(Context c, boolean use24) {
    prefs(c).edit().putBoolean("time24", use24).apply();
  }

  public static void clearTimeFormat(Context c) {
    prefs(c).edit().remove("time24").apply();
  }

  public static int weekStart(Context c) {
    int stored = prefs(c).getInt("weekStart", -1);
    if (stored >= 0) return stored;
    return Calendar.getInstance().getFirstDayOfWeek();
  }

  public static void setWeekStart(Context c, int day) {
    prefs(c).edit().putInt("weekStart", day).apply();
  }

  public static Locale locale(Context c) {
    return c.getResources().getConfiguration().locale;
  }

  /**
   * The in-app language override: {@link Lang#SYSTEM}, {@code "en"} or {@code "hi"}. Stored as a tag
   * rather than an index so a third bundled language later needs no migration.
   */
  public static String language(Context c) {
    return prefs(c).getString("language", Lang.SYSTEM);
  }

  public static void setLanguage(Context c, String code) {
    prefs(c).edit().putString("language",
        code == null || code.length() == 0 ? Lang.SYSTEM : code).apply();
  }

  public static TimeZone timeZone() {
    return TimeZone.getDefault();
  }

  // ------------------------------------------------------------------ feedback

  public static boolean haptics(Context c) {
    return prefs(c).getBoolean("haptics", true);
  }

  public static void setHaptics(Context c, boolean enabled) {
    prefs(c).edit().putBoolean("haptics", enabled).apply();
  }

  public static boolean notifications(Context c) {
    return prefs(c).getBoolean("notifications", true);
  }

  public static void setNotifications(Context c, boolean enabled) {
    prefs(c).edit().putBoolean("notifications", enabled).apply();
  }

  public static boolean summaryNotifications(Context c) {
    return prefs(c).getBoolean("summaryNotifications", true);
  }

  public static void setSummaryNotifications(Context c, boolean enabled) {
    prefs(c).edit().putBoolean("summaryNotifications", enabled).apply();
  }

  public static int quietStart(Context c) {
    return prefs(c).getInt("quietStart", QUIET_OFF);
  }

  public static int quietEnd(Context c) {
    return prefs(c).getInt("quietEnd", 7);
  }

  public static void setQuietHours(Context c, int startHour, int endHour) {
    prefs(c).edit().putInt("quietStart", startHour).putInt("quietEnd", endHour).apply();
  }

  /** True when {@code hourOfDay} falls inside the configured quiet window (wraps midnight). */
  public static boolean inQuietHours(Context c, int hourOfDay) {
    int start = quietStart(c);
    if (start < 0) return false;
    int end = quietEnd(c);
    if (start == end) return hourOfDay == start;
    if (start < end) return hourOfDay >= start && hourOfDay < end;
    return hourOfDay >= start || hourOfDay < end;
  }

  // ------------------------------------------------------------------ first-run gates

  /**
   * True once onboarding has been seen. The v1.3 flag lived in {@code app_preferences}, so an
   * upgrade keeps its answer instead of greeting a returning user with the tour again.
   */
  public static boolean onboardingSeen(Context c) {
    if (prefs(c).getBoolean("onboardingSeen", false)) return true;
    return c.getSharedPreferences("app_preferences", Context.MODE_PRIVATE)
        .getBoolean("onboarding_complete", false);
  }

  public static void setOnboardingSeen(Context c) {
    prefs(c).edit().putBoolean("onboardingSeen", true).apply();
  }

  /** The battery-optimization request is asked once; skipping is remembered forever. */
  public static boolean batteryAsked(Context c) {
    return prefs(c).getBoolean("batteryAsked", false);
  }

  public static void setBatteryAsked(Context c) {
    prefs(c).edit().putBoolean("batteryAsked", true).apply();
  }

  public static boolean notificationAsked(Context c) {
    return prefs(c).getBoolean("notificationAsked", false);
  }

  public static void setNotificationAsked(Context c) {
    prefs(c).edit().putBoolean("notificationAsked", true).apply();
  }

  /** Set when a corrupted payload was recovered from the mirror; shown once in the app. */
  public static boolean stateRecovered(Context c) {
    return prefs(c).getBoolean("stateRecovered", false);
  }

  public static void setStateRecovered(Context c, boolean recovered) {
    prefs(c).edit().putBoolean("stateRecovered", recovered).apply();
  }

  // ------------------------------------------------------------------ notifications

  /**
   * Identifies the transition that was last announced (day start + active id + phase), so the
   * same change reached through the app, the widget or the minute tick notifies only once.
   */
  public static String lastNotifiedKey(Context c) {
    return prefs(c).getString("lastNotifiedKey", "");
  }

  public static void setLastNotifiedKey(Context c, String key) {
    prefs(c).edit().putString("lastNotifiedKey", key == null ? "" : key).apply();
  }

  /** Transition alerts stay quiet until this wall-clock instant (snooze). */
  public static long snoozeUntil(Context c) {
    return prefs(c).getLong("snoozeUntil", 0L);
  }

  public static void setSnoozeUntil(Context c, long epochMs) {
    prefs(c).edit().putLong("snoozeUntil", epochMs).apply();
  }

  // ------------------------------------------------------------------ backups

  /** Wall-clock time of the last successful export, used by the backup reminder. */
  public static long lastBackupAt(Context c) {
    return prefs(c).getLong("lastBackupAt", 0L);
  }

  public static void setLastBackupAt(Context c, long epochMs) {
    prefs(c).edit().putLong("lastBackupAt", epochMs).apply();
  }

  /** The reminder is dismissed for a week rather than nagging on every launch. */
  public static long backupReminderAfter(Context c) {
    return prefs(c).getLong("backupReminderAfter", 0L);
  }

  public static void setBackupReminderAfter(Context c, long epochMs) {
    prefs(c).edit().putLong("backupReminderAfter", epochMs).apply();
  }

  /** Mirrors the engine's day-start hour so Settings can show it without loading state. */
  public static int dayStartHour(Context c) {
    return prefs(c).getInt("dayStartHour", 0);
  }

  public static void setDayStartHour(Context c, int hour) {
    prefs(c).edit().putInt("dayStartHour", Math.max(0, Math.min(23, hour))).apply();
  }
}
