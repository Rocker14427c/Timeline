package com.timeline24.tracker.ui;

import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Drag-to-reorder for a vertical list of rows built from framework views.
 *
 * <p>The handle owns the touch stream (the row keeps its click and long-press), the dragged row
 * follows the finger, siblings slide out of the way, and on release the host is told only the
 * from/to pair — the engine performs the move, so the daily budget can never be broken by a
 * gesture. Rows whose move is rejected snap back on the next bind.
 *
 * <p>Arrow buttons in Customize provide the same reorder for touch-less and screen-reader use.
 */
final class DragReorder implements View.OnTouchListener {

  interface Callback {
    void onMoved(int from, int to);
  }

  private final LinearLayout container;
  private final View row;
  private final Callback callback;

  private float startY;
  private int fromIndex = -1;
  private boolean dragging;

  DragReorder(LinearLayout container, View row, View handle, Callback callback) {
    this.container = container;
    this.row = row;
    this.callback = callback;
    handle.setOnTouchListener(this);
  }

  @Override
  public boolean onTouch(View handle, MotionEvent event) {
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        dragging = true;
        startY = event.getRawY();
        fromIndex = container.indexOfChild(row);
        row.setElevation(row.getResources().getDisplayMetrics().density * 8f);
        handle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (handle.getParent() != null) {
          handle.getParent().requestDisallowInterceptTouchEvent(true);
        }
        return true;

      case MotionEvent.ACTION_MOVE:
        if (!dragging) return false;
        float dy = event.getRawY() - startY;
        row.setTranslationY(dy);
        shiftSiblings(fromIndex, dy);
        return true;

      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        if (!dragging) return false;
        dragging = false;
        float released = row.getTranslationY();
        int to = targetIndex(fromIndex, released);
        row.setTranslationY(0f);
        row.setElevation(0f);
        resetSiblings();
        if (handle.getParent() != null) {
          handle.getParent().requestDisallowInterceptTouchEvent(false);
        }
        if (to >= 0 && fromIndex >= 0 && to != fromIndex && callback != null) {
          callback.onMoved(fromIndex, to);
        }
        return true;

      default:
        return false;
    }
  }

  /** Slides the rows the dragged row has passed, so the drop position is visible. */
  private void shiftSiblings(int from, float dy) {
    if (from < 0) return;
    int height = row.getHeight();
    if (height <= 0) return;
    for (int i = 0; i < container.getChildCount(); i++) {
      View child = container.getChildAt(i);
      if (child == row) continue;
      if (i < from && dy < 0 && (from - i) * height > -dy) {
        child.setTranslationY(height);
      } else if (i > from && dy > 0 && (i - from) * height < dy) {
        child.setTranslationY(-height);
      } else {
        child.setTranslationY(0f);
      }
    }
  }

  private void resetSiblings() {
    for (int i = 0; i < container.getChildCount(); i++) {
      container.getChildAt(i).setTranslationY(0f);
    }
  }

  /** The index the dragged row's centre now sits in. */
  private int targetIndex(int from, float dy) {
    if (from < 0 || container.getChildCount() == 0) return from;
    float centre = row.getTop() + row.getHeight() / 2f + dy;
    int target = from;
    for (int i = 0; i < container.getChildCount(); i++) {
      View child = container.getChildAt(i);
      if (child == row) continue;
      float childCentre = child.getTop() + child.getHeight() / 2f;
      if (i < from && centre < childCentre) {
        target = i;
        break;
      }
      if (i > from && centre > childCentre) target = i;
    }
    return target;
  }
}
