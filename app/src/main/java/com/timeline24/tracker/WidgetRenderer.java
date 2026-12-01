package com.timeline24.tracker;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.WidgetHeaderModel;
import com.timeline24.tracker.core.WidgetHeaderModel.BannerMode;
import com.timeline24.tracker.core.WidgetHeaderModel.Tone;

/** Root RemoteViews builder. The launcher-owned Chronometer is the live, low-power ticker. */
public final class WidgetRenderer {
  static final int[] COLOR = {
      0xFFF5B942, 0xFFF06470, 0xFF36B779, 0xFFA78BFA, 0xFF94A3B8
  };
  static final int[] DOT_RES = {
      R.drawable.dot_walk, R.drawable.dot_study, R.drawable.dot_eat,
      R.drawable.dot_sleep, R.drawable.dot_other
  };
  private static final int TEXT_PRIMARY = 0xFFF1F5F9;
  private static final int TEXT_SECONDARY = 0xFF94A3B8;
  private static final int CORAL = 0xFFF06470;

  private WidgetRenderer() {}

  /** @param preview use an inline row host instead of the launcher collection adapter. */
  public static RemoteViews build(Context context, Data data, boolean preview) {
    RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_root);
    views.setOnClickPendingIntent(R.id.header_refresh, Tracker.refreshIntent(context));
    if (data == null || data.state == null) return views;
    long now = System.currentTimeMillis();
    long elapsedNow = SystemClock.elapsedRealtime();
    WidgetHeaderModel header = WidgetHeaderModel.from(data, now, elapsedNow);

    views.setInt(R.id.header_dot, "setBackgroundResource",
        header.dotIcon >= 0 ? DOT_RES[header.dotIcon] : R.drawable.dot_grey);
    int statusColor = TEXT_SECONDARY;
    if (header.statusTone == Tone.TASK && header.dotIcon >= 0) statusColor = COLOR[header.dotIcon];
    else if (header.statusTone == Tone.CORAL) statusColor = CORAL;
    else if (header.statusTone == Tone.PRIMARY) statusColor = TEXT_PRIMARY;
    views.setTextColor(R.id.header_status, statusColor);
    views.setTextViewText(R.id.header_status, header.statusText);
    views.setViewVisibility(R.id.header_countdown,
        header.countdownVisible ? View.VISIBLE : View.GONE);
    if (header.countdownVisible) {
      views.setChronometer(R.id.header_countdown, header.countdownBaseMs,
          header.countdownFormat, true);
      views.setChronometerCountDown(R.id.header_countdown, header.countdownDown);
      views.setTextColor(R.id.header_countdown, TEXT_SECONDARY);
    } else {
      // RemoteViews updates reuse the launcher's Chronometer instance. Stop its previous
      // countdown when the tracker leaves a live state so hidden timers cannot keep ticking.
      views.setChronometer(R.id.header_countdown, elapsedNow, "", false);
    }

    if (header.bannerMode != BannerMode.WAITING_COUNTDOWN) {
      // Stop the previous waiting countdown before reusing this Chronometer for static text.
      views.setChronometer(R.id.banner_right, elapsedNow, "", false);
    }
    switch (header.bannerMode) {
      case WAITING_COUNTDOWN:
        views.setViewVisibility(R.id.banner, View.VISIBLE);
        views.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner);
        views.setTextViewText(R.id.banner_left, header.bannerLeft);
        views.setTextColor(R.id.banner_left, TEXT_PRIMARY);
        views.setChronometer(R.id.banner_right, header.bannerRightBaseMs,
            header.bannerRightFormat, true);
        views.setChronometerCountDown(R.id.banner_right, true);
        views.setTextColor(R.id.banner_right, TEXT_SECONDARY);
        break;
      case USER_LEFT:
        views.setViewVisibility(R.id.banner, View.VISIBLE);
        views.setInt(R.id.banner, "setBackgroundResource", R.drawable.bg_banner_red);
        views.setTextViewText(R.id.banner_left, header.bannerLeft);
        views.setTextColor(R.id.banner_left, CORAL);
        views.setTextViewText(R.id.banner_right, header.bannerRight);
        views.setTextColor(R.id.banner_right, TEXT_SECONDARY);
        break;
      default:
        views.setViewVisibility(R.id.banner, View.GONE);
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
