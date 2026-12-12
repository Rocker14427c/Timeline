package com.timeline24.tracker.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.timeline24.tracker.Tracker;

/**
 * Handles notification actions and the snooze wake-up.
 *
 * <p>Not exported: only this app's own notifications can reach it. Every path settles through
 * {@link Tracker} first, so a snooze fired hours late still reports the current state rather
 * than the state the notification was built from.
 */
public final class NotificationReceiver extends BroadcastReceiver {

  public static final String ACTION_SNOOZE = "com.timeline24.tracker.SNOOZE";
  public static final String ACTION_SNOOZE_FIRE = "com.timeline24.tracker.SNOOZE_FIRE";

  @Override
  public void onReceive(Context context, Intent intent) {
    if (context == null || intent == null || intent.getAction() == null) return;
    String action = intent.getAction();
    try {
      if (ACTION_SNOOZE.equals(action)) {
        int minutes = intent.getIntExtra("minutes", Notifier.QUICK_SNOOZE_MINUTES);
        Notifier.snooze(context, minutes);
        Tracker.syncQuiet(context);
      } else if (ACTION_SNOOZE_FIRE.equals(action)) {
        Tracker.syncQuiet(context);
        Notifier.repostCurrent(Lang.wrap(context));
      }
    } catch (Throwable ignored) {
      // A failed snooze must never surface as a crash from a broadcast.
    }
  }
}
