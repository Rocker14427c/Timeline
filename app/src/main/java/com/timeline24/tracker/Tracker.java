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

import com.timeline24.tracker.core.Migrations;
import com.timeline24.tracker.core.PayloadCodec;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Result;
import com.timeline24.tracker.core.StateRepository;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/** Android persistence/scheduling boundary. RoutineEngine is the only tracking source of truth. */
public final class Tracker {
  private static final String TAG = "Tracker24";
  public static final String ACTION_TICK = "com.timeline24.tracker.TICK";
  public static final String ACTION_REFRESH = "com.timeline24.tracker.REFRESH";
  public static final String ACTION_TAP = "com.timeline24.tracker.TAP";

  private static final String PREFS = "tracker_state";
  private static final String PREFS_MIRROR = "tracker_state_mirror";
  private static final String STATE_DIR = "state";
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

  private static StateRepository repository(Context context) {
    return new StateRepository(new File(context.getFilesDir(), STATE_DIR),
        new StateRepository.Logger() {
          @Override public void warn(String message, Throwable error) {
            Log.w(TAG, message, error);
          }
        });
  }

  /** Decodes a legacy v1.2 fixed-index payload from prefs strings; null when none/undecodable. */
  private static Data migrateLegacyFixedIndex(SharedPreferences preferences) {
    if (preferences == null || preferences.contains("payload")) return null;
    Map<String, String> flat = new HashMap<String, String>();
    for (String key : new String[] {"v", "phase", "active", "dayStart", "nextMidnight",
        "lastWall", "lastElapsed", "c0", "c1", "c2", "c3", "c4"}) {
      Object value = preferences.getAll().get(key);
      if (value != null) flat.put(key, String.valueOf(value));
    }
    if (!"1".equals(flat.get("v"))) return null;
    return Migrations.fromLegacyFixedIndex(flat);
  }

  private static Data ensureLocked(Context context) {
    SharedPreferences primary = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    SharedPreferences mirror = context.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE);
    StateRepository repository = repository(context);
    StateRepository.LoadResult loaded = repository.load();
    Data data = loaded.data;
    if (data == null) {
      // One-shot migration for apps upgraded from a release that persisted the JSON payload in
      // SharedPreferences (schema 2). Preferences are left untouched (read-only legacy).
      Data fromPrefs = readPrefsPayload(primary, mirror);
      if (fromPrefs != null) {
        repository.save(fromPrefs);
        data = fromPrefs;
      }
    }
    if (data == null) {
      // One-time migration from the fixed-index v1.2 state. Keeps all elapsed time and anchors.
      data = migrateLegacyFixedIndex(primary);
      if (data == null) data = migrateLegacyFixedIndex(mirror);
      if (data != null) repository.save(data);
    }
    if (data == null) {
      data = RoutineEngine.freshData(System.currentTimeMillis(), TimeZone.getDefault());
      repository.save(data);
    }
    return data;
  }

  private static Data readPrefsPayload(SharedPreferences primary, SharedPreferences mirror) {
    long stampA = primary == null ? Long.MIN_VALUE : primary.getLong("savedAt", 0L);
    long stampB = mirror == null ? Long.MIN_VALUE : mirror.getLong("savedAt", 0L);
    SharedPreferences best = stampB > stampA ? mirror : primary;
    if (best == null || !best.contains("payload")) {
      best = stampB > stampA ? primary : mirror;
      if (best == null || !best.contains("payload")) return null;
    }
    String payload = best.getString("payload", null);
    try {
      return PayloadCodec.decode(payload);
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static void persistLocked(Context context, Data data) {
    try {
      RoutineEngine.updateTodayRecord(data, TimeZone.getDefault());
      if (!repository(context).save(data)) {
        Log.e(TAG, "Could not persist tracker state to the atomic store");
      }
    } catch (Throwable t) {
      Log.e(TAG, "Could not persist tracker state", t);
    }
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
        RoutineEngine.select(data, taskId, now, elapsed, TimeZone.getDefault());
        persistLocked(context, data); schedule(context, data, now); push(context, data);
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
    return transact(c, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.duplicateTask(d, id, now, elapsed, tz);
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

  // ---------------------------------------------------------------- widget

  public static void push(Context context, Data data) {
    try {
      RemoteViews views = WidgetRenderer.build(context, data, false);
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
   * One inexact, timestamp-aligned wake-up at the earliest useful boundary, plus an inexact
   * 30-minute safety refresh. No foreground service or exact-alarm permission is used; Doze
   * may defer the *rows* repaint, but settlement is always recomputed from wall-clock time
   * and the launcher renders Chronometer seconds itself. Battery cost drops from up to
   * 1,440 wake-ups a day to roughly 48.
   */
  public static void schedule(Context context, Data data, long now) {
    try {
      AppWidgetManager manager = AppWidgetManager.getInstance(context);
      int[] ids = manager.getAppWidgetIds(new ComponentName(context, MainWidgetProvider.class));
      if (ids == null || ids.length == 0) { cancelTickAlarm(context); return; }
      long delay = SAFETY_REFRESH_MS;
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

  private static final long SAFETY_REFRESH_MS = 30L * 60_000L;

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
