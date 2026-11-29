package com.timeline24.tracker;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.Result;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.util.TimeZone;

/**
 * Android glue: task-plan persistence, state persistence, settlement, alarm scheduling and
 * widget broadcasting.
 *
 * <p>Reliability design — the widget must never go stale, so time updates are driven by
 * several independent mechanisms, each of which alone recovers the full state (settle is
 * timestamp-based, so any missed mechanism loses nothing):
 * <ol>
 *   <li>A minute-aligned one-shot alarm (setAndAllowWhileIdle — no exact-alarm permission
 *       needed), re-armed on every event BEFORE any rendering happens, so a rendering
 *       failure can never kill the chain.</li>
 *   <li>A self-perpetuating inexact repeating catch-all alarm: even if the one-shot chain
 *       were somehow lost, this one keeps firing and re-establishes everything.</li>
 *   <li>A dedicated one-shot alarm just past the local day boundary so the day reset (and
 *       repaint) happens even during an idle night; DATE_CHANGED is the second boundary
 *       safety net.</li>
 *   <li>Launcher/system driven updates: APPWIDGET_UPDATE (updatePeriodMillis) and system
 *       date/time broadcasts (DATE_CHANGED / TIME_SET / TIMEZONE_CHANGED / BOOT_COMPLETED)
 *       all funnel through the same settlement. Tapping the widget's refresh affordance
 *       forces a full settle + repaint at any time.</li>
 * </ol>
 *
 * <p>All state lives in two SharedPreferences files (primary + mirror) and every settlement
 * is committed synchronously, so neither process death nor a corrupted file can lose or
 * double-count time. Consumed time is keyed by task id ({@code c_<id>}), so editing the task
 * list never misaligns what was already tracked. The task plan itself (names, icons, colours,
 * budgets, day boundary, split parts) lives in its own file and is validated/repaired on
 * every load; the shipped defaults are the exact v1.2 behaviour.
 */
public final class Tracker {

  private static final String TAG = "Tracker24";

  /** Fired by the ~60-second alarm (signature-guarded so third parties cannot spam it). */
  public static final String ACTION_TICK = "com.timeline24.tracker.TICK";
  public static final String ACTION_REFRESH = "com.timeline24.tracker.REFRESH";
  /** Action carried by the boundary-reset one-shot alarm (handled exactly like a tick). */
  public static final String ACTION_RESET = "com.timeline24.tracker.TICK_RESET";
  /** Action carried by the list's pending-intent template (extras merged with fill-in). */
  public static final String ACTION_TAP = "com.timeline24.tracker.TAP";

  private static final String PREFS = "tracker_state";
  private static final String PREFS_MIRROR = "tracker_state_mirror";
  private static final String CONFIG = "tracker_config";
  private static final Object LOCK = new Object();
  private static final int TICK_RC = 42;
  private static final int CATCHALL_RC = 43;
  private static final int MIDNIGHT_RC = 44;
  private static final int REFRESH_RC = 201;
  private static final int LIST_TAP_RC = 200;

  /** v1.2 positional consumed keys (c0..c4) → shipped task ids, for one-way migration. */
  private static final String[] LEGACY_IDS = {"walk", "study", "eat", "sleep", "other"};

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

  // ------------------------------------------------------------- task plan

  /** Loads the stored task plan, repairing mild corruption in place. Never returns null and
   * never throws — worst case the shipped defaults come back. */
  public static Plan loadPlan(Context c) {
    try {
      SharedPreferences p = c.getSharedPreferences(CONFIG, Context.MODE_PRIVATE);
      int count = p.getInt("count", -1);
      if (count < 0) {
        return Plan.shipped();
      }
      String[] ids = new String[count], names = new String[count],
          icons = new String[count], styles = new String[count];
      long[] limits = new long[count];
      int[] partCount = new int[count];
      long[][] partLimits = new long[count][];
      for (int i = 0; i < count; i++) {
        ids[i] = p.getString("id_" + i, null);
        names[i] = p.getString("name_" + i, null);
        icons[i] = p.getString("icon_" + i, null);
        styles[i] = p.getString("style_" + i, null);
        limits[i] = p.getLong("limit_" + i, -1L);
        partCount[i] = p.getInt("parts_" + i, 1);
        int pc = Math.max(1, partCount[i]);
        long[] pl = new long[pc];
        long total = 0L;
        for (int j = 0; j < pc; j++) {
          pl[j] = p.getLong("part_" + i + "_" + j, -1L);
          if (pl[j] < 0L) pl[j] = 0L;
          total += pl[j];
        }
        if (total != limits[i]) {
          // rescale last part to match the task limit
          if (pc > 0) pl[pc - 1] += (limits[i] - total);
        }
        partLimits[i] = pl;
      }
      String overflow = p.getString("overflow_id", null);
      String autoStart = p.getString("autostart_id", null);
      int boundary = p.getInt("boundary", 0);
      return Plan.repair(ids, names, icons, styles, limits, boundary, overflow, autoStart,
          partCount, partLimits);
    } catch (Throwable t) {
      Log.w(TAG, "loadPlan failed — using shipped defaults", t);
      return Plan.shipped();
    }
  }

  private static void writePlan(Context c, Plan plan) {
    SharedPreferences.Editor e = c.getSharedPreferences(CONFIG, Context.MODE_PRIVATE).edit();
    e.putInt("v", 2);
    e.putInt("count", plan.count());
    for (int i = 0; i < plan.count(); i++) {
      e.putString("id_" + i, plan.id[i]);
      e.putString("name_" + i, plan.name[i]);
      e.putString("icon_" + i, plan.icon[i]);
      e.putString("style_" + i, plan.style[i]);
      e.putLong("limit_" + i, plan.limit[i]);
      e.putInt("parts_" + i, plan.partCount[i]);
      for (int j = 0; j < plan.partCount[i]; j++) {
        e.putLong("part_" + i + "_" + j, plan.partLimits[i][j]);
      }
    }
    e.putString("overflow_id", plan.overflowId);
    e.putString("autostart_id", plan.autoStartId);
    e.putInt("boundary", plan.boundaryMinute);
    e.apply();
  }

  /**
   * Applies a new task plan (or just a new day boundary stored inside it). Re-settles against
   * the new configuration, reconciles the active pointer (the armed task may have vanished or
   * run out of budget), persists and repaints the widget — works mid-day, mid-task.
   *
   * <p>The caller is responsible for constructing a budget-valid plan (see
   * {@link TrackerEngine#moveBudget}, {@link TrackerEngine#addTask},
   * {@link TrackerEngine#deleteTask}); anything else is rejected defensively.
   */
  public static boolean applyConfig(Context c, Plan newPlan) {
    synchronized (LOCK) {
      try {
        ensureV2Migration(c);
        long now = System.currentTimeMillis();
        TimeZone tz = TimeZone.getDefault();
        writePlan(c, newPlan);
        // Re-load state against the NEW plan (consumed is keyed by task id, so existing
        // progress maps cleanly; unknown/deleted tasks simply vanish from the stats).
        State s = read(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE), newPlan);
        if (s == null) {
          s = read(c.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE), newPlan);
        }
        if (s == null) {
          s = new State();
          TrackerEngine.freshInstall(s, newPlan, now, tz);
        }
        TrackerEngine.settle(s, newPlan, now, false, tz);
        // Boundary was re-anchored (or the armed task vanished / shrank): re-pin the open day.
        s.nextMidnight = TrackerEngine.nextBoundary(newPlan, now, tz);
        if (s.phase == Phase.TRACKING) {
          long start = TrackerEngine.startOfToday(newPlan, now, tz);
          if (s.dayStart > start) {
            s.dayStart = start; // day boundary moved into the past: widen the current day
          }
        }
        TrackerEngine.reconcile(s, newPlan, now, tz);
        s.lastSettleElapsed = SystemClock.elapsedRealtime();
        persist(c, s, newPlan);
        schedule(c, now);
        push(c, s);
        return true;
      } catch (Throwable t) {
        Log.w(TAG, "applyConfig failed", t);
        return false;
      }
    }
  }

  /**
   * Restores the SHIPPED configuration — task list, names, icons, colours, budgets and the
   * 00:00 day boundary — wiping every customisation, then settles/repaints like any save.
   * Today's tracked progress for tasks that exist in the shipped plan is kept.
   */
  public static boolean resetToShippedDefaults(Context c) {
    return applyConfig(c, Plan.shipped());
  }

  // ------------------------------------------------------------- persistence

  private static State read(SharedPreferences p, Plan plan) {
    if (p == null || !p.contains("v")) return null;
    State s = new State();
    int ph = p.getInt("phase", 0);
    Phase[] phases = Phase.values();
    s.phase = (ph >= 0 && ph < phases.length) ? phases[ph] : Phase.WAITING;
    s.active = p.getInt("active", -1);
    if (s.active >= plan.count()) {
      s.active = -1; // armed task deleted — reconcile() re-arms the catch-all
    }
    s.dayStart = p.getLong("dayStart", 0L);
    s.nextMidnight = p.getLong("nextMidnight", 0L);
    s.lastSettleWall = p.getLong("lastWall", 0L);
    s.lastSettleElapsed = p.getLong("lastElapsed", 0L);
    s.consumed = new long[plan.count()];
    for (int i = 0; i < plan.count(); i++) {
      s.consumed[i] = Math.max(0L, p.getLong("c_" + plan.id[i], 0L));
    }

    // -------- split parts
    int n = plan.count();
    s.currentPart = new int[n];
    ArraysFill(s.currentPart, -1);
    s.partDone = new boolean[n][];
    for (int i = 0; i < n; i++) {
      s.currentPart[i] = p.getInt("cp_" + plan.id[i], -1);
      int pc = plan.partCount[i];
      s.partDone[i] = new boolean[pc];
      for (int j = 0; j < pc; j++) {
        s.partDone[i][j] = p.getBoolean("pd_" + plan.id[i] + "_" + j, false);
      }
    }

    // -------- history + streak
    for (int k = 0; k < 14; k++) {
      s.historyDays[k] = p.getLong("hd_" + k, 0L);
      s.historyCompleted[k] = (byte) (p.getInt("hc_" + k, 0) != 0 ? 1 : 0);
    }
    s.streak = p.getInt("streak", 0);
    s.lastFinalizedDay = p.getLong("lfd", 0L);

    return s;
  }

  private static void ArraysFill(int[] a, int v) {
    for (int i = 0; i < a.length; i++) a[i] = v;
  }

  public static State load(Context c) {
    ensureV2Migration(c);
    Plan plan = loadPlan(c);
    State s = read(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE), plan);
    if (s == null) {
      // Primary missing or unreadable: fall back to the mirror before declaring
      // this a fresh install, so a corrupted file can never silently reset a day.
      s = read(c.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE), plan);
    }
    return s;
  }

  public static void persist(Context c, State s) {
    persist(c, s, loadPlan(c));
  }

  private static void persist(Context c, State s, Plan plan) {
    write(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(), s, plan);
    write(c.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE).edit(), s, plan);
  }

  private static void write(SharedPreferences.Editor e, State s, Plan plan) {
    e.putInt("v", 2);
    e.putInt("phase", s.phase.ordinal());
    e.putInt("active", s.active);
    e.putLong("dayStart", s.dayStart);
    e.putLong("nextMidnight", s.nextMidnight);
    e.putLong("lastWall", s.lastSettleWall);
    e.putLong("lastElapsed", s.lastSettleElapsed);
    for (int i = 0; i < plan.count(); i++) {
      e.putLong("c_" + plan.id[i], Math.max(0L, s.consumed[i]));
    }

    // -------- split parts
    for (int i = 0; i < plan.count(); i++) {
      e.putInt("cp_" + plan.id[i], i < s.currentPart.length ? s.currentPart[i] : -1);
      if (i < s.partDone.length && s.partDone[i] != null) {
        for (int j = 0; j < s.partDone[i].length; j++) {
          e.putBoolean("pd_" + plan.id[i] + "_" + j, s.partDone[i][j]);
        }
      }
    }

    // -------- history + streak
    for (int k = 0; k < 14; k++) {
      e.putLong("hd_" + k, s.historyDays[k]);
      e.putInt("hc_" + k, s.historyCompleted[k] != 0 ? 1 : 0);
    }
    e.putInt("streak", s.streak);
    e.putLong("lfd", s.lastFinalizedDay);
    e.commit(); // synchronous: survives instant process death / shutdown
  }

  /** One-way migration of the v1.2 consumed-time keys (positional c0..c4) onto the shipped
   * task ids (c_walk..c_other), so v1.2 users keep today's progress after upgrading.
   * Idempotent and cheap after the first run. */
  private static void ensureV2Migration(Context c) {
    try {
      SharedPreferences cfg = c.getSharedPreferences(CONFIG, Context.MODE_PRIVATE);
      if (cfg.getBoolean("migrated_v2", false)) return;
      SharedPreferences primary = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
      SharedPreferences mirror = c.getSharedPreferences(PREFS_MIRROR, Context.MODE_PRIVATE);
      SharedPreferences.Editor ep = primary.edit();
      SharedPreferences.Editor em = mirror.edit();
      for (int i = 0; i < LEGACY_IDS.length; i++) {
        long fromPrimary = primary.getLong("c" + i, -1L);
        long fromMirror = mirror.getLong("c" + i, -1L);
        long v = fromPrimary >= 0L ? fromPrimary : (fromMirror >= 0L ? fromMirror : 0L);
        String key = "c_" + LEGACY_IDS[i];
        if (!primary.contains(key)) ep.putLong(key, v);
        if (!mirror.contains(key)) em.putLong(key, v);
      }
      ep.apply();
      em.apply();
      cfg.edit().putBoolean("migrated_v2", true).apply();
    } catch (Throwable t) {
      Log.w(TAG, "legacy migration failed (non-fatal)", t);
    }
  }

  private static State readOrFresh(Context c, Plan plan) {
    State s = load(c); // migration + plan load + fallback
    if (s == null) {
      s = new State();
      TrackerEngine.freshInstall(s, plan, System.currentTimeMillis(), TimeZone.getDefault());
      persist(c, s, plan);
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
      ensureV2Migration(c);
      Plan plan = loadPlan(c);
      State s = readOrFresh(c, plan);
      long now = System.currentTimeMillis();
      long elapsed = SystemClock.elapsedRealtime();
      boolean boot = forceBoot || TrackerEngine.looksLikeReboot(s, now, elapsed);
      Result r = TrackerEngine.settle(s, plan, now, boot, TimeZone.getDefault());
      s.lastSettleElapsed = elapsed;
      persist(c, s, plan);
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
   * chain), then repaint — every minute, per the system clock. Never throws — the alarm
   * chain outlives anything.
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
      push(c, o.state);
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
        long now = System.currentTimeMillis();
        ensureV2Migration(c);
        Plan plan = loadPlan(c);
        State s = readOrFresh(c, plan);
        long elapsed = SystemClock.elapsedRealtime();
        if (TrackerEngine.looksLikeReboot(s, now, elapsed)) {
          // Boot broadcast was missed but the user is interacting: recover first.
          TrackerEngine.settle(s, plan, now, true, TimeZone.getDefault());
        }
        TrackerEngine.select(s, plan, id, now, TimeZone.getDefault());
        s.lastSettleElapsed = elapsed;
        persist(c, s, plan);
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

  /** Local timezone moved: re-anchor boundaries, settle, repaint. */
  public static void onTimezoneChanged(Context c) {
    synchronized (LOCK) {
      try {
        long now = System.currentTimeMillis();
        ensureV2Migration(c);
        Plan plan = loadPlan(c);
        State s = readOrFresh(c, plan);
        TimeZone tz = TimeZone.getDefault();
        // Settle against the CURRENT boundaries first, so a pending day rollover is never
        // skipped (e.g. a timezone change exactly at the boundary), then re-anchor.
        TrackerEngine.settle(s, plan, now, false, tz);
        s.nextMidnight = TrackerEngine.nextBoundary(plan, now, tz);
        if (s.phase == Phase.TRACKING) {
          s.dayStart = TrackerEngine.startOfToday(plan, now, tz);
        }
        TrackerEngine.settle(s, plan, now, false, tz);
        s.lastSettleElapsed = SystemClock.elapsedRealtime();
        persist(c, s, plan);
        schedule(c, now);
        push(c, s);
      } catch (Throwable t) {
        Log.w(TAG, "onTimezoneChanged failed", t);
      }
    }
  }

  /**
   * The phone's clock/date changed (NTP sync, manual change, or the date flipped at the day
   * boundary). Settle against the NEW wall clock — a manual clock change is NOT a reboot,
   * so the wall-clock gap is charged honestly to the running activity. The monotonic-clock
   * reset check inside sync() still catches a genuine reboot on this path too.
   * This is the boundary-reset safety net: even if every alarm had been lost, the system
   * DATE_CHANGED broadcast drives the reset at the boundary.
   */
  public static void onTimeChanged(Context c) {
    syncAndRender(c, false);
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
    android.widget.RemoteViews rv = WidgetRenderer.build(c, s, loadPlan(c), false);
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

  /**
   * Tap on a list row (pending-intent template; the row's fill-in supplies the id).
   *
   * <p>The template MUST be mutable: the fill-in intent carrying the row id is merged into it
   * at tap time by the system (see {@code PendingIntent.send(Context, int, Intent)} — with an
   * immutable template the fill-in is silently ignored and the tap never reaches us).
   * The intent is explicit (our own TapReceiver) and the only mergeable extra is the row id,
   * which TapReceiver bounds-checks anyway.
   */
  public static PendingIntent listTapTemplate(Context c) {
    Intent i = new Intent(c, TapReceiver.class).setAction(ACTION_TAP);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE;
    return PendingIntent.getBroadcast(c, LIST_TAP_RC, i, flags);
  }

  /** Tap-to-refresh: full settle + repaint. No fill-in involved, so immutable is fine. */
  public static PendingIntent refreshPendingIntent(Context c) {
    Intent i = new Intent(c, TapReceiver.class).setAction(ACTION_REFRESH);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    return PendingIntent.getBroadcast(c, REFRESH_RC, i, flags);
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

  private static PendingIntent midnightIntent(Context c) {
    Intent i = new Intent(c, TickReceiver.class).setAction(ACTION_RESET);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    return PendingIntent.getBroadcast(c, MIDNIGHT_RC, i, flags);
  }

  /**
   * Arms the refresh drivers. No exact alarms and no SCHEDULE_EXACT_ALARM permission are
   * used anywhere:
   * <ul>
   *   <li>a minute-aligned one-shot via setAndAllowWhileIdle (fires even in Doze, throttled
   *       by the system) — re-anchored to the phone's wall-clock minute boundary on every
   *       event and on TIME_SET, so refresh follows system time;</li>
   *   <li>a self-perpetuating inexact repeating catch-all, which never needs re-arming and
   *       therefore cannot die — any single fire re-establishes the minute one-shot;</li>
   *   <li>a dedicated one-shot just past the local day boundary so the reset lands even
   *       during an idle night (DATE_CHANGED is a second safety net).</li>
   * </ul>
   */
  /**
   * Arms the refresh drivers. When a task is actively tracking, uses 1-second live cadence
   * so the header countdown ticks second-by-second; otherwise minute cadence.
   *
   * @param s current state (used to decide live vs minute cadence). May be null.
   */
  public static void schedule(Context c, long now, State s) {
    boolean live = s != null && s.phase == Phase.TRACKING && s.active >= 0;
    schedule(c, now, live);
  }

  private static void schedule(Context c, long now, boolean live) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (live) {
      // Live second-by-second countdown while a task is running: 1-second one-shot that
      // re-arms itself through tick() until the task stops.
      long trigger = SystemClock.elapsedRealtime() + 1000L;
      PendingIntent pi = tickIntent(c);
      am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi);
      am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, 60_000L,
          catchAllIntent(c));
    } else {
      long nextMinute = (now / 60_000L + 1L) * 60_000L;
      long trigger = SystemClock.elapsedRealtime() + Math.max(1000L, nextMinute - now);
      PendingIntent pi = tickIntent(c);
      am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi);
      am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, 60_000L,
          catchAllIntent(c));
    }
    try {
      Plan plan = loadPlan(c);
      long mid = TrackerEngine.nextBoundary(plan, now, TimeZone.getDefault());
      long delay = mid - now;
      if (delay > 0L && delay <= 26L * 3_600_000L) {
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + delay + 500L, midnightIntent(c));
      }
    } catch (Throwable t) {
      Log.w(TAG, "boundary alarm schedule failed", t);
    }
  }

  public static void schedule(Context c, long now) {
    schedule(c, now, false);
  }

  public static void cancelTickAlarm(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    am.cancel(tickIntent(c));
    am.cancel(catchAllIntent(c));
    am.cancel(midnightIntent(c));
  }
}
