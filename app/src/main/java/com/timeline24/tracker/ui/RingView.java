package com.timeline24.tracker.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * A day-progress ring: a tonal track plus a coloured arc, animated over 280ms with a
 * decelerate curve. Centre content is overlaid by the parent so text stays crisp and
 * localizable.
 *
 * <p>Animation duration goes to zero when the system animator scale is off, honouring
 * reduced-motion settings.
 */
public final class RingView extends View {

  private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF bounds = new RectF();

  private int target;
  private int shown;
  private float strokePx;
  private ValueAnimator animator;

  public RingView(Context context) {
    this(context, null);
  }

  public RingView(Context context, AttributeSet attributes) {
    super(context, attributes);
    track.setStyle(Paint.Style.STROKE);
    arc.setStyle(Paint.Style.STROKE);
    arc.setStrokeCap(Paint.Cap.ROUND);
    strokePx = 11f * getResources().getDisplayMetrics().density;
    track.setStrokeWidth(strokePx);
    arc.setStrokeWidth(strokePx);
    track.setColor(0xFF26313F);
    arc.setColor(0xFFF5B942);
  }

  public void setColors(int trackColor, int arcColor) {
    track.setColor(trackColor);
    arc.setColor(arcColor);
    invalidate();
  }

  public void setStrokeDp(float dp) {
    strokePx = dp * getResources().getDisplayMetrics().density;
    track.setStrokeWidth(strokePx);
    arc.setStrokeWidth(strokePx);
    invalidate();
  }

  /** Progress in 1/1000 units. */
  public void setProgress(int permille) {
    int clamped = Math.max(0, Math.min(1000, permille));
    if (clamped == target) return;
    target = clamped;
    if (animator != null) animator.cancel();
    long duration = Ds.animationsOff(getContext()) ? 0L : 280L;
    if (duration == 0L) {
      shown = clamped;
      invalidate();
      return;
    }
    animator = ValueAnimator.ofInt(shown, clamped);
    animator.setDuration(duration);
    animator.setInterpolator(new DecelerateInterpolator());
    animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
      @Override
      public void onAnimationUpdate(ValueAnimator value) {
        shown = ((Integer) value.getAnimatedValue()).intValue();
        invalidate();
      }
    });
    animator.start();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    float inset = strokePx / 2f + 1f;
    bounds.set(inset, inset, getWidth() - inset, getHeight() - inset);
    canvas.drawArc(bounds, 0f, 360f, false, track);
    if (shown > 0) {
      canvas.drawArc(bounds, -90f, 360f * shown / 1000f, false, arc);
    }
  }

  @Override
  protected void onDetachedFromWindow() {
    if (animator != null) animator.cancel();
    super.onDetachedFromWindow();
  }
}
