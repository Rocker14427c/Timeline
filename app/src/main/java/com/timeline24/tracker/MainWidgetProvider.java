package com.timeline24.tracker;

import android.appwidget.AppWidgetProvider;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;

/** Widget lifecycle hooks. Every launcher update runs the shared timestamp-based settlement. */
public class MainWidgetProvider extends AppWidgetProvider {
  @Override public void onReceive(Context context, Intent intent) {
    if (Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction())) {
      Tracker.onTimezoneChanged(context, null);
    } else super.onReceive(context, intent);
  }

  @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
    Tracker.syncAndRender(context, false, null);
  }

  @Override public void onEnabled(Context context) {
    Tracker.syncAndRender(context, false, null);
  }

  @Override public void onDisabled(Context context) {
    Tracker.cancelTickAlarm(context);
  }
}
