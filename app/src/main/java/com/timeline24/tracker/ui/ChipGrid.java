package com.timeline24.tracker.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/**
 * A grid of selectable cells built from framework views, used by the colour, glyph, duration and
 * day-boundary pickers.
 *
 * <p>{@link #setSelected(int)} rebuilds only the two cells whose state actually changed, so a
 * 24-cell picker stays cheap enough to update on every tap (and never rebuilds the whole sheet).
 */
public final class ChipGrid extends LinearLayout {

  /** Builds one cell in a given state. */
  public interface Binder {
    View build(Context context, Ds ds, int index, boolean selected);
  }

  private final Context context;
  private final Ds ds;
  private final Binder binder;
  private final int columns;
  private final int count;
  private final LinearLayout[] rows;
  private int selected;

  public ChipGrid(Context context, Ds ds, int columns, int count, int selected, Binder binder) {
    super(context);
    this.context = context;
    this.ds = ds;
    this.columns = Math.max(1, columns);
    this.count = Math.max(0, count);
    this.binder = binder;
    this.selected = selected < 0 ? -1 : Math.min(Math.max(0, this.count - 1), selected);
    setOrientation(VERTICAL);

    int rowCount = (this.count + this.columns - 1) / this.columns;
    rows = new LinearLayout[rowCount];
    for (int row = 0; row < rowCount; row++) {
      LinearLayout layout = new LinearLayout(context);
      layout.setOrientation(HORIZONTAL);
      addView(layout, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.WRAP_CONTENT));
      rows[row] = layout;
      for (int column = 0; column < columns; column++) {
        int index = row * columns + column;
        View cell;
        if (index < this.count) {
          cell = binder.build(context, ds, index, index == this.selected);
        } else {
          cell = new View(context);
          cell.setVisibility(View.INVISIBLE);
          cell.setFocusable(false);
        }
        layout.addView(cell, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
      }
    }
  }

  /**
   * Moves the selection. Pass {@code -1} to clear it — pickers whose current value is not one of
   * the offered options must not pretend a chip is chosen.
   */
  public void setSelected(int index) {
    if (index >= count || index == selected) return;
    if (selected >= 0) rebuild(selected, false);
    if (index >= 0) rebuild(index, true);
    selected = index;
  }

  public void clearSelection() {
    setSelected(-1);
  }

  /** The live view for a cell, so hosts can attach listeners after construction. */
  public View cellAt(int index) {
    if (index < 0 || index >= count) return null;
    int row = index / columns;
    int column = index % columns;
    if (row >= rows.length || rows[row] == null) return null;
    return rows[row].getChildAt(column);
  }

  public int getSelected() {
    return selected;
  }

  /** Rebuilds every cell without changing the selection (used after a colour change). */
  public void refresh() {
    for (int index = 0; index < count; index++) {
      rebuild(index, index == selected);
    }
  }

  private void rebuild(int index, boolean isSelected) {
    int row = index / columns;
    int column = index % columns;
    if (row >= rows.length || rows[row] == null) return;
    LinearLayout layout = rows[row];
    View cell = binder.build(context, ds, index, isSelected);
    if (column < layout.getChildCount()) {
      layout.removeViewAt(column);
      layout.addView(cell, column, new LinearLayout.LayoutParams(0,
          ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }
  }
}
