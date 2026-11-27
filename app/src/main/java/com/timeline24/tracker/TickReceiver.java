package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Minute-aligned visual refresh, fired by the alarm we arm in {@link Tracker#schedule}.
 * Guarded by a signature-level permission so other apps cannot wake us.
 */
public class TickReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    Tracker.tick(context);
  }
}
