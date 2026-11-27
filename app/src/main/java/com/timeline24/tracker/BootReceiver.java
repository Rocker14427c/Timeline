package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.util.TimeZone;

/**
 * Reboot recovery.
 *
 * <ul>
 *   <li>On BOOT_COMPLETED: the wall-clock gap since the last settlement is untracked
 *       downtime — it is charged to Other (once), the previously active activity keeps its
 *       progress and automatically resumes. Midnight crossings inside the gap are split
 *       correctly by the engine, and a new day still starts with Sleep.</li>
 *   <li>On ACTION_SHUTDOWN (best effort): settle once so the downtime window starts at the
 *       shutdown instant instead of the previous tick.</li>
 * </ul>
 *
 * Even if this broadcast is ever missed, {@link TrackerEngine#looksLikeReboot} detects the
 * reboot from the monotonic-clock reset on the next interaction.
 */
public class BootReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
      Tracker.syncAndRender(context, true);
    } else if (Intent.ACTION_SHUTDOWN.equals(action)) {
      // Best effort: shrink the untracked window to start at the actual shutdown.
      State s = Tracker.load(context);
      if (s != null) {
        TrackerEngine.settle(s, System.currentTimeMillis(), false, TimeZone.getDefault());
        s.lastSettleElapsed = android.os.SystemClock.elapsedRealtime();
        Tracker.persist(context, s);
      }
    }
  }
}
