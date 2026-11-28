package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.timeline24.tracker.core.Plan;

/**
 * Handles taps on the widget's activity icons. Not exported: only our own
 * PendingIntents can reach it. The receiver re-validates all rules on every tap
 * (waiting / user-left / completed / already-active taps are safely ignored),
 * so tapping can never corrupt or reset progress.
 */
public class TapReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (Tracker.ACTION_REFRESH.equals(intent.getAction())) {
      Tracker.syncAndRender(context, false);
      return;
    }
    int id = intent.getIntExtra("id", -1);
    Plan plan = Tracker.loadPlan(context);
    if (id >= 0 && id < plan.count()) {
      Tracker.onSelect(context, id);
    }
  }
}
