package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.util.TimeZone;

/**
 * System-event recovery net. Every event here funnels into the same settlement:
 *
 * <ul>
 *   <li>BOOT_COMPLETED — reboot downtime is charged to Other (once), the previously active
 *       activity keeps its progress and automatically resumes; midnight crossings inside the
 *       gap are split by the engine and a new day still starts with Sleep.</li>
 *   <li>ACTION_SHUTDOWN — best effort: settle once so the untracked window starts at the
 *       shutdown instant.</li>
 *   <li>DATE_CHANGED / TIME_SET / TIME_CHANGED — the wall clock moved or the date flipped
 *       (midnight!): settle against the new time, re-anchor the minute alarms and repaint.
 *       This guarantees the 00:00 reset and start-of-day even if every alarm was lost.</li>
 *   <li>TIMEZONE_CHANGED — re-anchor day boundaries to the new local midnight.</li>
 * </ul>
 *
 * Even if any broadcast is missed, the monotonic-clock reset still reveals a reboot on the
 * next interaction ({@link TrackerEngine#looksLikeReboot}).
 */
public class SystemEventsReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
      Tracker.syncAndRender(context, true);
    } else if (Intent.ACTION_SHUTDOWN.equals(action)) {
      // Best effort: shrink the untracked window to start at the actual shutdown.
      State s = Tracker.load(context);
      Plan plan = Tracker.loadPlan(context);
      if (s != null) {
        TrackerEngine.settle(s, plan, System.currentTimeMillis(), false,
            TimeZone.getDefault());
        s.lastSettleElapsed = android.os.SystemClock.elapsedRealtime();
        Tracker.persist(context, s);
      }
    } else if (Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
      Tracker.onTimezoneChanged(context);
    } else {
      // DATE_CHANGED, TIME_SET, TIME_CHANGED — clock/date moved; the engine settles
      // against the new wall clock (this is exactly the midnight-reset safety net).
      Tracker.onTimeChanged(context);
    }
  }
}
