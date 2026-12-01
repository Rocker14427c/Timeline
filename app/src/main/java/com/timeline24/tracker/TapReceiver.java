package com.timeline24.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Routes widget collection taps to the single persisted tracker state. */
public class TapReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(final Context context, Intent intent) {
    final PendingResult pending = goAsync();
    Tracker.Listener done = new Tracker.Listener() {
      @Override public void onData(Tracker.SyncOutcome outcome) { pending.finish(); }
    };
    String action = intent.getAction();
    String id = intent.getStringExtra("task_id");
    if (Tracker.ACTION_REFRESH.equals(action)) {
      Tracker.syncAndRender(context, false, done);
    } else if (id != null) {
      Tracker.onSelect(context, id, done);
    } else {
      Tracker.onSelect(context, intent.getIntExtra("id", -1), done);
    }
  }
}
