package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Platform recovery net for boot, midnight/date, clock and timezone changes.
 *
 * <p>On API 26+ manifest receivers only get the implicit broadcasts on the platform's
 * exemption list (verified: BOOT_COMPLETED, TIME_SET, TIMEZONE_CHANGED are exempt;
 * DATE_CHANGED and ACTION_SHUTDOWN are not — docs/IMPROVEMENT_PLAN.md §"Verified facts").
 * Settlement is timestamp-based, so the boundary alarms and re-settles on every wake source
 * cover the undeliverable broadcasts; these handlers remain as best-effort extras.
 */
public class SystemEventsReceiver extends BroadcastReceiver {
  @Override public void onReceive(final Context context, Intent intent) {
    String action = intent.getAction();
    // goAsync: persistence must complete after onReceive returns (no disk I/O on main).
    final PendingResult pending = goAsync();
    Tracker.onBroadcast(context, action, new Runnable() {
      @Override public void run() { pending.finish(); }
    });
  }
}
