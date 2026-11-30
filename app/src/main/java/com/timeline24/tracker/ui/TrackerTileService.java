package com.timeline24.tracker.ui;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.timeline24.tracker.MainActivity;
import com.timeline24.tracker.R;
import com.timeline24.tracker.Tracker;
import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Task;

/**
 * Quick Settings tile: shows what is running and switches to the next task on tap.
 *
 * <p>It reads the same persisted state as the widget, so the tile can never disagree with the
 * app, and a tap uses the identical {@link Tracker#onSelect} transition — no separate code path,
 * no extra permission, no service lifetime beyond the system's own binding.
 */
@TargetApi(Build.VERSION_CODES.N)
public final class TrackerTileService extends TileService {

  @Override
  public void onStartListening() {
    super.onStartListening();
    Tracker.syncQuiet(this);
    render();
  }

  @Override
  public void onClick() {
    super.onClick();
    Data data = Tracker.load(this);
    String next = nextTaskId(data);
    if (next == null) {
      openApp();
      return;
    }
    Tracker.onSelect(this, next);
    render();
  }

  /**
   * {@code Tile.TILE_STATE_*} values. Spelled out because the constants have already disappeared
   * from one preview SDK this project compiles against, while the wire values are part of the
   * published contract since API 24 and cannot be renumbered without breaking every tile.
   */
  private static final int TILE_UNAVAILABLE = 0;
  private static final int TILE_INACTIVE = 1;
  private static final int TILE_ACTIVE = 2;

  private void render() {
    Tile tile = getQsTile();
    if (tile == null) return;
    Data data = Tracker.load(this);
    long now = System.currentTimeMillis();
    String reset = TimeFmt.clock(this, RoutineEngine.nextDayStart(now, Prefs.timeZone(),
        data.dayStartHour));
    Task active = data.schedule.find(data.state.activeId);
    if (data.state.phase == Phase.TRACKING && active != null) {
      tile.setLabel(active.name);
      tile.setContentDescription(getString(R.string.cd_switch_task, active.name));
      tile.setState(TILE_ACTIVE);
      if (Build.VERSION.SDK_INT >= 29) {
        tile.setSubtitle(getString(R.string.remaining_short,
            Fmt.hm(RoutineEngine.liveRemainingMs(data, now))));
      }
    } else if (data.state.phase == Phase.USER_LEFT) {
      tile.setLabel(getString(R.string.widget_state_user_left));
      tile.setContentDescription(getString(R.string.status_user_left, reset));
      tile.setState(TILE_UNAVAILABLE);
      if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle(getString(R.string.recover_time));
    } else if (data.state.phase == Phase.COMPLETED) {
      tile.setLabel(getString(R.string.widget_state_completed));
      tile.setContentDescription(getString(R.string.status_completed, reset));
      tile.setState(TILE_INACTIVE);
      if (Build.VERSION.SDK_INT >= 29) {
        tile.setSubtitle(getString(R.string.hero_resets_in, reset));
      }
    } else {
      tile.setLabel(getString(R.string.tile_label));
      tile.setContentDescription(getString(R.string.tile_switch_hint));
      tile.setState(TILE_INACTIVE);
      if (Build.VERSION.SDK_INT >= 29) {
        tile.setSubtitle(getString(R.string.widget_state_waiting, reset));
      }
    }
    int icon = active == null ? RoutineEngine.ICON_OTHER : active.icon;
    tile.setIcon(Icon.createWithResource(this, Icons.task(icon)));
    tile.updateTile();
  }

  /** The next task in schedule order that still has time left; null when there is none. */
  private String nextTaskId(Data data) {
    if (data.state.phase != Phase.TRACKING && data.state.phase != Phase.WAITING) return null;
    int start = data.schedule.indexOf(data.state.activeId);
    int count = data.schedule.tasks.size();
    for (int step = 1; step <= count; step++) {
      int index = (start + step) % count;
      if (index < 0 || index >= count) continue;
      Task candidate = data.schedule.tasks.get(index);
      if (candidate == null) continue;
      if (RoutineEngine.isComplete(data, candidate.id)) continue;
      if (RoutineEngine.availableMinutes(data, candidate.id) <= 0) continue;
      return candidate.id;
    }
    return null;
  }

  private void openApp() {
    try {
      Intent intent = new Intent(this, MainActivity.class)
          .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      startActivityAndCollapse(intent);
    } catch (Throwable ignored) {
      // A tile tap must never crash the system UI process binding us.
    }
  }

  /** Convenience for a "add the tile" hint in Settings. */
  public static boolean supported(Context context) {
    return Build.VERSION.SDK_INT >= 24 && context != null;
  }

  /** Localised tile label so Settings can quote it verbatim. */
  public static String label(Context context) {
    return context.getString(R.string.tile_label);
  }
}
