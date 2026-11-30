package com.timeline24.tracker.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * A 24-hour donut: one arc per tracked task, starting at 12 o'clock and running clockwise in
 * schedule order. Any untracked remainder is drawn in the track colour so the ring always reads
 * as a full day rather than inventing time that was not tracked.
 */
public final class DonutView extends View {

  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF bounds = new RectF();

  private int[] colors = new int[0];
  private float[] fractions = new float[0];
  private int trackColor = 0xFF26313F;
  private int holeColor = 0xFF1B2431;
  private float strokePx;

  public DonutView(Context context) {
    this(context, null);
  }

  public DonutView(Context context, AttributeSet attributes) {
    super(context, attributes);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.BUTT);
    strokePx = 26f * getResources().getDisplayMetrics().density;
    paint.setStrokeWidth(strokePx);
    hole.setStyle(Paint.Style.FILL);
  }

  /** @param fractions share of the day (0..1) per entry; values are clamped and summed. */
  public void setData(int[] segmentColors, float[] segmentFractions) {
    colors = segmentColors == null ? new int[0] : segmentColors;
    fractions = segmentFractions == null ? new float[0] : segmentFractions;
    invalidate();
  }

  public void setColors(int track, int holeFill) {
    trackColor = track;
    holeColor = holeFill;
    invalidate();
  }

  public void setStrokeDp(float dp) {
    strokePx = dp * getResources().getDisplayMetrics().density;
    paint.setStrokeWidth(strokePx);
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    float inset = strokePx / 2f + 1f;
    bounds.set(inset, inset, getWidth() - inset, getHeight() - inset);
    paint.setColor(trackColor);
    canvas.drawArc(bounds, 0f, 360f, false, paint);
    float angle = -90f;
    int count = Math.min(colors.length, fractions.length);
    for (int i = 0; i < count; i++) {
      float sweep = Math.max(0f, Math.min(1f, fractions[i])) * 360f;
      if (sweep <= 0.05f) continue;
      paint.setColor(colors[i]);
      canvas.drawArc(bounds, angle + 0.6f, Math.max(0f, sweep - 1.2f), false, paint);
      angle += sweep;
    }
    hole.setColor(holeColor);
    canvas.drawCircle(getWidth() / 2f, getHeight() / 2f,
        Math.max(0f, Math.min(getWidth(), getHeight()) / 2f - strokePx - 1f), hole);
  }
}
