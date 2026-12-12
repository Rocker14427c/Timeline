package com.timeline24.tracker.ui;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.timeline24.tracker.BuildConfig;
import com.timeline24.tracker.R;

import java.util.ArrayList;
import java.util.List;

/**
 * An on-device layout audit: the same four rules {@code tools/ui-gate.py} runs against a hierarchy
 * dump in CI, applied to the live view tree of whatever screen is showing.
 *
 * <p>Reached by a long press on the About row in Settings. It exists because "does this screen fit?"
 * cannot be answered from the source, and a report from a real device in a real configuration -
 * including the font scale, the display size and the bars that device actually has - is worth more
 * than any emulator this project can reach. It needs no permission and no network: everything it
 * reports is read from views already on screen, and it is shown in a sheet the user can read.
 *
 * <p>The rules:
 * <ul>
 *   <li>off-screen - a clickable view whose rectangle leaves the display,</li>
 *   <li>under a system bar - a clickable view inside the status or navigation bar inset. A view
 *       spanning the whole display is a backdrop rather than a control and is skipped, exactly as
 *       the CI gate skips it,</li>
 *   <li>small target - a clickable view under 48dp in either dimension. Scroll containers are
 *       skipped: their own size is not a tap target,</li>
 *   <li>empty - a clickable view with no area at all.</li>
 * </ul>
 */
public final class LayoutCheck {

  private static final int MIN_TOUCH_DP = 48;
  private static final int MAX_REPORTED = 24;

  private LayoutCheck() {
  }

  /** Audits the current screen and shows what it found. */
  public static void show(Activity activity) {
    View decor = activity.getWindow().getDecorView();
    int top = 0;
    int bottom = 0;
    try {
      android.view.WindowInsets insets = decor.getRootWindowInsets();
      if (insets != null) {
        top = insets.getSystemWindowInsetTop();
        bottom = insets.getSystemWindowInsetBottom();
      }
    } catch (Throwable ignored) {
      // Without insets the bar rule is skipped and the report says so.
    }
    android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
    float density = metrics.density <= 0f ? 1f : metrics.density;
    float fontScale = activity.getResources().getConfiguration().fontScale;

    List<String> findings = new ArrayList<String>();
    int[] checked = new int[1];
    walk(decor, decor.getWidth(), decor.getHeight(), top, bottom, density, findings, checked);

    StringBuilder text = new StringBuilder();
    text.append(activity.getString(R.string.layout_check_header,
        BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
    text.append('\n');
    text.append(activity.getString(R.string.layout_check_display, metrics.widthPixels,
        metrics.heightPixels, metrics.densityDpi, fontScale));
    text.append('\n');
    if (top <= 0 && bottom <= 0) {
      text.append(activity.getString(R.string.layout_check_no_bars));
      text.append('\n');
    } else {
      text.append(activity.getString(R.string.layout_check_bars, top, bottom));
      text.append('\n');
    }
    text.append(activity.getString(R.string.layout_check_summary, checked[0], findings.size()));
    if (findings.isEmpty()) {
      text.append('\n').append(activity.getString(R.string.layout_check_clean));
    } else {
      int shown = 0;
      for (String finding : findings) {
        if (shown++ >= MAX_REPORTED) {
          text.append('\n').append(activity.getString(R.string.layout_check_more,
              findings.size() - MAX_REPORTED));
          break;
        }
        text.append('\n').append(finding);
      }
    }

    TextView body = new TextView(activity);
    Ds ds = Ds.of(activity);
    body.setText(text.toString());
    body.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
    body.setTextColor(ds.textSecondary);
    body.setTextIsSelectable(true);
    int pad = ds.dp(Ds.S2);
    body.setPaddingRelative(pad, pad, pad, pad);
    Sheet.show(activity, activity.getString(R.string.layout_check_title), body,
        activity.getString(R.string.ok), null);
  }

  private static void walk(View view, int width, int height, int barTop, int barBottom,
      float density, List<String> findings, int[] checked) {
    if (view == null || view.getVisibility() != View.VISIBLE) return;
    if (view.isClickable() && view.isShown()) {
      checked[0]++;
      Rect rect = new Rect();
      if (!view.getGlobalVisibleRect(rect)) {
        findings.add(describe(view) + ": not visible on screen");
      } else {
        int[] origin = new int[2];
        view.getLocationOnScreen(origin);
        int left = origin[0];
        int top = origin[1];
        int right = left + view.getWidth();
        int bottom = top + view.getHeight();
        if (right - left <= 0 || bottom - top <= 0) {
          findings.add(describe(view) + ": no area");
        } else {
          if (left < 0 || top < 0 || right > width || bottom > height) {
            findings.add(describe(view) + ": off-screen [" + left + "," + top + "][" + right + ","
                + bottom + "] on a " + width + "x" + height + " display");
          }
          // A view covering the whole display is a backdrop, not a control: the bars have to be
          // drawn over something. What matters is where the controls inside it land.
          boolean backdrop = left <= 0 && top <= 0 && right >= width && bottom >= height;
          if (!backdrop) {
            if (barTop > 0 && top < barTop) {
              findings.add(describe(view) + ": under the status bar (top " + top + " < " + barTop
                  + ")");
            }
            if (barBottom > 0 && bottom > height - barBottom) {
              findings.add(describe(view) + ": under the navigation bar (bottom " + bottom + " > "
                  + (height - barBottom) + ")");
            }
          }
          if (!(view instanceof ScrollView) && !(view instanceof AbsListView)) {
            float widthDp = (right - left) / density;
            float heightDp = (bottom - top) / density;
            if (widthDp < MIN_TOUCH_DP || heightDp < MIN_TOUCH_DP) {
              findings.add(describe(view) + ": " + Math.round(widthDp) + "x" + Math.round(heightDp)
                  + "dp, under the " + MIN_TOUCH_DP + "dp minimum");
            }
          }
        }
      }
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        walk(group.getChildAt(i), width, height, barTop, barBottom, density, findings, checked);
      }
    }
  }

  /** A short, stable name for a view, so a report line says which control it means. */
  private static String describe(View view) {
    String name = view.getClass().getSimpleName();
    if (view instanceof TextView) {
      CharSequence text = ((TextView) view).getText();
      if (text != null && text.length() > 0) {
        String trimmed = text.toString().trim();
        if (trimmed.length() > 28) trimmed = trimmed.substring(0, 28) + "\u2026";
        return name + " \"" + trimmed + "\"";
      }
      CharSequence description = view.getContentDescription();
      if (description != null && description.length() > 0) {
        return name + " \"" + description + "\"";
      }
    }
    return name;
  }
}
