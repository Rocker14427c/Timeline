package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Minute/edge-aligned refresh, fired by the alarm armed in {@link Tracker#schedule}.
 * Guarded by a signature-level permission so other apps cannot wake us.
 */
public class TickReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(final Context context, Intent intent) {
    final PendingResult pending = goAsync();
    Tracker.onBroadcast(context, "tick", new Runnable() {
      @Override public void run() { pending.finish(); }
    });
  }
}
