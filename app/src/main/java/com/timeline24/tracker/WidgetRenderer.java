package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.WidgetHeaderModel;

/** Root RemoteViews builder. The launcher-owned Chronometer is the live, low-power ticker. */
public final class WidgetRenderer {
  static final int[] COLOR = {
      0xFFF5B942, 0xFFF06470, 0xFF36B779, 0xFFA78BFA, 0xFF94A3B8
  };
  static final int[] DOT_RES = {
      R.drawable.dot_walk, R.drawable.dot_study, R.drawable.dot_eat,
      R.drawable.dot_sleep, R.drawable.dot_other
  };

  private WidgetRenderer() {}

  /** @param preview use an inline row host instead of the launcher collection adapter. */
  public static RemoteViews build(Context context, Data data, boolean preview) {
    RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_root);
    views.setOnClickPendingIntent(R.id.header_refresh, Tracker.refreshIntent(context));
    if (data == null || data.state == null) return views;
    long now = System.currentTimeMillis();
    long elapsedNow = SystemClock.elapsedRealtime();
    RoutineEngine.State state = data.state;

    // Header/banner state comes from the JVM-tested model (fixes the v1.3 TRACKING bug).
    WidgetHeaderModel.Header header = WidgetHeaderModel.header(data, now, elapsedNow);
    views.setInt(R.id.header_dot, "setBackgroundResource",
        header.iconIndex >= 0 ? DOT_RES[header.iconIndex] : R.drawable.dot_grey);
    views.setTextColor(R.id.header_status, header.statusColor);
    views.setTextViewText(R.id.header_status, header.status);
    views.setViewVisibility(R.id.header_countdown, header.showCountdown ? View.VISIBLE : View.GONE);
    if (header.showCountdown) {
      views.setChronometer(R.id.header_countdown, header.countdownBaseElapsed,
          header.countdownFormat, true);
      views.setChronometerCountDown(R.id.header_countdown, true);
      views.setTextColor(R.id.header_countdown, header.countdownColor);
    } else {
      // RemoteViews updates reuse the launcher's Chronometer instance. Stop its previous
      // countdown when the tracker leaves a live state so hidden timers cannot keep ticking.
      views.setChronometer(R.id.header_countdown, elapsedNow, "", false);
    }

    WidgetHeaderModel.Banner banner = WidgetHeaderModel.banner(data, now, elapsedNow);
    if (banner.kind == WidgetHeaderModel.BannerKind.NONE) {
      // Stop the previous waiting countdown before hiding the banner.
      views.setChronometer(R.id.banner_right, elapsedNow, "", false);
      views.setViewVisibility(R.id.banner, View.GONE);
    } else {
      views.setViewVisibility(R.id.banner, View.VISIBLE);
      views.setInt(R.id.banner, "setBackgroundResource",
          banner.kind == WidgetHeaderModel.BannerKind.USER_LEFT
              ? R.drawable.bg_banner_red : R.drawable.bg_banner);
      views.setTextViewText(R.id.banner_left, banner.left);
      views.setTextColor(R.id.banner_left, banner.leftColor);
      if (banner.rightBaseElapsed != 0L) {
        views.setChronometer(R.id.banner_right, banner.rightBaseElapsed, banner.rightFormat, true);
        views.setChronometerCountDown(R.id.banner_right, true);
      } else {
        views.setTextViewText(R.id.banner_right, banner.right);
      }
      views.setTextColor(R.id.banner_right, banner.rightColor);
    }

    views.setViewVisibility(R.id.list, preview ? View.GONE : View.VISIBLE);
    views.setViewVisibility(R.id.preview_row_host, preview ? View.VISIBLE : View.GONE);
    if (!preview) {
      views.setRemoteAdapter(R.id.list, new Intent(context, WidgetService.class));
      views.setEmptyView(R.id.list, R.id.list_loading);
      views.setPendingIntentTemplate(R.id.list, Tracker.listTapTemplate(context));
    }
    return views;
  }
}
