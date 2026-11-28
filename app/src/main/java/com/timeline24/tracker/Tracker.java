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
import android.util.Log;

import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.Result;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.util.TimeZone;

/**
 * Android glue: persistence, settlement, alarm scheduling and widget broadcasting.
 *
 * <p>Reliability design — the widget must never go stale, so time updates are driven by
 * THREE independent mechanisms, each of which alone recovers the full state (settle is
 * timestamp-based, so any missed mechanism loses nothing):
 * <ol>
 *   <li>A minute-aligned exact alarm chain (setExactAndAllowWhileIdle), re-armed on every
 *       event BEFORE any rendering happens, so a rendering failure can never kill the chain.</li>
 *   <li>A self-perpetuating inexact repeating alarm as a catch-all: even if the exact chain
 *       were somehow lost, this one keeps firing (Doze may coalesce it, but it never dies and
 *       re-establishes the exact chain on every fire).</li>
 *   <li>Launcher/system driven updates: APPWIDGET_UPDATE (updatePeriodMillis) and system
 *       date/time broadcasts (DATE_CHANGED / TIME_SET / TIMEZONE_CHANGED / BOOT_COMPLETED)
 *       all funnel through the same settlement.</li>
 * </ol>
 *
 * <p>All state lives in two SharedPreferences files (primary + mirror) and every settlement
 * is committed synchronously, so neither process death nor a corrupted file can lose or
 * double-count time.
 */
public final class Tracker {

  private static final String TAG = "Tracker24";

  /** Fired by the ~60-second alarm (signature-guarded so third parties cannot spam it). */
  public static final String ACTION_TICK = "com.timeline24.tracker.TICK";
  public static final String ACTION_REFRESH = "com.timeline24.tracker.REFRESH";
  /** Action carried by the list's pending-intent template (extras merged with fill-in). */
  public static final String ACTION_TAP = "com.timeline24.tracker.TAP";

  private static final String PREFS = "tracker_state";
  private static final String PREFS_MIRROR = "tracker_state_mirror";
  private static final Object LOCK = new Object();
  private static final int TICK_RC = 42;
  private static final int CATCHALL_RC = 43;
  private static final int LIST_TAP_RC = 200;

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

  private static State read(SharedPreferences p) {
    if (p == null || !p.contains("v")) return null;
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

  public static State load(Context c) {
    State s = read(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE));
    if (s == null) {
      // Primary missing or unreadable: fall back to the mirror before declaring
      // this a fresh install, so a corrupted file can never silently reset a day.
      s = read(c.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE));
    }
    return s;
  }

  public static void persist(Context c, State s) {
    write(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(), s);
    write(c.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE).edit(), s);
  }

  private static void write(SharedPreferences.Editor e, State s) {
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

  /**
   * Settle + persist + re-arm alarms without repainting (used by the list factory and any
   * path where rendering is handled separately). Never throws.
   */
  public static void syncQuiet(Context c) {
    try {
      SyncOutcome o = sync(c, false);
      schedule(c, o.now);
    } catch (Throwable t) {
      Log.w(TAG, "syncQuiet failed", t);
    }
  }

  /**
   * Periodic ~60s tick: settle, re-arm FIRST (so rendering problems can never kill the
   * chain), then repaint when it matters. Never throws — the alarm chain outlives anything.
   */
  public static void tick(Context c) {
    SyncOutcome o;
    try {
      o = sync(c, false);
    } catch (Throwable t) {
      Log.w(TAG, "tick sync failed", t);
      try {
        schedule(c, System.currentTimeMillis());
      } catch (Throwable ignored) {
      }
      return;
    }
    try {
      schedule(c, o.now);
    } catch (Throwable t) {
      Log.w(TAG, "tick schedule failed", t);
    }
    try {
      boolean interactive =
          ((PowerManager) c.getSystemService(Context.POWER_SERVICE)).isInteractive();
      if (o.result.visualChanged || interactive) {
        push(c, o.state);
      }
    } catch (Throwable t) {
      Log.w(TAG, "tick push failed", t);
    }
  }

  /** Full settle + render + reschedule (boot, widget updates, manual refresh). */
  public static SyncOutcome syncAndRender(Context c, boolean forceBoot) {
    SyncOutcome o = sync(c, forceBoot);
    try {
      schedule(c, o.now);
    } catch (Throwable t) {
      Log.w(TAG, "syncAndRender schedule failed", t);
    }
    try {
      push(c, o.state);
    } catch (Throwable t) {
      Log.w(TAG, "syncAndRender push failed", t);
    }
    return o;
  }

  /** A tap on one of the widget's activity icons. */
  public static void onSelect(Context c, int id) {
    synchronized (LOCK) {
      try {
        State s = ensure(c);
        long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        if (TrackerEngine.looksLikeReboot(s, now, elapsed)) {
          // Boot broadcast was missed but the user is interacting: recover first.
          TrackerEngine.settle(s, now, true, TimeZone.getDefault());
        }
        TrackerEngine.select(s, id, now, TimeZone.getDefault());
        s.lastSettleElapsed = elapsed;
        persist(c, s);
        schedule(c, now);
        push(c, s);
      } catch (Throwable t) {
        Log.w(TAG, "onSelect failed", t);
        try {
          schedule(c, System.currentTimeMillis());
        } catch (Throwable ignored) {
        }
      }
    }
  }

  /** Local midnight moved (timezone/clock change): re-anchor boundaries, settle, repaint. */
  public static void onTimezoneChanged(Context c) {
    synchronized (LOCK) {
      try {
        State s = ensure(c);
        long now = System.currentTimeMillis();
        TimeZone tz = TimeZone.getDefault();
        s.nextMidnight = TrackerEngine.nextMidnight(now, tz);
        if (s.phase == Phase.TRACKING) {
          s.dayStart = TrackerEngine.startOfToday(now, tz);
        }
        TrackerEngine.settle(s, now, false, tz);
        s.lastSettleElapsed = SystemClock.elapsedRealtime();
        persist(c, s);
        schedule(c, now);
        push(c, s);
      } catch (Throwable t) {
        Log.w(TAG, "onTimezoneChanged failed", t);
      }
    }
  }

  /**
   * The phone's clock/date changed (NTP sync, manual change, or the date flipped at
   * midnight). Settle against the new wall clock, re-anchor the minute alarms to the new
   * minute boundaries and repaint. This is the midnight-reset safety net: even if every
   * alarm had been lost, the system DATE_CHANGED broadcast drives the reset at 00:00.
   */
  public static void onTimeChanged(Context c) {
    synchronized (LOCK) {
      try {
        State s = ensure(c);
        long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        if (TrackerEngine.looksLikeReboot(s, now, elapsed)) {
          TrackerEngine.settle(s, now, true, TimeZone.getDefault());
        } else {
          TrackerEngine.settle(s, now, false, TimeZone.getDefault());
        }
        s.lastSettleElapsed = elapsed;
        persist(c, s);
        schedule(c, now);
        push(c, s);
      } catch (Throwable t) {
        Log.w(TAG, "onTimeChanged failed", t);
      }
    }
  }

  // ----------------------------------------------------------------- widget

  /** Settle + repaint every installed widget (header, banner and activity list). */
  public static void push(Context c, State s) {
    try {
      RemoteViewsCompat(c, s);
    } catch (Throwable t) {
      Log.w(TAG, "push failed", t);
    }
  }

  private static void RemoteViewsCompat(Context c, State s) {
    android.widget.RemoteViews rv = WidgetRenderer.build(c, s, false);
    AppWidgetManagerCompat(c, rv);
    notifyListChanged(c);
  }

  private static void AppWidgetManagerCompat(Context c, android.widget.RemoteViews rv) {
    android.appwidget.AppWidgetManager.getInstance(c)
        .updateAppWidget(new ComponentName(c, MainWidgetProvider.class), rv);
  }

  private static void notifyListChanged(Context c) {
    try {
      ComponentName cn = new ComponentName(c, MainWidgetProvider.class);
      android.appwidget.AppWidgetManager am = android.appwidget.AppWidgetManager.getInstance(c);
      int[] ids = am.getAppWidgetIds(cn);
      if (ids != null && ids.length > 0) {
        am.notifyAppWidgetViewDataChanged(ids, R.id.list);
      }
    } catch (Throwable t) {
      Log.w(TAG, "notify list failed", t);
    }
  }

  /** Tap on a list row (pending-intent template; the row's fill-in supplies the id). */
  public static PendingIntent listTapTemplate(Context c) {
    Intent i = new Intent(c, TapReceiver.class).setAction(ACTION_TAP);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    return PendingIntent.getBroadcast(c, LIST_TAP_RC, i, flags);
  }

  private static PendingIntent tickIntent(Context c) {
    Intent i = new Intent(c, TickReceiver.class).setAction(ACTION_TICK);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    return PendingIntent.getBroadcast(c, TICK_RC, i, flags);
  }

  private static PendingIntent catchAllIntent(Context c) {
    Intent i = new Intent(c, TickReceiver.class).setAction(ACTION_REFRESH);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    return PendingIntent.getBroadcast(c, CATCHALL_RC, i, flags);
  }

  /**
   * Arms BOTH alarm drivers:
   * <ul>
   *   <li>the minute-aligned exact chain (fires at the next wall-clock minute boundary,
   *       aligned to the phone's time — re-anchored on every event and on TIME_SET);</li>
   *   <li>a self-perpetuating inexact repeating catch-all, which never needs re-arming and
   *       therefore cannot die. In Doze it may be coalesced to ~9-minute windows, but any
   *       single fire re-establishes the exact chain.</li>
   * </ul>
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
    // Catch-all: same PendingIntent re-used, so re-arming is idempotent and cheap.
    am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, 60_000L,
        catchAllIntent(c));
  }

  public static void cancelTickAlarm(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    am.cancel(tickIntent(c));
    am.cancel(catchAllIntent(c));
  }
}
