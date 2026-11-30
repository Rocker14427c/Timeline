package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Platform recovery net for boot, midnight/date, clock and timezone changes. */
public class SystemEventsReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
      Tracker.syncAndRender(context, true);
    } else if (Intent.ACTION_SHUTDOWN.equals(action)) {
      Tracker.onShutdown(context);
    } else if (Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
      Tracker.onTimezoneChanged(context);
    } else {
      // DATE_CHANGED / TIME_SET / TIME_CHANGED all use timestamp-based settlement.
      Tracker.onTimeChanged(context);
    }
  }
}
