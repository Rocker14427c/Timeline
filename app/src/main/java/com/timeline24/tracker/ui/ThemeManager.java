package com.timeline24.tracker.ui;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import com.timeline24.tracker.R;

/**
 * Resolves the user's theme choice (System / Dark / Light / AMOLED) to a concrete theme
 * resource and puts the window into edge-to-edge mode.
 *
 * <p>"System" is resolved here rather than through resource qualifiers so an explicit user
 * choice always wins over the device setting, and so a theme change needs only
 * {@link Activity#recreate()} — no configuration override, no AndroidX dependency.
 */
public final class ThemeManager {

  private ThemeManager() {}

  public static int themeRes(Context c) {
    switch (Prefs.theme(c)) {
      case Prefs.THEME_LIGHT:
        return R.style.AppTheme_Light;
      case Prefs.THEME_AMOLED:
        return R.style.AppTheme_Amoled;
      case Prefs.THEME_SYSTEM:
        return Prefs.isLight(c) ? R.style.AppTheme_Light : R.style.AppTheme;
      case Prefs.THEME_DARK:
      default:
        return R.style.AppTheme;
    }
  }

  /** Must run before {@code super.onCreate} inflates anything. */
  public static void apply(Activity activity) {
    activity.setTheme(themeRes(activity));
  }

  /** Bottom sheets need a dialog theme whose parent matches the current light/dark choice. */
  public static int sheetTheme(Context c) {
    return Prefs.isLight(c) ? R.style.SheetDialog_Light : R.style.SheetDialog;
  }

  /**
   * Transparent system bars with correctly tinted icons. Content insets are applied by the
   * caller through {@link #applyInsets(View, Ds)} so nothing hides behind a bar.
   */
  public static void edgeToEdge(Activity activity) {
    Window window = activity.getWindow();
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
    window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
    window.setStatusBarColor(0);
    window.setNavigationBarColor(0);
    int visibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
    if (Prefs.isLight(activity)) {
      visibility |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
      if (Build.VERSION.SDK_INT >= 26) visibility |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    }
    window.getDecorView().setSystemUiVisibility(visibility);
  }

  /**
   * Pads {@code view} for the status bar (top) and navigation bar (bottom) while keeping the
   * background painted edge to edge.
   */
  public static void applyInsets(View view, final Ds ds) {
    view.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
      @Override
      public android.view.WindowInsets onApplyWindowInsets(View target,
          android.view.WindowInsets insets) {
        int top = insets.getSystemWindowInsetTop();
        int bottom = insets.getSystemWindowInsetBottom();
        int left = insets.getSystemWindowInsetLeft();
        int right = insets.getSystemWindowInsetRight();
        target.setPadding(left, top, right, bottom);
        return insets;
      }
    });
    view.requestApplyInsets();
  }
}
