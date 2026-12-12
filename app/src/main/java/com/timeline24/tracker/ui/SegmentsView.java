package com.timeline24.tracker.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Split-task part indicator: one rounded segment per part. Completed parts are solid, the
 * running part fills left-to-right with its own progress, and upcoming parts stay on the track
 * colour. This replaces the v1.4 ASCII segment strings with a real, localizable view.
 */
public final class SegmentsView extends View {

  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF segment = new RectF();

  private int count = 1;
  private int current;
  private float fraction;
  private int activeColor = 0xFFF5B942;
  private int doneColor = 0xFFF5B942;
  private int trackColor = 0xFF26313F;
  private float radiusPx;
  private float gapPx;

  public SegmentsView(Context context) {
    this(context, null);
  }

  public SegmentsView(Context context, AttributeSet attributes) {
    super(context, attributes);
    float density = getResources().getDisplayMetrics().density;
    radiusPx = 2.5f * density;
    gapPx = 3f * density;
  }

  public void setColors(int active, int done, int track) {
    activeColor = active;
    doneColor = done;
    trackColor = track;
    invalidate();
  }

  /**
   * @param parts total part count
   * @param running index of the running part, or {@code parts} when every part is complete
   * @param progress fill of the running part, 0..1
   */
  public void setParts(int parts, int running, float progress) {
    count = Math.max(1, parts);
    current = Math.max(0, Math.min(count, running));
    fraction = Math.max(0f, Math.min(1f, progress));
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    int height = getHeight();
    if (height <= 0) return;
    float total = getWidth() - gapPx * (count - 1);
    float width = Math.max(2f, total / count);
    float top = 0f;
    float bottom = height;
    for (int i = 0; i < count; i++) {
      float left = i * (width + gapPx);
      float right = left + width;
      if (i < current) {
        paint.setColor(doneColor);
        segment.set(left, top, right, bottom);
        canvas.drawRoundRect(segment, radiusPx, radiusPx, paint);
      } else if (i == current && current < count) {
        paint.setColor(trackColor);
        segment.set(left, top, right, bottom);
        canvas.drawRoundRect(segment, radiusPx, radiusPx, paint);
        if (fraction > 0f) {
          int saved = canvas.save();
          canvas.clipRect(left, top, left + width * fraction, bottom);
          paint.setColor(activeColor);
          canvas.drawRoundRect(segment, radiusPx, radiusPx, paint);
          canvas.restoreToCount(saved);
        }
      } else {
        paint.setColor(trackColor);
        segment.set(left, top, right, bottom);
        canvas.drawRoundRect(segment, radiusPx, radiusPx, paint);
      }
    }
  }
}
