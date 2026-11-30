package com.timeline24.tracker.ui;

import android.app.Activity;
import android.view.View;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;

/**
 * What a screen may ask the activity to do.
 *
 * <p>Screens never call {@code Tracker} and rebuild themselves: they request a refresh, and the
 * activity settles once and rebinds every screen from the same immutable snapshot. That keeps a
 * single source of truth for "what is on screen" and makes the per-second tick a pure
 * read-and-paint operation.
 */
public interface Host {

  Activity activity();

  /** The palette resolved for the current theme. */
  Ds ds();

  /** The settled snapshot every screen renders from. Never null after the first bind. */
  Data data();

  /** Wall-clock instant the current snapshot was settled at. */
  long now();

  /** Settle again, then rebind every screen. Used after any engine mutation. */
  void refresh();

  /** Rebuild the visible screen's view tree (structural change, not a repaint). */
  void rebuild();

  /** Shows an engine {@code Operation} as a snack, with the engine's own wording. */
  void showOperation(Operation operation);

  void showMessage(CharSequence message);

  /** Switches destination: 0 Today, 1 Customize, 2 History, 3 Settings. */
  void selectTab(int index);

  /** Opens the task editor for {@code taskId} on the Customize destination. */
  void editTask(String taskId);

  /** Opens the recovery sheet, from Today or from a History day. */
  void recoverTime();

  /** Light tick, only when haptics are enabled. */
  void haptic(View source);
}
