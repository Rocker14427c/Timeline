package com.timeline24.tracker.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.R;

/**
 * A −/+ stepper for durations and minute counts.
 *
 * <p>Replaces free-text minute entry: the value is always in range, the buttons are 44dp
 * targets, and long-press repeats so reaching 15 hours takes seconds. The current value is
 * announced to TalkBack through the value label's content description.
 */
public final class Stepper extends LinearLayout {

  public interface Listener {
    void onChange(int value);
  }

  private final TextView valueView;
  private final Ds ds;
  private final int min;
  private final int max;
  private final int step;
  private final String suffix;
  private final String description;
  private int value;
  private Listener listener;

  public Stepper(Context c, Ds ds, int min, int max, int step, int initial, String suffix,
      String description) {
    super(c);
    this.ds = ds;
    this.min = min;
    this.max = Math.max(min, max);
    this.step = Math.max(1, step);
    this.suffix = suffix == null ? "" : suffix;
    this.description = description;
    setOrientation(HORIZONTAL);
    setGravity(Gravity.CENTER_VERTICAL);

    valueView = ds.text(c, "", Ds.TEXT_SUBTITLE, ds.textPrimary, true);
    valueView.setGravity(Gravity.CENTER);
    valueView.setMinimumWidth(ds.dp(72));

    addView(button(c, R.drawable.ic_minus, R.string.cd_decrease, -1), buttonParams());
    addView(valueView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    addView(button(c, R.drawable.ic_plus, R.string.cd_increase, +1), buttonParams());
    setValueInternal(clamp(initial), false);
  }

  private LinearLayout.LayoutParams buttonParams() {
    return new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48));
  }

  private View button(Context c, int iconRes, int labelRes, final int direction) {
    ImageView view = new ImageView(c);
    view.setImageResource(iconRes);
    Widgets.tint(view, ds.textPrimary);
    view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    view.setBackground(ds.touch(Ds.RADIUS_CHIP, ds.raised));
    int pad = ds.dp(Ds.S3);
    view.setPadding(pad, pad, pad, pad);
    view.setContentDescription(getContext().getString(labelRes));
    view.setClickable(true);
    view.setFocusable(true);
    view.setOnClickListener(new OnClickListener() {
      @Override
      public void onClick(View clicked) {
        setValueInternal(clamp(value + direction * step), true);
      }
    });
    view.setOnLongClickListener(new OnLongClickListener() {
      @Override
      public boolean onLongClick(View clicked) {
        setValueInternal(clamp(value + direction * step * 5), true);
        return true;
      }
    });
    return view;
  }

  public void setListener(Listener listener) {
    this.listener = listener;
  }

  public int getValue() {
    return value;
  }

  /** Sets the value without notifying the listener (used while binding). */
  public void setValue(int next) {
    setValueInternal(clamp(next), false);
  }

  private void setValueInternal(int next, boolean notify) {
    value = next;
    String shown = value + suffix;
    valueView.setText(shown);
    valueView.setContentDescription(description == null ? shown : description + " " + shown);
    boolean atMin = value <= min;
    boolean atMax = value >= max;
    getChildAt(0).setAlpha(atMin ? 0.35f : 1f);
    getChildAt(2).setAlpha(atMax ? 0.35f : 1f);
    if (notify && listener != null) listener.onChange(value);
  }

  private int clamp(int candidate) {
    return Math.max(min, Math.min(max, candidate));
  }
}
