package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Automatic settle tick, fired by the state-aware alarm in {@link Tracker#schedule}.
 * It runs each second while a task is active and at minute cadence otherwise; the widget's
 * native Chronometer handles the visible per-second countdown. Signature-guarded against spam.
 */
public class TickReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    Tracker.tick(context);
  }
}
