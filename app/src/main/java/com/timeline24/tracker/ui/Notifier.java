package com.timeline24.tracker.ui;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import com.timeline24.tracker.MainActivity;
import com.timeline24.tracker.R;
import com.timeline24.tracker.Tracker;
import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Palette;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.util.TimeZone;

/**
 * Notifications: task transitions, User Left, a completed day, and the daily recap.
 *
 * <p>Every alert is derived from settled state and de-duplicated by a transition key, so the
 * same change reached through the app, the widget or the minute tick announces once. There is no
 * foreground service and no exact alarm: a snooze re-arms with the same inexact
 * {@code setAndAllowWhileIdle} wake-up the widget already uses, and quiet hours suppress posting
 * without losing the de-duplication (a suppressed transition is never replayed later).
 */
public final class Notifier {

  public static final String CHANNEL_TRANSITIONS = "transitions";
  public static final String CHANNEL_SUMMARY = "summary";

  private static final int ID_TRANSITION = 1001;
  private static final int ID_STATE = 1002;
  private static final int ID_SUMMARY = 1003;
  private static final int ID_SNOOZE = 1004;

  public static final int PERMISSION_REQUEST = 4711;
  /** Length of the one-tap snooze offered on the notification itself. */
  public static final int QUICK_SNOOZE_MINUTES = 10;

  private Notifier() {}

  // ------------------------------------------------------------------ channels + permission

  public static void ensureChannels(Context c) {
    if (Build.VERSION.SDK_INT < 26) return;
    NotificationManager manager = manager(c);
    if (manager == null) return;
    NotificationChannel transitions = new NotificationChannel(CHANNEL_TRANSITIONS,
        c.getString(R.string.channel_transitions), NotificationManager.IMPORTANCE_DEFAULT);
    transitions.setDescription(c.getString(R.string.channel_transitions_desc));
    transitions.enableLights(false);
    manager.createNotificationChannel(transitions);

    NotificationChannel summary = new NotificationChannel(CHANNEL_SUMMARY,
        c.getString(R.string.channel_summary), NotificationManager.IMPORTANCE_LOW);
    summary.setDescription(c.getString(R.string.channel_summary_desc));
    summary.enableLights(false);
    manager.createNotificationChannel(summary);
  }

  public static boolean permissionGranted(Context c) {
    if (Build.VERSION.SDK_INT < 33) return true;
    return c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
        == PackageManager.PERMISSION_GRANTED;
  }

  /** Asks once on Android 13+. Returns true when posting is allowed right now. */
  public static boolean requestPermission(Activity activity) {
    ensureChannels(activity);
    if (permissionGranted(activity)) return true;
    if (Build.VERSION.SDK_INT >= 33 && !Prefs.notificationAsked(activity)) {
      Prefs.setNotificationAsked(activity);
      activity.requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" },
          PERMISSION_REQUEST);
      return false;
    }
    return false;
  }

  /** True when the user wants alerts and the system has not blocked them. */
  public static boolean canPost(Context c) {
    if (!Prefs.notifications(c)) return false;
    NotificationManager manager = manager(c);
    return manager != null && manager.areNotificationsEnabled() && permissionGranted(c);
  }

  // ------------------------------------------------------------------ observation

  /**
   * Called after every settle (app, widget or tick). Posts at most one notification per
   * transition and never invents a change that the engine did not report.
   */
  public static void observe(Context c, Data data, RoutineEngine.Result result) {
    if (data == null || data.state == null) return;
    long now = System.currentTimeMillis();
    String key = key(data);
    String previous = Prefs.lastNotifiedKey(c);
    if (key.equals(previous)) return;
    Prefs.setLastNotifiedKey(c, key);
    if (!canPost(c)) return;

    boolean newDay = previousDayStart(previous) != data.state.dayStart && previous.length() > 0;
    if (newDay) {
      // A day boundary is not a task transition; the recap covers it instead.
      if (Prefs.summaryNotifications(c)) postSummary(c, data, now);
      cancelTransition(c);
      return;
    }
    if (isSuppressed(c, now)) return;

    if (data.state.phase == Phase.COMPLETED) {
      postCompleted(c, data, now);
      return;
    }
    if (data.state.phase == Phase.USER_LEFT) {
      postUserLeft(c, data, now);
      return;
    }
    if (data.state.phase == Phase.TRACKING && result != null && result.visualChanged) {
      String endedId = previousActiveId(previous);
      Task ended = endedId == null ? null : data.schedule.find(endedId);
      Task running = data.schedule.find(data.state.activeId);
      if (running == null) return;
      boolean sameTask = ended != null && ended.id.equals(running.id);
      postTransition(c, data, sameTask ? null : ended, running, now);
    }
  }

  /** The de-duplication key: which day, which phase, which task. */
  public static String key(Data data) {
    return data.state.dayStart + "|" + data.state.phase.ordinal() + "|"
        + (data.state.activeId == null ? "-" : data.state.activeId);
  }

  private static long previousDayStart(String key) {
    try {
      int at = key.indexOf('|');
      return at > 0 ? Long.parseLong(key.substring(0, at)) : 0L;
    } catch (RuntimeException ignored) {
      return 0L;
    }
  }

  private static String previousActiveId(String key) {
    int at = key.lastIndexOf('|');
    if (at < 0 || at + 1 >= key.length()) return null;
    String id = key.substring(at + 1);
    return "-".equals(id) || id.isEmpty() ? null : id;
  }

  private static boolean isSuppressed(Context c, long now) {
    if (now < Prefs.snoozeUntil(c)) return true;
    TimeZone tz = Prefs.timeZone();
    java.util.Calendar calendar = java.util.Calendar.getInstance(tz);
    calendar.setTimeInMillis(now);
    return Prefs.inQuietHours(c, calendar.get(java.util.Calendar.HOUR_OF_DAY));
  }

  // ------------------------------------------------------------------ posting

  private static void postTransition(Context c, Data data, Task ended, Task running, long now) {
    String title;
    String body;
    if (ended == null) {
      title = c.getString(R.string.notif_transition_title, running.name);
      body = c.getString(R.string.status_active_line, running.name,
          Fmt.hm(RoutineEngine.liveRemainingMs(data, now)));
    } else {
      title = c.getString(R.string.notif_transition_title, ended.name);
      body = c.getString(R.string.notif_transition_body, ended.name,
          Fmt.hm(ended.durationMinutes * RoutineEngine.MINUTE_MS), running.name);
    }
    notify(c, CHANNEL_TRANSITIONS, ID_TRANSITION, title, body, running.icon,
        Palette.colorOf(running), actions(c, true), now);
  }

  private static void postUserLeft(Context c, Data data, long now) {
    String reset = TimeFmt.clock(c, RoutineEngine.nextDayStart(now, Prefs.timeZone(),
        data.dayStartHour));
    notify(c, CHANNEL_TRANSITIONS, ID_STATE, c.getString(R.string.notif_user_left_title),
        c.getString(R.string.notif_user_left_body, reset), RoutineEngine.ICON_OTHER,
        Palette.SLATE, actions(c, true), now);
  }

  private static void postCompleted(Context c, Data data, long now) {
    String reset = TimeFmt.clock(c, RoutineEngine.nextDayStart(now, Prefs.timeZone(),
        data.dayStartHour));
    notify(c, CHANNEL_TRANSITIONS, ID_STATE, c.getString(R.string.notif_completed_title),
        c.getString(R.string.notif_completed_body,
            c.getString(R.string.hero_resets_in, reset)), RoutineEngine.ICON_SLEEP,
        Palette.LAVENDER, actions(c, false), now);
  }

  /** The recap for the day that just closed, taken from the retained history record. */
  public static void postSummary(Context c, Data data, long now) {
    DailyRecord record = newestClosedRecord(data, now);
    if (record == null) return;
    int completed = 0;
    if (record.tasks != null) {
      for (RoutineEngine.DayTask task : record.tasks) {
        if (task.plannedMinutes > 0 && task.actualMs >= task.plannedMinutes
            * RoutineEngine.MINUTE_MS) {
          completed++;
        }
      }
    }
    String title = c.getString(R.string.notif_summary_title, (int) record.completionPercent);
    String body = c.getString(R.string.notif_summary_body, completed, record.recoveryMinutes,
        RoutineEngine.visibleStreak(data.history, Prefs.timeZone(), now, data.dayStartHour));
    // The recap needs no actions: tapping it already opens Today through the content intent.
    notify(c, CHANNEL_SUMMARY, ID_SUMMARY, title, body, RoutineEngine.ICON_PLAN, Palette.EMERALD,
        null, now);
  }

  private static DailyRecord newestClosedRecord(Data data, long now) {
    if (data.history == null || data.history.isEmpty()) return null;
    long today = RoutineEngine.startOfDay(now, Prefs.timeZone(), data.dayStartHour);
    DailyRecord best = null;
    for (DailyRecord record : data.history) {
      if (record.dayStart != today && (best == null || record.dayStart > best.dayStart)) {
        best = record;
      }
    }
    return best;
  }

  /** Re-posts the current state after a snooze, so the reminder is never about stale state. */
  public static void repostCurrent(Context c) {
    Prefs.setSnoozeUntil(c, 0L);
    if (!canPost(c)) return;
    Data data = Tracker.load(c);
    long now = System.currentTimeMillis();
    if (data.state.phase == Phase.USER_LEFT) {
      postUserLeft(c, data, now);
    } else if (data.state.phase == Phase.COMPLETED) {
      postCompleted(c, data, now);
    } else if (data.state.phase == Phase.TRACKING) {
      Task running = data.schedule.find(data.state.activeId);
      if (running != null) postTransition(c, data, null, running, now);
    }
  }

  /** Quietens transition alerts for {@code minutes} and re-arms one inexact wake-up. */
  public static long snooze(Context c, int minutes) {
    long until = System.currentTimeMillis() + Math.max(1, minutes) * RoutineEngine.MINUTE_MS;
    Prefs.setSnoozeUntil(c, until);
    try {
      android.app.AlarmManager alarms =
          (android.app.AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
      Intent intent = new Intent(c, NotificationReceiver.class)
          .setAction(NotificationReceiver.ACTION_SNOOZE_FIRE);
      PendingIntent pending = PendingIntent.getBroadcast(c, ID_SNOOZE, intent,
          PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      long trigger = android.os.SystemClock.elapsedRealtime() + (until - System.currentTimeMillis());
      if (alarms != null) {
        alarms.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger,
            pending);
      }
    } catch (Throwable ignored) {
      // Without the wake-up the next app or widget sync still clears the snooze.
    }
    return until;
  }

  public static void cancelAll(Context c) {
    NotificationManager manager = manager(c);
    if (manager == null) return;
    manager.cancel(ID_TRANSITION);
    manager.cancel(ID_STATE);
    manager.cancel(ID_SUMMARY);
  }

  private static void cancelTransition(Context c) {
    NotificationManager manager = manager(c);
    if (manager != null) manager.cancel(ID_TRANSITION);
  }

  private static void notify(Context c, String channel, int id, String title, String body,
      int iconIndex, int color, Notification.Action[] actions, long when) {
    try {
      Notification.Builder builder = new Notification.Builder(c, channel)
          .setSmallIcon(R.drawable.ic_home)
          .setContentTitle(title)
          .setContentText(body)
          .setStyle(new Notification.BigTextStyle().bigText(body))
          .setContentIntent(openAction(c))
          .setAutoCancel(true)
          .setWhen(when)
          .setShowWhen(true)
          .setColor(color)
          .setOnlyAlertOnce(true);
      if (actions != null) {
        for (Notification.Action action : actions) builder.addAction(action);
      }
      NotificationManager manager = manager(c);
      if (manager != null) manager.notify(id, builder.build());
    } catch (Throwable ignored) {
      // A notification must never be able to break settlement or the widget.
    }
  }

  private static PendingIntent openAction(Context c) {
    Intent intent = new Intent(c, MainActivity.class).setAction(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return PendingIntent.getActivity(c, 11, intent,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private static Notification.Action[] actions(Context c, boolean snoozable) {
    if (snoozable) {
      Intent snooze = new Intent(c, NotificationReceiver.class)
          .setAction(NotificationReceiver.ACTION_SNOOZE)
          .putExtra("minutes", QUICK_SNOOZE_MINUTES);
      PendingIntent pending = PendingIntent.getBroadcast(c, 12, snooze,
          PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      return new Notification.Action[] {
          new Notification.Action.Builder(null,
              c.getString(R.string.notif_snooze_10), pending).build(),
          new Notification.Action.Builder(null, c.getString(R.string.notif_open), openAction(c))
              .build() };
    }
    return new Notification.Action[] {
        new Notification.Action.Builder(null, c.getString(R.string.notif_open), openAction(c))
            .build() };
  }

  private static NotificationManager manager(Context c) {
    return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
  }
}
