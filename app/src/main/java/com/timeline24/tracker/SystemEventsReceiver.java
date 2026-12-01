package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Platform recovery net for boot and timezone changes. On API 26+ the clock-adjustment
 * broadcasts are no longer delivered to manifest receivers; MainActivity registers for those
 * at runtime and every render/settlement path is timestamp-based, so nothing is lost.
 */
public class SystemEventsReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
      Tracker.syncAndRender(context, true);
    } else if (Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
      Tracker.onTimezoneChanged(context);
    }
  }
}
