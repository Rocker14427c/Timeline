package com.timeline24.tracker;

import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Task;

/**
 * Quick Settings tile showing what is being tracked; tap opens the tracker
 * (Phase 5, audit row 49). Reads the in-memory snapshot only — no disk on the main thread.
 */
public class TrackerTile extends TileService {

  @Override public void onStartListening() {
    super.onStartListening();
    refresh();
  }

  private void refresh() {
    try {
      Tile tile = getQsTile();
      if (tile == null) return;
      Data data = Tracker.peek();
      Task active = data == null || data.state.activeId == null ? null
          : data.schedule.find(data.state.activeId);
      if (data == null) {
        tile.setLabel("24H Tracker");
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle("Tap to open");
      } else if (active != null && data.state.phase == Phase.TRACKING) {
        tile.setLabel(active.name);
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle("Tracking now");
      } else if (data.state.phase == Phase.COMPLETED) {
        tile.setLabel("Day complete");
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle("All budgets met");
      } else {
        tile.setLabel("24H Tracker");
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle("Tap to open");
      }
      tile.setState(Tile.STATE_ACTIVE);
      tile.updateTile();
    } catch (Throwable ignored) { }
  }

  @Override public void onClick() {
    try {
      Intent open = new Intent(this, MainActivity.class)
          .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
      startActivityAndCollapse(open);
    } catch (Throwable t) {
      try {
        startActivity(new Intent(this, MainActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
      } catch (Throwable ignored) { }
    }
  }
}
