package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Routes widget collection taps to the single persisted tracker state. */
public class TapReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context, Intent intent) {
    if (Tracker.ACTION_REFRESH.equals(intent.getAction())) {
      Tracker.syncAndRender(context, false);
      return;
    }
    String id = intent.getStringExtra("task_id");
    if (id == null) {
      int oldIndex = intent.getIntExtra("id", -1);
      if (oldIndex >= 0) Tracker.onSelect(context, oldIndex);
    } else {
      Tracker.onSelect(context, id);
    }
  }
}
