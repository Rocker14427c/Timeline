package com.timeline24.tracker;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import android.widget.RemoteViews;

import com.timeline24.tracker.core.BackupCodec;
import com.timeline24.tracker.core.Reports;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.ui.Lang;
import com.timeline24.tracker.ui.Notifier;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Result;

import java.util.List;
import java.util.TimeZone;

/** Android persistence/scheduling boundary. RoutineEngine is the only tracking source of truth. */
public final class Tracker {
  private static final String TAG = "Tracker24";
  public static final String ACTION_TICK = "com.timeline24.tracker.TICK";
  public static final String ACTION_REFRESH = "com.timeline24.tracker.REFRESH";
  public static final String ACTION_TAP = "com.timeline24.tracker.TAP";

  private static final String PREFS = "tracker_state";
  private static final String PREFS_MIRROR = "tracker_state_mirror";
  private static final Object LOCK = new Object();
  private static final int TICK_RC = 42;
  private static final int LIST_TAP_RC = 200;

  private Tracker() {}

  private interface Change {
    Operation apply(Data data, long now, long elapsed, TimeZone tz);
  }

  public static final class SyncOutcome {
    public final Data data;
    public final Result result;
    public final long now;
    SyncOutcome(Data data, Result result, long now) {
      this.data = data; this.result = result; this.now = now;
    }
  }

  // ---------------------------------------------------------------- persistence

  private static Data readPayload(SharedPreferences preferences) {
    if (preferences == null || !preferences.contains("payload")) return null;
    try { return RoutineCodec.decode(preferences.getString("payload", null)); }
    catch (Throwable ignored) { return null; }
  }

  /**
   * True when a payload had to be taken from the mirror because the primary store was unreadable.
   * The UI shows this once as the "state recovered" note instead of staying silent about it.
   */
  private static boolean mirrorRescue;

  public static boolean mirrorRescueUsed() {
    return mirrorRescue;
  }

  /**
   * Reads the rescue latch and clears it. {@code refresh()} runs many times per process, so a plain
   * read would re-arm the "state recovered" note on every refresh and undo a dismissal the moment
   * the user makes it. Consuming the latch keeps the note announced exactly once per rescue, which
   * is what the field comment promises; the persisted preference then owns the dismissal.
   */
  public static boolean consumeMirrorRescue() {
    boolean used = mirrorRescue;
    mirrorRescue = false;
    return used;
  }

  private static Data ensureLocked(Context context) {
    SharedPreferences primary = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    SharedPreferences mirror = context.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE);
    Data a = readPayload(primary); Data b = readPayload(mirror);
    long stampA = a == null ? Long.MIN_VALUE : primary.getLong("savedAt", 0L);
    long stampB = b == null ? Long.MIN_VALUE : mirror.getLong("savedAt", 0L);
    if (a == null && b != null) mirrorRescue = true;
    Data data = stampB > stampA ? b : a;
    if (data == null) {
      // One-time migration from the fixed-index v1.2 state. Keep all elapsed time and anchors.
      data = migrateLegacy(primary);
      if (data == null) data = migrateLegacy(mirror);
      if (data == null) {
        // Nothing to migrate either: this is a first install, so the first day starts now rather
        // than at the next boundary. Only this path asks for it - a migrated or rescued state keeps
        // whatever day it already had.
        long now = System.currentTimeMillis();
        TimeZone tz = TimeZone.getDefault();
        data = RoutineEngine.freshData(now, tz);
        RoutineEngine.beginFirstDay(data, now, SystemClock.elapsedRealtime(), tz);
      }
      persistLocked(context, data);
    }
    return data;
  }

  private static Data migrateLegacy(SharedPreferences preferences) {
    if (preferences == null || preferences.contains("payload")
        || preferences.getInt("v", 0) != 1) return null;
    try {
      long now = System.currentTimeMillis();
      TimeZone tz = TimeZone.getDefault();
      Data data = new Data();
      data.schedule = RoutineEngine.defaultSchedule();
      RoutineEngine.State state = new RoutineEngine.State();
      int phase = preferences.getInt("phase", 0);
      if (phase == 1) state.phase = RoutineEngine.Phase.TRACKING;
      else if (phase == 2) state.phase = RoutineEngine.Phase.USER_LEFT;
      else state.phase = RoutineEngine.Phase.WAITING;
      String[] ids = { "walk", "study", "eat", "sleep", RoutineEngine.OTHER_ID };
      int oldActive = preferences.getInt("active", -1);
      state.activeId = oldActive >= 0 && oldActive < ids.length ? ids[oldActive] : null;
      state.dayStart = preferences.getLong("dayStart", 0L);
      state.nextMidnight = preferences.getLong("nextMidnight", RoutineEngine.nextMidnight(now, tz));
      state.lastSettleWall = preferences.getLong("lastWall", now);
      state.lastSettleElapsed = preferences.getLong("lastElapsed", 0L);
      state.unresolvedUserLeft = state.phase == RoutineEngine.Phase.USER_LEFT;
      for (int i = 0; i < ids.length; i++) {
        long consumed = Math.max(0L, preferences.getLong("c" + i, 0L));
        state.consumedMs.put(ids[i], consumed); state.splitPartIndex.put(ids[i], 0);
      }
      if (state.dayStart > 0L) {
        for (RoutineEngine.Task task : data.schedule.tasks) {
          RoutineEngine.DayTask snapshot = new RoutineEngine.DayTask();
          snapshot.id = task.id; snapshot.name = task.name; snapshot.icon = task.icon;
          snapshot.plannedMinutes = task.durationMinutes;
          state.dayTasks.add(snapshot);
        }
      }
      data.state = state;
      RoutineEngine.updateTodayRecord(data, tz);
      return data;
    } catch (Throwable t) {
      Log.w(TAG, "legacy state migration failed", t);
      return null;
    }
  }

  private static void persistLocked(Context context, Data data) {
    try {
      RoutineEngine.updateTodayRecord(data, TimeZone.getDefault());
      String payload = RoutineCodec.encode(data);
      SharedPreferences primary = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
      SharedPreferences mirror = context.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE);
      long previous = Math.max(primary.getLong("savedAt", 0L), mirror.getLong("savedAt", 0L));
      long savedAt = Math.max(System.currentTimeMillis(), previous + 1L);
      write(mirror, payload, savedAt);
      write(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), payload, savedAt);
    } catch (Throwable t) {
      Log.e(TAG, "Could not persist tracker state", t);
    }
  }

  private static void write(SharedPreferences preferences, String payload, long savedAt) {
    preferences.edit().clear().putInt("v", 2).putLong("savedAt", savedAt)
        .putString("payload", payload).commit();
  }

  /** Read a detached view of the persisted schedule and runtime. */
  public static Data load(Context context) {
    synchronized (LOCK) { return ensureLocked(context).copy(); }
  }

  // ---------------------------------------------------------------- core sync

  public static SyncOutcome sync(Context context, boolean forceBoot) {
    synchronized (LOCK) {
      Data data = ensureLocked(context);
      long now = System.currentTimeMillis();
      long elapsed = SystemClock.elapsedRealtime();
      boolean boot = forceBoot || RoutineEngine.looksLikeReboot(data.state, now, elapsed);
      Result result = RoutineEngine.settle(data, now, elapsed, boot, TimeZone.getDefault());
      persistLocked(context, data);
      schedule(context, data, now);
      Notifier.observe(Lang.wrap(context), data, result);
      return new SyncOutcome(data.copy(), result, now);
    }
  }

  public static void syncQuiet(Context context) {
    try { sync(context, false); }
    catch (Throwable t) { Log.w(TAG, "quiet sync failed", t); }
  }

  public static void tick(Context context) {
    try { syncAndRender(context, false); }
    catch (Throwable t) { Log.w(TAG, "tick failed", t); }
  }

  public static SyncOutcome syncAndRender(Context context, boolean forceBoot) {
    SyncOutcome outcome = sync(context, forceBoot);
    push(context, outcome.data);
    return outcome;
  }

  /** A tap in the widget and app uses the same transition and synchronously repaints all views. */
  public static void onSelect(Context context, String taskId) {
    synchronized (LOCK) {
      try {
        Data data = ensureLocked(context);
        long now = System.currentTimeMillis(); long elapsed = SystemClock.elapsedRealtime();
        boolean boot = RoutineEngine.looksLikeReboot(data.state, now, elapsed);
        if (boot) RoutineEngine.settle(data, now, elapsed, true, TimeZone.getDefault());
        Result selected = RoutineEngine.select(data, taskId, now, elapsed, TimeZone.getDefault());
        persistLocked(context, data); schedule(context, data, now); push(context, data);
        Notifier.observe(Lang.wrap(context), data, selected);
      } catch (Throwable t) { Log.w(TAG, "task selection failed", t); }
    }
  }

  /** Compatibility entry for old fixed-position internal intents. */
  public static void onSelect(Context context, int index) {
    Data data = load(context);
    if (index < 0 || index >= data.schedule.tasks.size()) return;
    onSelect(context, data.schedule.tasks.get(index).id);
  }

  public static void onTimezoneChanged(Context context) {
    synchronized (LOCK) {
      try {
        Data data = ensureLocked(context); long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime(); TimeZone tz = TimeZone.getDefault();
        RoutineEngine.onTimezoneChanged(data, now, elapsed, tz);
        persistLocked(context, data); schedule(context, data, now); push(context, data);
      } catch (Throwable t) { Log.w(TAG, "timezone update failed", t); }
    }
  }

  public static void onTimeChanged(Context context) {
    synchronized (LOCK) {
      try {
        Data data = ensureLocked(context); long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime(); TimeZone tz = TimeZone.getDefault();
        RoutineEngine.onTimeChanged(data, now, elapsed, tz);
        persistLocked(context, data); schedule(context, data, now); push(context, data);
      } catch (Throwable t) { Log.w(TAG, "clock update failed", t); }
    }
  }

  public static void onShutdown(Context context) {
    sync(context, false);
  }

  // ---------------------------------------------------------------- customization API

  private static Operation transact(Context context, Change change) {
    synchronized (LOCK) {
      try {
        Data data = ensureLocked(context);
        long now = System.currentTimeMillis(); long elapsed = SystemClock.elapsedRealtime();
        TimeZone tz = TimeZone.getDefault();
        RoutineEngine.settle(data, now, elapsed,
            RoutineEngine.looksLikeReboot(data.state, now, elapsed), tz);
        Operation operation = change.apply(data, now, elapsed, tz);
        persistLocked(context, data); schedule(context, data, now); push(context, data);
        Result edited = new Result(); edited.visualChanged = true;
        Notifier.observe(Lang.wrap(context), data, edited);
        return operation;
      } catch (Throwable t) {
        Log.w(TAG, "schedule edit failed", t);
        return Operation.error("The change could not be saved. Your current schedule is unchanged.");
      }
    }
  }

  public static Operation editTask(final Context c, final String id, final String name,
      final int icon, final int duration, final String counterparty) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.editTask(d, id, name, icon, duration, counterparty, now, elapsed, tz);
      }
    });
  }

  public static Operation addTask(final Context c, final String name, final int icon,
      final int duration, final String donor) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.addTask(d, name, icon, duration, donor, now, elapsed, tz);
      }
    });
  }

  public static Operation duplicateTask(final Context c, final String id) {
    return duplicateTask(c, id, 0, null);
  }

  /**
   * Duplicates a task with an explicit size and donor. {@code minutes <= 0} copies the source
   * task's own allocation (the 1.3.5 behaviour); a positive value copies that many minutes.
   */
  public static Operation duplicateTask(final Context c, final String id, final int minutes,
      final String donor) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.duplicateTask(d, id, minutes, donor, now, elapsed, tz);
      }
    });
  }

  /** Name, glyph, accent colour, note and allocation in one atomic edit. */
  public static Operation editTask(final Context c, final String id, final String name,
      final int icon, final int color, final String notes, final int duration,
      final String counterparty) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.editTask(d, id, name, icon, color, notes, duration, counterparty,
            now, elapsed, tz);
      }
    });
  }

  /** Adds a task with an explicit accent colour and note. */
  public static Operation addTask(final Context c, final String name, final int icon,
      final int color, final String notes, final int duration, final String donor) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.addTask(d, name, icon, color, notes, duration, donor, now, elapsed, tz);
      }
    });
  }

  /** Applies a built-in template (an ordinary 1,440-minute schedule) through the preset path. */
  public static Operation applyTemplate(final Context c, final String key, final String label) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.applyTemplate(d, key, label, now, elapsed, tz);
      }
    });
  }

  public static Operation renamePreset(final Context c, final String oldName, final String newName) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.renamePreset(d, oldName, newName);
      }
    });
  }

  public static Operation deletePreset(final Context c, final String name) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.deletePreset(d, name);
      }
    });
  }

  /**
   * Advanced: moves the daily boundary for shift workers. Settles under the old boundary
   * first, then re-anchors — the same sequence a time-zone change uses, so no rollover is
   * skipped and no gap is charged twice.
   */
  public static Operation setDayStartHour(final Context c, final int hour) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.setDayStartHour(d, hour, now, elapsed, tz);
      }
    });
  }

  public static Operation deleteTask(final Context c, final String id, final String recipient) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.deleteTask(d, id, recipient, now, elapsed, tz);
      }
    });
  }

  public static Operation reorderTask(final Context c, final String id, final int direction) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.reorder(d, id, direction);
      }
    });
  }

  public static Operation configureSplit(final Context c, final String id, final int[] parts,
      final int interval, final boolean automatic) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.configureSplit(d, id, parts, interval, automatic, now, elapsed, tz);
      }
    });
  }

  public static Operation clearSplit(final Context c, final String id) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.clearSplit(d, id, now, elapsed, tz);
      }
    });
  }

  public static Operation recover(final Context c, final String target, final int minutes,
      final List<String> donors) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.recover(d, target, minutes, donors, now, elapsed, tz);
      }
    });
  }

  public static Operation restoreDefaults(final Context c) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.restoreDefaults(d, now, elapsed, tz);
      }
    });
  }

  public static Operation savePreset(final Context c, final String name) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.savePreset(d, name);
      }
    });
  }

  public static Operation loadPreset(final Context c, final String name) {
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.loadPreset(d, name, now, elapsed, tz);
      }
    });
  }

  // ---------------------------------------------------------------- backup

  /**
   * JSON backup: a self-identifying envelope around exactly the payload this app persists, so a
   * restore reproduces the schedule, the runtime state, the presets and all 14 history rows.
   */
  public static String exportJson(Context context) {
    synchronized (LOCK) {
      Data data = ensureLocked(context).copy();
      return BackupCodec.wrap(BuildConfig.VERSION_NAME, System.currentTimeMillis(),
          TimeZone.getDefault().getID(), data.history.size(), RoutineCodec.encode(data));
    }
  }

  /** Human-readable CSV of the retained history, derived from the same records the UI shows. */
  public static String exportCsv(Context context) {
    return Reports.exportCsv(load(context), TimeZone.getDefault());
  }

  /** Metadata of a chosen backup file, for the confirm-before-restore preview. */
  public static BackupCodec.Info inspectBackup(String document) {
    return BackupCodec.read(document);
  }

  /**
   * Restores a backup. The document is decoded and validated before anything is touched, then the
   * swap happens inside the same transaction as every other edit: settle, persist, reschedule,
   * repaint. A rejected file leaves the current schedule exactly as it was.
   */
  public static Operation importJson(final Context c, final String document) {
    final BackupCodec.Info info = BackupCodec.read(document);
    final Data imported = info == null ? null : RoutineCodec.decode(info.payload);
    if (imported == null || !RoutineEngine.validSchedule(imported)) {
      return Operation.error(c.getString(R.string.import_failed));
    }
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        d.schedule = imported.schedule;
        d.state = imported.state;
        d.dayStartHour = imported.dayStartHour;
        d.retiredMinutes = imported.retiredMinutes;
        d.history.clear(); d.history.addAll(imported.history);
        d.presets.clear(); d.presets.addAll(imported.presets);
        // Re-settle under this device's clock and time zone: a backup may come from another one.
        RoutineEngine.settle(d, now, elapsed, false, tz);
        RoutineEngine.updateTodayRecord(d, tz);
        return Operation.ok(c.getString(R.string.import_done));
      }
    });
  }

  // ---------------------------------------------------------------- widget

  public static void push(Context context, Data data) {
    try {
      // The widget reads string resources, so it follows the in-app language too.
      RemoteViews views = WidgetRenderer.build(Lang.wrap(context), data, false);
      AppWidgetManager manager = AppWidgetManager.getInstance(context);
      manager.updateAppWidget(new ComponentName(context, MainWidgetProvider.class), views);
      int[] ids = manager.getAppWidgetIds(new ComponentName(context, MainWidgetProvider.class));
      if (ids != null && ids.length > 0) manager.notifyAppWidgetViewDataChanged(ids, R.id.list);
    } catch (Throwable t) { Log.w(TAG, "widget repaint failed", t); }
  }

  public static PendingIntent listTapTemplate(Context context) {
    Intent intent = new Intent(context, TapReceiver.class).setAction(ACTION_TAP);
    // Collection fill-in intents are ignored when the template is immutable on Android 12+.
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE;
    return PendingIntent.getBroadcast(context, LIST_TAP_RC, intent, flags);
  }

  public static PendingIntent refreshIntent(Context context) {
    Intent intent = new Intent(context, TapReceiver.class).setAction(ACTION_REFRESH);
    return PendingIntent.getBroadcast(context, 201, intent,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private static PendingIntent tickIntent(Context context) {
    Intent intent = new Intent(context, TickReceiver.class).setAction(ACTION_TICK);
    return PendingIntent.getBroadcast(context, TICK_RC, intent,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  /**
   * One inexact, timestamp-aligned wake-up at the earliest useful boundary. No foreground
   * service or exact-alarm permission is used; Doze may defer repainting, but settlement is
   * always recomputed from wall-clock time and the launcher renders Chronometer seconds itself.
   */
  public static void schedule(Context context, Data data, long now) {
    try {
      AppWidgetManager manager = AppWidgetManager.getInstance(context);
      int[] ids = manager.getAppWidgetIds(new ComponentName(context, MainWidgetProvider.class));
      if (ids == null || ids.length == 0) { cancelTickAlarm(context); return; }
      long delay = 60_000L - (now % 60_000L);
      long transition = RoutineEngine.nextTransitionRemainingMs(data);
      if (data.state.phase == RoutineEngine.Phase.TRACKING && transition > 0L)
        delay = Math.min(delay, transition);
      if (data.state.nextMidnight > now) delay = Math.min(delay, data.state.nextMidnight - now);
      delay = Math.max(1_000L, delay);
      long trigger = SystemClock.elapsedRealtime() + delay;
      AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
      PendingIntent intent = tickIntent(context);
      if (android.os.Build.VERSION.SDK_INT >= 23)
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, intent);
      else alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, intent);
    } catch (Throwable t) { Log.w(TAG, "could not schedule widget refresh", t); }
  }

  /** Compatibility overload used by the widget lifecycle callback. */
  public static void schedule(Context context, long now) {
    Data data = load(context); schedule(context, data, now);
  }

  public static void cancelTickAlarm(Context context) {
    try {
      AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
      alarms.cancel(tickIntent(context));
    } catch (Throwable t) { Log.w(TAG, "could not cancel refresh", t); }
  }
}
