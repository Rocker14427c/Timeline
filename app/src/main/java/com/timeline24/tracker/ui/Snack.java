package com.timeline24.tracker.ui;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.R;

/**
 * A snackbar with an optional action (used for Undo after destructive edits).
 *
 * <p>Anchored above the bottom navigation, animates in over 220ms, auto-dismisses after 3.5s
 * (5s with an action) and collapses instantly when animations are disabled. Only one snack is
 * on screen at a time: showing another replaces the current one.
 */
public final class Snack {

  public interface Action {
    void run();
  }

  private static View current;

  private Snack() {}

  public static void show(Activity activity, CharSequence message) {
    show(activity, message, null, null, 3500L);
  }

  public static void show(Activity activity, CharSequence message, CharSequence actionLabel,
      Action action) {
    show(activity, message, actionLabel, action, actionLabel == null ? 3500L : 5000L);
  }

  public static void show(Activity activity, final CharSequence message, CharSequence actionLabel,
      final Action action, long durationMs) {
    if (activity == null || activity.isFinishing()) return;
    ViewGroup host = (ViewGroup) activity.findViewById(android.R.id.content);
    if (host == null) return;
    dismissNow();

    final Ds ds = Ds.of(activity);
    LinearLayout bar = new LinearLayout(activity);
    bar.setOrientation(LinearLayout.HORIZONTAL);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setPaddingRelative(ds.dp(Ds.S4), ds.dp(Ds.S3), ds.dp(Ds.S3), ds.dp(Ds.S3));
    GradientDrawable background = new GradientDrawable();
    background.setColor(ds.raised);
    background.setCornerRadius(ds.dp(Ds.RADIUS_BUTTON));
    background.setStroke(Math.max(1, ds.dp(1)), ds.outline);
    bar.setBackground(background);
    bar.setElevation(ds.dp(6));

    TextView text = ds.text(activity, message, Ds.TEXT_BODY_SMALL, ds.textPrimary, false);
    bar.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

    if (actionLabel != null) {
      TextView actionView = ds.text(activity, actionLabel, Ds.TEXT_BODY_SMALL, ds.accent, true);
      actionView.setPaddingRelative(ds.dp(Ds.S3), ds.dp(Ds.S3), ds.dp(Ds.S3), ds.dp(Ds.S3));
      actionView.setBackground(ds.touchBorderless());
      actionView.setContentDescription(actionLabel);
      actionView.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          dismissNow();
          if (action != null) action.run();
        }
      });
      bar.addView(actionView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
          ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    params.gravity = Gravity.BOTTOM;
    int margin = ds.dp(Ds.S4);
    params.leftMargin = margin;
    params.rightMargin = margin;
    // The host is the window's content view, which under edge to edge reaches the bottom of the
    // display, so the bar has to clear the navigation bar itself and then the tab bar above it. A
    // fixed 76dp only happened to work with a gesture bar: with three buttons the snack sat under
    // the nav bar, where the system owns the touch, and its Undo action could not be tapped.
    params.bottomMargin = ThemeManager.navigationInset(activity) + ds.dp(64 + 12);
    bar.setLayoutParams(params);
    bar.setContentDescription(message);

    host.addView(bar);
    current = bar;

    if (Ds.animationsOff(activity)) {
      bar.setAlpha(1f);
      bar.setTranslationY(0f);
    } else {
      bar.setAlpha(0f);
      bar.setTranslationY(ds.dp(16));
      bar.animate().alpha(1f).translationY(0f).setDuration(220L).start();
    }

    bar.postDelayed(new Runnable() {
      @Override
      public void run() {
        dismissAnimated(bar, ds);
      }
    }, Math.max(1500L, durationMs));
  }

  private static void dismissNow() {
    if (current == null) return;
    View view = current;
    current = null;
    ViewGroup parent = (ViewGroup) view.getParent();
    if (parent != null) parent.removeView(view);
  }

  private static void dismissAnimated(final View bar, Ds ds) {
    if (current != bar) return;
    current = null;
    if (Ds.animationsOff(bar.getContext())) {
      ViewGroup parent = (ViewGroup) bar.getParent();
      if (parent != null) parent.removeView(bar);
      return;
    }
    bar.animate().alpha(0f).translationY(ds.dp(12)).setDuration(180L)
        .withEndAction(new Runnable() {
          @Override
          public void run() {
            ViewGroup parent = (ViewGroup) bar.getParent();
            if (parent != null) parent.removeView(bar);
          }
        }).start();
  }

  /** Convenience for the common "operation rejected" case: show the engine's own wording. */
  public static void showOperation(Activity activity, com.timeline24.tracker.core.RoutineEngine.Operation operation) {
    if (operation == null) return;
    show(activity, operation.message, null, null, operation.ok ? 3000L : 5000L);
  }
}
