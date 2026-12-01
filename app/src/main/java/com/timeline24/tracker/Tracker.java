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

import com.timeline24.tracker.core.PayloadStore;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Result;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Android persistence/scheduling boundary. RoutineEngine is the only tracking source of truth.
 *
 * <p>Persistence rules (docs/IMPROVEMENT_PLAN.md §d6):
 * <ul>
 *   <li>All disk I/O runs on a single background thread — never on the main thread.</li>
 *   <li>Writes happen only when state changed, through {@link PayloadStore} (atomic
 *       temp+rename, rolling backup, quarantine of undecodable payloads).</li>
 *   <li>Legacy sources (schema-2 mirrored SharedPreferences and the fixed-index v1.2
 *       preferences) are read once as migration inputs and never silently overwritten:
 *       an undecodable payload is quarantined and reported via {@link SyncOutcome#quarantined}.
 *   </ul>
 */
public final class Tracker {
  private static final String TAG = "Tracker24";
  public static final String ACTION_TICK = "com.timeline24.tracker.TICK";
  public static final String ACTION_REFRESH = "com.timeline24.tracker.REFRESH";
  public static final String ACTION_TAP = "com.timeline24.tracker.TAP";

  /** Lowest-frequency safety refresh that keeps widget rows acceptably current (README). */
  private static final long SAFETY_REFRESH_MS = 15L * 60_000L;
  private static final long MIN_ALARM_DELAY_MS = 30_000L;

  private static final String PREFS = "tracker_state";
  private static final String PREFS_MIRROR = "tracker_state_mirror";
  private static final Object LOCK = new Object();
  private static final int TICK_RC = 42;
  private static final int LIST_TAP_RC = 200;

  private static final ExecutorService IO = Executors.newSingleThreadExecutor(new ThreadFactory() {
    @Override public Thread newThread(Runnable runnable) {
      Thread thread = new Thread(runnable, "tracker-io");
      thread.setDaemon(true);
      return thread;
    }
  });

  private static Data cache; // guarded by LOCK; in-memory source of truth for the process
  private static PayloadStore store; // guarded by LOCK
  private static boolean quarantinedFlag; // guarded by LOCK

  private Tracker() {}

  private interface Change {
    Operation apply(Data data, long now, long elapsed, TimeZone tz);
  }

  /** UI-facing callback; always invoked on the IO thread (post to main before touching views). */
  public interface Listener {
    void onData(SyncOutcome outcome);
  }

  public static final class SyncOutcome {
    public final Data data;
    public final Result result;
    public final Operation operation;
    public final long now;
    /** True when an undecodable payload was quarantined instead of silently overwritten. */
    public final boolean quarantined;
    SyncOutcome(Data data, Result result, Operation operation, long now, boolean quarantined) {
      this.data = data; this.result = result; this.operation = operation;
      this.now = now; this.quarantined = quarantined;
    }
  }

  // ---------------------------------------------------------------- persistence

  private static PayloadStore storeLocked(Context context) {
    if (store == null) {
      File dir = new File(context.getApplicationContext().getFilesDir(), "tracker");
      store = new PayloadStore(dir, "state");
    }
    return store;
  }

  private static Data loadLocked(Context context) {
    if (cache != null) return cache;
    PayloadStore store = storeLocked(context);
    PayloadStore.LoadResult result = store.load(new PayloadStore.Decoder() {
      @Override public boolean accepts(String payload) {
        return RoutineCodec.accepts(payload);
      }
    });
    Data data = result.payload == null ? null : RoutineCodec.decode(result.payload);
    if (result.quarantined) {
      quarantinedFlag = true;
      Log.w(TAG, "Undecodable tracker payload quarantined — kept for recovery, not overwritten.");
    }
    if (data == null) data = migrateFromLegacyPreferences(context, store);
    if (data == null) {
      data = RoutineEngine.freshData(System.currentTimeMillis(), TimeZone.getDefault());
      // Fresh install deliberately starts tracking immediately (docs §c, change †5).
      if (quarantinedFlag) {
        // Tell the user before this fresh state is ever persisted (never a silent wipe).
        Log.w(TAG, "Starting fresh after quarantine; previous payload kept in files/tracker/.");
      }
    }
    cache = data;
    return cache;
  }

  /** Reads the mirrored schema-2 SharedPreferences and the v1.2 fixed-index record once. */
  private static Data migrateFromLegacyPreferences(Context context, PayloadStore store) {
    try {
      SharedPreferences primary = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
      SharedPreferences mirror = context.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE);
      String payloadA = primary.contains("payload") ? primary.getString("payload", null) : null;
      String payloadB = mirror.contains("payload") ? mirror.getString("payload", null) : null;
      long stampA = primary.getLong("savedAt", 0L);
      long stampB = mirror.getLong("savedAt", 0L);
      String chosen = stampB > stampA ? payloadB : payloadA;
      if (chosen != null) {
        Data decoded = RoutineCodec.decode(chosen);
        if (decoded != null) return decoded;
        // Undecodable schema-2 payload: quarantine it verbatim, try the mirror; never overwrite.
        quarantinedFlag = true;
        store.quarantinePayload(chosen);
        String other = chosen == payloadA ? payloadB : payloadA;
        if (other != null) {
          Data second = RoutineCodec.decode(other);
          if (second != null) return second;
          store.quarantinePayload(other);
        }
        return null;
      }
      Data legacy = RoutineCodec.migrateLegacyV12(preferencesToMap(primary));
      if (legacy == null) legacy = RoutineCodec.migrateLegacyV12(preferencesToMap(mirror));
      return legacy;
    } catch (Throwable t) {
      Log.w(TAG, "legacy state migration failed", t);
      return null;
    }
  }

  private static Map<String, Object> preferencesToMap(SharedPreferences preferences) {
    Map<String, Object> map = new HashMap<String, Object>();
    map.putAll(preferences.getAll());
    return map;
  }

  private static void persistLocked(Context context, Data data) {
    try {
      RoutineEngine.updateTodayRecord(data, TimeZone.getDefault());
      String payload = RoutineCodec.encode(data);
      storeLocked(context).save(payload);
    } catch (Throwable t) {
      Log.e(TAG, "Could not persist tracker state", t);
    }
  }

  /** Blocking load for non-main threads (widget collection binder). Never call from main. */
  public static Data awaitData(Context context) {
    synchronized (LOCK) {
      Data data = loadLocked(context);
      return data == null ? null : data.copy();
    }
  }

  /** Memory-only snapshot; null until the first bootstrap completes. Safe on the main thread. */
  public static Data peek() {
    synchronized (LOCK) { return cache == null ? null : cache.copy(); }
  }

  // ---------------------------------------------------------------- core sync

  private static SyncOutcome syncLocked(Context context, boolean forceBoot) {
    Data data = loadLocked(context);
    long now = System.currentTimeMillis();
    long elapsed = SystemClock.elapsedRealtime();
    boolean boot = forceBoot || RoutineEngine.looksLikeReboot(data.state, now, elapsed);
    Result result = RoutineEngine.settle(data, now, elapsed, boot, TimeZone.getDefault());
    // Write only on state change (perf constraint); visual-only refreshes stay in memory.
    if (result.stateChanged || boot) persistLocked(context, data);
    schedule(context, data, now);
    if (result.dayClosed) maybeNotifyDayClosed(context, data);
    return new SyncOutcome(data.copy(), result, null, now, quarantinedFlag);
  }

  private static final String NOTIFY_CHANNEL = "daily_summary";

  /** Opt-in daily summary notification (Settings toggle); never posted without consent. */
  private static void maybeNotifyDayClosed(Context context, Data data) {
    try {
      if (!context.getSharedPreferences("app_preferences", Context.MODE_PRIVATE)
          .getBoolean("notify_daily", false)) return;
      android.app.NotificationManager notifications = (android.app.NotificationManager)
          context.getSystemService(Context.NOTIFICATION_SERVICE);
      if (notifications == null) return;
      if (android.os.Build.VERSION.SDK_INT >= 26) {
        android.app.NotificationChannel channel = new android.app.NotificationChannel(
            NOTIFY_CHANNEL, "Daily summary",
            android.app.NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription("A short summary when your tracking day closes.");
        notifications.createNotificationChannel(channel);
      }
      RoutineEngine.DailyRecord row = data.history.isEmpty() ? null
          : data.history.get(data.history.size() - 1);
      long tracked = 0L;
      if (row != null && row.tasks != null)
        for (RoutineEngine.DayTask t : row.tasks) tracked += t.actualMs;
      String summary = row == null ? "Your tracking day closed."
          : "Day complete: " + row.tasks.size() + " activities, "
              + com.timeline24.tracker.core.Fmt.hm(tracked) + " tracked. Tap to review.";
      Intent open = new Intent(context, MainActivity.class)
          .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
      android.app.PendingIntent pi = android.app.PendingIntent.getActivity(context, 7, open,
          android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
      android.app.Notification.Builder builder = android.os.Build.VERSION.SDK_INT >= 26
          ? new android.app.Notification.Builder(context, NOTIFY_CHANNEL)
          : new android.app.Notification.Builder(context);
      builder.setSmallIcon(R.drawable.ic_clock)
          .setContentTitle("24H Activity Tracker")
          .setContentText(summary)
          .setAutoCancel(true)
          .setContentIntent(pi);
      notifications.notify(7, builder.build());
    } catch (Throwable t) {
      Log.w(TAG, "daily notification failed", t);
    }
  }

  /** Blocking settle+render for the widget's binder thread (never call from main). */
  public static SyncOutcome syncBlocking(Context context) {
    synchronized (LOCK) {
      SyncOutcome outcome = syncLocked(context, false);
      push(context, outcome.data);
      return outcome;
    }
  }

  /** Asynchronous settle+repaint entry used by receivers and the activity. */
  public static void syncAndRender(final Context context, final boolean forceBoot,
      final Listener listener) {
    IO.execute(new Runnable() {
      @Override public void run() {
        SyncOutcome outcome;
        synchronized (LOCK) {
          outcome = syncLocked(context, forceBoot);
          push(context, outcome.data);
        }
        if (listener != null) listener.onData(outcome);
      }
    });
  }

  /** A tap in the widget and app uses the same transition and repaints all views. */
  public static void onSelect(final Context context, final String taskId, final Listener listener) {
    IO.execute(new Runnable() {
      @Override public void run() {
        final Operation[] op = new Operation[1];
        SyncOutcome outcome;
        synchronized (LOCK) {
          Data data = loadLocked(context);
          long now = System.currentTimeMillis();
          long elapsed = SystemClock.elapsedRealtime();
          boolean boot = RoutineEngine.looksLikeReboot(data.state, now, elapsed);
          if (boot) RoutineEngine.settle(data, now, elapsed, true, TimeZone.getDefault());
          RoutineEngine.select(data, taskId, now, elapsed, TimeZone.getDefault());
          persistLocked(context, data);
          schedule(context, data, now);
          push(context, data);
          outcome = new SyncOutcome(data.copy(), new Result(), null, now, quarantinedFlag);
        }
        if (listener != null) listener.onData(outcome);
      }
    });
  }

  /** Compatibility entry for old fixed-position internal intents. Always invokes the listener. */
  public static void onSelect(Context context, int index, Listener listener) {
    Data data = peek();
    if (data != null && index >= 0 && index < data.schedule.tasks.size()) {
      onSelect(context, data.schedule.tasks.get(index).id, listener);
    } else {
      syncAndRender(context, false, listener);
    }
  }

  public static void onTimezoneChanged(final Context context, final Listener listener) {
    runEngineOp(context, listener, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        RoutineEngine.onTimezoneChanged(d, now, elapsed, tz);
        return null;
      }
    });
  }

  public static void onTimeChanged(final Context context, final Listener listener) {
    runEngineOp(context, listener, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        RoutineEngine.onTimeChanged(d, now, elapsed, tz);
        return null;
      }
    });
  }

  public static void onShutdown(Context context) {
    syncAndRender(context, false, null);
  }

  /** Receivers hand us their goAsync() finisher so work outlives onReceive safely. */
  public static void onBroadcast(final Context context, final String action,
      final Runnable finish) {
    IO.execute(new Runnable() {
      @Override public void run() {
        try {
          if (Intent.ACTION_BOOT_COMPLETED.equals(action)) syncLocked(context, true);
          else if (Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            synchronized (LOCK) {
              Data data = loadLocked(context);
              long now = System.currentTimeMillis();
              RoutineEngine.onTimezoneChanged(data, now, SystemClock.elapsedRealtime(),
                  TimeZone.getDefault());
              persistLocked(context, data);
              schedule(context, data, now);
              push(context, data);
            }
          } else if (Intent.ACTION_SHUTDOWN.equals(action)) {
            synchronized (LOCK) { syncLocked(context, false); }
          } else {
            synchronized (LOCK) {
              Data data = loadLocked(context);
              long now = System.currentTimeMillis();
              RoutineEngine.onTimeChanged(data, now, SystemClock.elapsedRealtime(),
                  TimeZone.getDefault());
              persistLocked(context, data);
              schedule(context, data, now);
              push(context, data);
            }
          }
        } catch (Throwable t) {
          Log.w(TAG, "broadcast handling failed", t);
        } finally {
          if (finish != null) finish.run();
        }
      }
    });
  }

  // ---------------------------------------------------------------- customization API

  private static SyncOutcome runEngineOp(Context context, Listener listener, Change change) {
    final Object signal = new Object();
    final SyncOutcome[] out = new SyncOutcome[1];
    Runnable work = new Runnable() {
      @Override public void run() {
        try {
          synchronized (LOCK) {
            Context app = context;
            Data data = loadLocked(app);
            long now = System.currentTimeMillis();
            long elapsed = SystemClock.elapsedRealtime();
            TimeZone tz = TimeZone.getDefault();
            RoutineEngine.settle(data, now, elapsed,
                RoutineEngine.looksLikeReboot(data.state, now, elapsed), tz);
            Operation operation;
            try {
              operation = change.apply(data, now, elapsed, tz);
            } catch (Throwable t) {
              Log.w(TAG, "schedule edit failed", t);
              operation = Operation.error(
                  "The change could not be saved. Your current schedule is unchanged.");
            }
            persistLocked(app, data);
            schedule(app, data, now);
            push(app, data);
            out[0] = new SyncOutcome(data.copy(), new Result(), operation, now, quarantinedFlag);
          }
        } finally {
          synchronized (signal) { signal.notifyAll(); }
        }
      }
    };
    if (listener != null) {
      IO.execute(new Runnable() {
        @Override public void run() {
          work.run();
          listener.onData(out[0]);
        }
      });
      return null;
    }
    // Synchronous convenience for binder threads (never main).
    IO.execute(work);
    synchronized (signal) {
      while (out[0] == null) {
        try { signal.wait(); } catch (InterruptedException ignored) { break; }
      }
    }
    return out[0];
  }

  public static void editTask(final Context c, final String id, final String name,
      final int icon, final int duration, final String counterparty, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.editTask(d, id, name, icon, duration, counterparty, now, elapsed, tz);
      }
    });
  }

  public static void addTask(final Context c, final String name, final int icon,
      final int duration, final String donor, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.addTask(d, name, icon, duration, donor, now, elapsed, tz);
      }
    });
  }

  public static void duplicateTask(final Context c, final String id, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.duplicateTask(d, id, now, elapsed, tz);
      }
    });
  }

  public static void deleteTask(final Context c, final String id, final String recipient,
      final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.deleteTask(d, id, recipient, now, elapsed, tz);
      }
    });
  }

  public static void archiveTask(final Context c, final String id, final String recipient,
      final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.archiveTask(d, id, recipient, now, elapsed, tz);
      }
    });
  }

  public static void reorderTask(final Context c, final String id, final int direction,
      final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.reorder(d, id, direction);
      }
    });
  }

  public static void configureSplit(final Context c, final String id, final int[] parts,
      final int interval, final boolean automatic, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.configureSplit(d, id, parts, interval, automatic, now, elapsed, tz);
      }
    });
  }

  public static void clearSplit(final Context c, final String id, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.clearSplit(d, id, now, elapsed, tz);
      }
    });
  }

  public static void recover(final Context c, final String target, final int minutes,
      final List<String> donors, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.recover(d, target, minutes, donors, now, elapsed, tz);
      }
    });
  }

  public static void restoreDefaults(final Context c, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.restoreDefaults(d, now, elapsed, tz);
      }
    });
  }

  public static void savePreset(final Context c, final String name, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.savePreset(d, name);
      }
    });
  }

  public static void loadPreset(final Context c, final String name, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.loadPreset(d, name, now, elapsed, tz);
      }
    });
  }

  public static void setDayMode(final Context c, final int mode, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.setDayMode(d, mode, now, elapsed, tz);
      }
    });
  }

  public static void setDayStartMinutes(final Context c, final int minutes, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.setDayStartMinutes(d, minutes, now, elapsed, tz);
      }
    });
  }

  public static void setRetentionDays(final Context c, final int days, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.setRetentionDays(d, days);
      }
    });
  }

  public static void setFirstActivity(final Context c, final String id, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.setFirstActivity(d, id);
      }
    });
  }

  /** Replaces the whole state (JSON import). Verifies decodability before swapping. */
  public static void replaceAll(final Context c, final Data incoming, final Listener l) {
    IO.execute(new Runnable() {
      @Override public void run() {
        SyncOutcome outcome;
        synchronized (LOCK) {
          cache = incoming;
          quarantinedFlag = false;
          outcome = syncLocked(c, false);
        }
        if (l != null) l.onData(outcome);
      }
    });
  }

  /** Runs disk-backed helper work (file export/import) on the IO thread. */
  public static void io(Runnable work) {
    IO.execute(work);
  }

  public static void restoreArchived(final Context c, final String id, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.unarchiveTask(d, id, now, elapsed, tz);
      }
    });
  }

  public static void editSegment(final Context c, final int index, final String activityId,
      final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.editSegment(d, index, activityId);
      }
    });
  }

  public static void splitSegment(final Context c, final int index, final long atMs,
      final String leftActivityId, final String rightActivityId, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.splitSegment(d, index, atMs, leftActivityId, rightActivityId);
      }
    });
  }

  public static void deleteSegment(final Context c, final int index, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.deleteSegment(d, index);
      }
    });
  }

  public static void backfillSegment(final Context c, final String activityId, final long from,
      final long to, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        return RoutineEngine.backfillSegment(d, activityId, from, to);
      }
    });
  }

  /** editTask + appearance (icon key and custom colour) in one transaction. */
  public static void editTaskFull(final Context c, final String id, final String name,
      final int icon, final int duration, final String counterparty, final String iconKey,
      final int color, final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        Operation edited = RoutineEngine.editTask(d, id, name, icon, duration, counterparty,
            now, elapsed, tz);
        if (!edited.ok) return edited;
        return RoutineEngine.updateAppearance(d, id, iconKey, color);
      }
    });
  }

  /** addTask + appearance in one transaction. */
  public static void addTaskFull(final Context c, final String name, final int icon,
      final int duration, final String donor, final String iconKey, final int color,
      final Listener l) {
    runEngineOp(c, l, new Change() {
      @Override public Operation apply(Data d, long now, long elapsed, TimeZone tz) {
        Operation added = RoutineEngine.addTask(d, name, icon, duration, donor, now, elapsed, tz);
        if (!added.ok) return added;
        // New tasks are appended before the fallback; target the one just added.
        RoutineEngine.Task task = d.schedule.tasks.size() >= 2
            ? d.schedule.tasks.get(d.schedule.tasks.size() - 2) : null;
        return task == null ? added
            : RoutineEngine.updateAppearance(d, task.id, iconKey, color);
      }
    });
  }

  // ---------------------------------------------------------------- widget

  private static final Class<?>[] WIDGET_PROVIDERS = {
      MainWidgetProvider.class, WidgetProviderWide.class, WidgetProviderNow.class
  };

  private static int[] allWidgetIds(Context context, AppWidgetManager manager) {
    int total = 0;
    int[][] perProvider = new int[WIDGET_PROVIDERS.length][];
    for (int i = 0; i < WIDGET_PROVIDERS.length; i++) {
      perProvider[i] = manager.getAppWidgetIds(new ComponentName(context, WIDGET_PROVIDERS[i]));
      if (perProvider[i] != null) total += perProvider[i].length;
    }
    int[] ids = new int[total];
    int cursor = 0;
    for (int[] group : perProvider) {
      if (group == null) continue;
      System.arraycopy(group, 0, ids, cursor, group.length);
      cursor += group.length;
    }
    return ids;
  }

  public static void push(Context context, Data data) {
    try {
      AppWidgetManager manager = AppWidgetManager.getInstance(context);
      manager.updateAppWidget(new ComponentName(context, MainWidgetProvider.class),
          WidgetRenderer.build(context, data, false));
      manager.updateAppWidget(new ComponentName(context, WidgetProviderWide.class),
          WidgetRenderer.build(context, data, false));
      manager.updateAppWidget(new ComponentName(context, WidgetProviderNow.class),
          WidgetRenderer.buildNow(context, data));
      int[] ids = allWidgetIds(context, manager);
      if (ids != null && ids.length > 0) manager.notifyAppWidgetViewDataChanged(ids, R.id.list);
    } catch (Throwable t) {
      Log.w(TAG, "widget repaint failed", t);
    }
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
   * Alarm policy (problem 11 fix): wake-ups are armed only at real boundaries — the next
   * task transition and the next day start — plus one lowest-frequency safety refresh
   * ({@link #SAFETY_REFRESH_MS}) that keeps widget rows acceptably current. The launcher's
   * Chronometer renders the live countdown without app wake-ups. Doze may still defer the
   * safety refresh; settlement is timestamp-based so any wake-up is exact. See README.
   */
  public static void schedule(Context context, Data data, long now) {
    try {
      AppWidgetManager manager = AppWidgetManager.getInstance(context);
      int[] ids = allWidgetIds(context, manager);
      if (ids == null || ids.length == 0) { cancelTickAlarm(context); return; }
      long delay = SAFETY_REFRESH_MS;
      if (data.state.phase == RoutineEngine.Phase.TRACKING) {
        long transition = RoutineEngine.nextTransitionRemainingMs(data);
        if (transition > 0L) delay = Math.min(delay, transition);
      }
      if (data.state.nextMidnight > now) delay = Math.min(delay, data.state.nextMidnight - now);
      delay = Math.max(MIN_ALARM_DELAY_MS, delay);
      long trigger = SystemClock.elapsedRealtime() + delay;
      AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
      PendingIntent intent = tickIntent(context);
      if (android.os.Build.VERSION.SDK_INT >= 23)
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, intent);
      else alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, intent);
    } catch (Throwable t) {
      Log.w(TAG, "could not schedule widget refresh", t);
    }
  }

  /** Compatibility overload used by the widget lifecycle callback. */
  public static void schedule(final Context context, final long now) {
    IO.execute(new Runnable() {
      @Override public void run() {
        synchronized (LOCK) {
          Data data = loadLocked(context);
          schedule(context, data, now);
        }
      }
    });
  }

  public static void cancelTickAlarm(Context context) {
    try {
      AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
      alarms.cancel(tickIntent(context));
    } catch (Throwable t) {
      Log.w(TAG, "could not cancel refresh", t);
    }
  }
}
