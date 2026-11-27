package com.timeline24.tracker;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.Result;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.util.TimeZone;

/**
 * Android glue: persistence, settlement, alarm scheduling and widget broadcasting.
 * All state lives in one SharedPreferences file; every settlement is committed
 * synchronously so no process death can lose or double-count time.
 */
public final class Tracker {

  /** Fired by the ~60-second alarm (signature-guarded so third parties cannot spam it). */
  public static final String ACTION_TICK = "com.timeline24.tracker.TICK";
  public static final String ACTION_REFRESH = "com.timeline24.tracker.REFRESH";

  private static final String PREFS = "tracker_state";
  private static final Object LOCK = new Object();
  private static final int TICK_RC = 42;

  private Tracker() {}

  /** Settle result plus the state it produced. */
  public static final class SyncOutcome {
    public final State state;
    public final Result result;
    public final long now;

    SyncOutcome(State state, Result result, long now) {
      this.state = state;
      this.result = result;
      this.now = now;
    }
  }

  // ------------------------------------------------------------- persistence

  public static State load(Context c) {
    SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    if (!p.contains("v")) return null;
    State s = new State();
    int ph = p.getInt("phase", 0);
    Phase[] phases = Phase.values();
    s.phase = (ph >= 0 && ph < phases.length) ? phases[ph] : Phase.WAITING;
    s.active = p.getInt("active", -1);
    s.dayStart = p.getLong("dayStart", 0L);
    s.nextMidnight = p.getLong("nextMidnight", 0L);
    s.lastSettleWall = p.getLong("lastWall", 0L);
    s.lastSettleElapsed = p.getLong("lastElapsed", 0L);
    for (int i = 0; i < TrackerEngine.COUNT; i++) {
      s.consumed[i] = p.getLong("c" + i, 0L);
    }
    return s;
  }

  public static void persist(Context c, State s) {
    SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
    e.putInt("v", 1);
    e.putInt("phase", s.phase.ordinal());
    e.putInt("active", s.active);
    e.putLong("dayStart", s.dayStart);
    e.putLong("nextMidnight", s.nextMidnight);
    e.putLong("lastWall", s.lastSettleWall);
    e.putLong("lastElapsed", s.lastSettleElapsed);
    for (int i = 0; i < TrackerEngine.COUNT; i++) {
      e.putLong("c" + i, s.consumed[i]);
    }
    e.commit(); // synchronous: survives instant process death / shutdown
  }

  private static State ensure(Context c) {
    State s = load(c);
    if (s == null) {
      s = new State();
      TrackerEngine.freshInstall(s, System.currentTimeMillis(), TimeZone.getDefault());
      persist(c, s);
    }
    return s;
  }

  // ---------------------------------------------------------------- core ops

  /**
   * Settles the state up to now (with automatic reboot detection), persists, and returns
   * the outcome. This is the single entry point that every event funnels through, which
   * guarantees the engine sees every gap exactly once.
   */
  public static SyncOutcome sync(Context c, boolean forceBoot) {
    synchronized (LOCK) {
      State s = ensure(c);
      long now = System.currentTimeMillis();
      long elapsed = SystemClock.elapsedRealtime();
      boolean boot = forceBoot || TrackerEngine.looksLikeReboot(s, now, elapsed);
      Result r = TrackerEngine.settle(s, now, boot, TimeZone.getDefault());
      s.lastSettleElapsed = elapsed;
      persist(c, s);
      return new SyncOutcome(s, r, now);
    }
  }

  /** Periodic ~60s tick: settle, repaint when it matters, re-arm the alarm. */
  public static void tick(Context c) {
    SyncOutcome o = sync(c, false);
    boolean interactive = ((PowerManager) c.getSystemService(Context.POWER_SERVICE)).isInteractive();
    if (o.result.visualChanged || interactive) {
      push(c, o.state);
    }
    schedule(c, o.now);
  }

  /** Full settle + render + reschedule (boot, widget updates, manual refresh). */
  public static SyncOutcome syncAndRender(Context c, boolean forceBoot) {
    SyncOutcome o = sync(c, forceBoot);
    push(c, o.state);
    schedule(c, o.now);
    return o;
  }

  /** A tap on one of the widget's activity icons. */
  public static void onSelect(Context c, int id) {
    synchronized (LOCK) {
      State s = ensure(c);
      long now = System.currentTimeMillis();
      long elapsed = SystemClock.elapsedRealtime();
      if (TrackerEngine.looksLikeReboot(s, now, elapsed)) {
        // Boot broadcast was missed but the user is interacting: recover first.
        TrackerEngine.settle(s, now, true, TimeZone.getDefault());
      }
      TrackerEngine.Result r = TrackerEngine.select(s, id, now, TimeZone.getDefault());
      s.lastSettleElapsed = elapsed;
      persist(c, s);
      push(c, s);
      schedule(c, now);
    }
  }

  /** Local midnight moved (timezone change): re-anchor the day boundaries, keep progress. */
  public static void onTimezoneChanged(Context c) {
    synchronized (LOCK) {
      State s = ensure(c);
      long now = System.currentTimeMillis();
      TimeZone tz = TimeZone.getDefault();
      s.nextMidnight = TrackerEngine.nextMidnight(now, tz);
      if (s.phase == Phase.TRACKING) {
        s.dayStart = TrackerEngine.startOfToday(now, tz);
      }
      s.lastSettleElapsed = SystemClock.elapsedRealtime();
      persist(c, s);
      push(c, s);
      schedule(c, now);
    }
  }

  // ----------------------------------------------------------------- widget

  public static void push(Context c, State s) {
    android.widget.RemoteViews rv = WidgetRenderer.build(c, s);
    android.appwidget.AppWidgetManager.getInstance(c)
        .updateAppWidget(new ComponentName(c, MainWidgetProvider.class), rv);
  }

  public static PendingIntent tapIntent(Context c, int id) {
    Intent i = new Intent(c, TapReceiver.class).putExtra("id", id);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    return PendingIntent.getBroadcast(c, 100 + id, i, flags);
  }

  private static PendingIntent tickIntent(Context c) {
    Intent i = new Intent(c, TickReceiver.class).setAction(ACTION_TICK);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    return PendingIntent.getBroadcast(c, TICK_RC, i, flags);
  }

  /**
   * Arms the next minute-aligned tick. Alarms use ELAPSED_REALTIME_WAKEUP so wall-clock
   * changes can never desync them. In deep Doze the system may defer a wake to a
   * ~9-minute window — accounting stays exact regardless because it is timestamp-based.
   */
  public static void schedule(Context c, long now) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    long nextMinute = (now / 60_000L + 1L) * 60_000L;
    long trigger = SystemClock.elapsedRealtime() + Math.max(1000L, nextMinute - now);
    PendingIntent pi = tickIntent(c);
    boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
    if (exact) {
      am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi);
    } else {
      am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi);
    }
  }

  public static void cancelTickAlarm(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    am.cancel(tickIntent(c));
  }
}
