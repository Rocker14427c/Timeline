package com.timeline24.tracker.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * The 7-day planned-vs-actual chart. Planned minutes are drawn as a hollow outline and actual
 * minutes as a filled bar, so a day that fell short is obvious at a glance. Days without a
 * record draw nothing at all — the chart never invents data.
 */
public final class BarChartView extends View {

  private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint baseline = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF bar = new RectF();
  private final Rect text = new Rect();

  private int[] planned = new int[0];
  private int[] actual = new int[0];
  private boolean[] present = new boolean[0];
  private String[] labels = new String[0];
  private int plannedColor = 0xFF9AA8BC;
  private int actualColor = 0xFFF5B942;
  private int labelColor = 0xFF65738A;
  private int lineColor = 0xFF2C3849;
  private float radiusPx;
  private float labelPx;

  public BarChartView(Context context) {
    this(context, null);
  }

  public BarChartView(Context context, AttributeSet attributes) {
    super(context, attributes);
    float density = getResources().getDisplayMetrics().density;
    stroke.setStyle(Paint.Style.STROKE);
    stroke.setStrokeWidth(1.6f * density);
    radiusPx = 4f * density;
    labelPx = 11f * getResources().getDisplayMetrics().scaledDensity;
    label.setTextSize(labelPx);
    label.setTextAlign(Paint.Align.CENTER);
    baseline.setStrokeWidth(density);
  }

  public void setColors(int plannedStroke, int actualFill, int labelText, int line) {
    plannedColor = plannedStroke;
    actualColor = actualFill;
    labelColor = labelText;
    lineColor = line;
    invalidate();
  }

  /**
   * @param hasRecord marks days the engine actually retained; false draws no bars for that day.
   */
  public void setData(int[] plannedMinutes, int[] actualMinutes, boolean[] hasRecord,
      String[] axisLabels) {
    planned = plannedMinutes == null ? new int[0] : plannedMinutes;
    actual = actualMinutes == null ? new int[0] : actualMinutes;
    present = hasRecord == null ? new boolean[0] : hasRecord;
    labels = axisLabels == null ? new String[0] : axisLabels;
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    int width = getWidth();
    int height = getHeight();
    float bottomPadding = labelPx + 6f * getResources().getDisplayMetrics().density;
    float floor = height - bottomPadding;
    int count = Math.min(Math.min(planned.length, actual.length), Math.max(present.length, 1));
    if (count <= 0) return;

    int max = 60;
    for (int i = 0; i < count; i++) {
      if (i < present.length && !present[i]) continue;
      max = Math.max(max, Math.max(planned[i], actual[i]));
    }

    baseline.setColor(lineColor);
    canvas.drawLine(0f, floor, width, floor, baseline);

    float slot = width / (float) count;
    float barWidth = Math.min(slot * 0.30f, 22f * getResources().getDisplayMetrics().density);
    for (int i = 0; i < count; i++) {
      float centre = slot * (i + 0.5f);
      boolean has = i >= present.length || present[i];
      if (has) {
        float plannedHeight = (float) planned[i] / max * (floor - 4f);
        stroke.setColor(plannedColor);
        bar.set(centre - barWidth - 2f, floor - plannedHeight, centre - 2f, floor);
        canvas.drawRoundRect(bar, radiusPx, radiusPx, stroke);

        float actualHeight = (float) actual[i] / max * (floor - 4f);
        fill.setColor(actualColor);
        bar.set(centre + 2f, floor - actualHeight, centre + 2f + barWidth, floor);
        canvas.drawRoundRect(bar, radiusPx, radiusPx, fill);
      }
      if (i < labels.length && labels[i] != null) {
        label.setColor(labelColor);
        label.getTextBounds(labels[i], 0, labels[i].length(), text);
        canvas.drawText(labels[i], centre, floor + labelPx + 2f, label);
      }
    }
  }
}
