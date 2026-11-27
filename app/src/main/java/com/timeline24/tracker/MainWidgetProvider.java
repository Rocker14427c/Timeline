package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;

/**
 * Home-screen widget provider. Also hosts the widget lifecycle callbacks:
 * every update re-settles the engine (so the launcher's own refresh requests
 * keep time accurate), and removing the last widget cancels the alarm.
 */
public class MainWidgetProvider extends AppWidgetProvider {

  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
      Tracker.onTimezoneChanged(context);
    } else {
      super.onReceive(context, intent);
    }
  }

  @Override
  public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
    Tracker.syncAndRender(context, false);
  }

  @Override
  public void onEnabled(Context context) {
    Tracker.schedule(context, System.currentTimeMillis());
  }

  @Override
  public void onDisabled(Context context) {
    // Last widget removed: stop waking the device for updates. State persists.
    Tracker.cancelTickAlarm(context);
  }
}
