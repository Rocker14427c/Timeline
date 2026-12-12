package com.timeline24.tracker.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.timeline24.tracker.R;

/**
 * A bottom sheet built from framework views (AndroidX/Material cannot be resolved in this
 * offline build, so the look is reproduced exactly: bottom-anchored, top-rounded surface,
 * grab handle, title row with a close affordance, scrollable body capped at 72% of the screen,
 * and an action row).
 *
 * <p>{@code SOFT_INPUT_ADJUST_RESIZE} keeps editors usable when the keyboard opens.
 */
public final class Sheet {

  /** Deferred action so callers do not need lambdas (the d8 build avoids them). */
  public interface Action {
    void run();
  }

  private Sheet() {}

  /**
   * The sheets that are open, innermost last. A dialog is its own window, so its view tree is not a
   * child of the activity's: anything that needs the tree the user is actually looking at has to
   * start here. This is what lets the on-device layout audit cover a picker or a form sheet instead
   * of silently auditing the screen behind the dim.
   */
  private static final java.util.ArrayDeque<Dialog> OPEN = new java.util.ArrayDeque<Dialog>();

  /**
   * The topmost open sheet's decor view, or null when no sheet is open. Stale entries are dropped on
   * the way through, so a sheet dismissed by a path that missed the listener cannot wedge this.
   */
  static View topDecor() {
    while (!OPEN.isEmpty()) {
      Dialog dialog = OPEN.peekLast();
      Window window = dialog == null ? null : dialog.getWindow();
      View decor = window == null ? null : window.getDecorView();
      if (decor != null && decor.isAttachedToWindow() && dialog.isShowing()) return decor;
      OPEN.pollLast();
    }
    return null;
  }

  public static Dialog show(Activity activity, CharSequence title, View content) {
    return build(activity, title, content, null, null, null, null);
  }

  public static Dialog show(Activity activity, CharSequence title, View content,
      CharSequence positiveLabel, Action positive) {
    return build(activity, title, content, positiveLabel, positive, null, null);
  }

  public static Dialog show(Activity activity, CharSequence title, View content,
      CharSequence positiveLabel, final Action positive, CharSequence negativeLabel,
      final Action negative) {
    return build(activity, title, content, positiveLabel, positive, negativeLabel, negative);
  }

  private static Dialog build(Activity activity, CharSequence title, View content,
      CharSequence positiveLabel, final Action positive, CharSequence negativeLabel,
      final Action negative) {
    final Ds ds = Ds.of(activity);
    final Dialog dialog = new Dialog(activity, ThemeManager.sheetTheme(activity));

    LinearLayout root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackground(sheetSurface(ds));
    // The sheet is anchored to the bottom of an edge-to-edge window, so without clearance its last
    // row sits where the system owns the touch: the action buttons land under the navigation bar.
    // The surface still runs to the display edge, which is what a bottom sheet should look like,
    // while everything tappable stays above the bar. This is the activity's answer, used to size the
    // body before the sheet exists; once the dialog is shown it is replaced by the dialog's own
    // inset, because a dialog window is not necessarily laid out like the window that opened it.
    final int navInset = ThemeManager.navigationInset(activity);
    final LinearLayout sheetRoot = root;
    root.setPadding(0, 0, 0, navInset);

    final boolean hasActions = positiveLabel != null || negativeLabel != null;

    // Grab handle.
    View handle = new View(activity);
    handle.setBackground(ds.pill(ds.outline));
    LinearLayout.LayoutParams handleLayout = new LinearLayout.LayoutParams(ds.dp(36), ds.dp(4));
    handleLayout.gravity = Gravity.CENTER_HORIZONTAL;
    handleLayout.topMargin = ds.dp(Ds.S2);
    handleLayout.bottomMargin = ds.dp(Ds.S2);
    root.addView(handle, handleLayout);

    // Title row with a close button.
    LinearLayout header = new LinearLayout(activity);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setPaddingRelative(ds.dp(Ds.S5), 0, ds.dp(Ds.S3), 0);
    TextView titleView = ds.title(activity, title);
    header.addView(titleView, new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    ImageView close = new ImageView(activity);
    close.setImageResource(R.drawable.ic_close);
    close.setImageTintList(android.content.res.ColorStateList.valueOf(ds.textSecondary));
    close.setContentDescription(activity.getString(R.string.cd_close_sheet));
    close.setBackground(ds.touchBorderless());
    close.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    int pad = ds.dp(Ds.S3);
    close.setPadding(pad, pad, pad, pad);
    close.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        dialog.dismiss();
      }
    });
    header.addView(close, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));
    root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));

    // Body: scrollable, height-capped so long forms stay reachable. The cap used to be a flat 0.72
    // of the display, which ignored the sheet's own chrome: at 568dp tall with the font scale at 2.0
    // the handle, a two-line title, the action row and the navigation bar together exceed the 0.28
    // that was left over, and the whole sheet ran off the display. Chrome is measured with the same
    // font scale the text is drawn at, and the body takes whatever is actually left.
    int displayHeight = activity.getResources().getDisplayMetrics().heightPixels;
    float fontScale = activity.getResources().getConfiguration().fontScale;
    if (fontScale < 1f) fontScale = 1f;
    int chrome = (int) (ds.dp(56) * fontScale) + ds.dp(Ds.S2) * 2 + navInset
        + (hasActions ? (int) (ds.dp(52) * fontScale) + ds.dp(Ds.S2) : 0);
    int maxBody = Math.min((int) (displayHeight * 0.72f),
        displayHeight - chrome - ds.dp(Ds.S4));
    if (maxBody < ds.dp(120)) maxBody = ds.dp(120);
    MaxHeightScroll scroll = new MaxHeightScroll(activity, maxBody);
    scroll.setFillViewport(false);
    scroll.setVerticalScrollBarEnabled(false);
    FrameLayout bodyHost = new FrameLayout(activity);
    bodyHost.setPaddingRelative(ds.dp(Ds.S5), ds.dp(Ds.S3), ds.dp(Ds.S5), ds.dp(Ds.S3));
    if (content != null) {
      bodyHost.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.WRAP_CONTENT));
    }
    scroll.addView(bodyHost, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));
    root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));

    // Action row.
    if (positiveLabel != null || negativeLabel != null) {
      LinearLayout actions = new LinearLayout(activity);
      actions.setOrientation(LinearLayout.HORIZONTAL);
      actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
      actions.setPaddingRelative(ds.dp(Ds.S5), ds.dp(Ds.S2), ds.dp(Ds.S5), ds.dp(Ds.S5));
      if (negativeLabel != null) {
        TextView negativeView = Widgets.textButton(activity, ds, negativeLabel);
        negativeView.setOnClickListener(new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            dialog.dismiss();
            if (negative != null) negative.run();
          }
        });
        actions.addView(negativeView, rowParams(ds));
      }
      if (positiveLabel != null) {
        TextView positiveView = Widgets.filledButton(activity, ds, positiveLabel);
        positiveView.setOnClickListener(new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            if (positive != null) {
              positive.run();
            } else {
              dialog.dismiss();
            }
          }
        });
        actions.addView(positiveView, rowParams(ds));
      }
      root.addView(actions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    dialog.setContentView(root);
    Window window = dialog.getWindow();
    if (window != null) {
      window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      window.setGravity(Gravity.BOTTOM);
      window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
      window.setDimAmount(0.55f);
      window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }
    dialog.setCanceledOnTouchOutside(true);
    dialog.show();
    final Dialog opened = dialog;
    OPEN.addLast(dialog);
    dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
      @Override
      public void onDismiss(DialogInterface source) {
        OPEN.remove(opened);
      }
    });
    final Window shown = dialog.getWindow();
    if (shown != null) {
      // After the first layout, so the dialog reports the insets it actually has. Guessing from the
      // activity would leave the buttons either under the bar or a bar's height short of it.
      sheetRoot.post(new Runnable() {
        @Override
        public void run() {
          int own = ThemeManager.navigationInsetOf(shown);
          if (own != sheetRoot.getPaddingBottom()) {
            sheetRoot.setPadding(sheetRoot.getPaddingLeft(), sheetRoot.getPaddingTop(),
                sheetRoot.getPaddingRight(), own);
          }
        }
      });
    }
    return dialog;
  }

  private static LinearLayout.LayoutParams rowParams(Ds ds) {
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    params.leftMargin = ds.dp(Ds.S2);
    return params;
  }

  private static GradientDrawable sheetSurface(Ds ds) {
    GradientDrawable drawable = new GradientDrawable();
    drawable.setColor(ds.card);
    float radius = ds.dp(Ds.RADIUS_SHEET);
    drawable.setCornerRadii(new float[] { radius, radius, radius, radius, 0f, 0f, 0f, 0f });
    return drawable;
  }

  /** ScrollView that stops growing past {@code maxHeight} instead of pushing the sheet off-screen. */
  private static final class MaxHeightScroll extends ScrollView {
    private final int maxHeight;

    MaxHeightScroll(Context context, int maxHeight) {
      super(context);
      this.maxHeight = maxHeight;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
      super.onMeasure(widthSpec, heightSpec);
      if (getMeasuredHeight() > maxHeight) {
        setMeasuredDimension(getMeasuredWidth(), maxHeight);
      }
    }
  }
}
