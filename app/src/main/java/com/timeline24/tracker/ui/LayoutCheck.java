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

  /**
   * Writes the live view tree to the app's own external files directory as a hierarchy dump in the
   * schema {@code uiautomator dump} produces, so the same rules can be run over it.
   *
   * <p>{@code uiautomator dump} waits for the window to go idle and refuses to write until it does,
   * which never happens on a screen with a countdown that repaints once a second - Today, and the
   * first-run tour above it. Those are exactly the screens that most need checking, so the app writes
   * its own tree instead: same coordinates the user is looking at, no idle window required.
   *
   * <p>No permission is involved: {@code getExternalFilesDir} is the app's own directory. It is
   * reached by an undocumented intent extra, and it writes nothing unless that extra is present.
   *
   * @return the absolute path written, or null when there is nowhere to write.
   */
  public static String dumpHierarchy(Activity activity) {
    java.io.File directory = activity.getExternalFilesDir(null);
    if (directory == null) return null;
    java.io.File out = new java.io.File(directory, "hierarchy.xml");
    StringBuilder xml = new StringBuilder();
    xml.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n");
    xml.append("<hierarchy rotation=\"0\">\n");
    // A sheet is its own window and its tree is not under the activity's, so an open sheet has to be
    // dumped in preference to the screen behind it - that screen is dimmed and unreachable while the
    // sheet is up, and the sheet is what the user is looking at.
    View root = Sheet.topDecor();
    if (root == null) {
      root = activity.getWindow().getDecorView();
    }
    if (root == null) return null;
    appendView(xml, root, 1, null, false, false);
    xml.append("</hierarchy>\n");
    java.io.Writer writer = null;
    try {
      writer = new java.io.OutputStreamWriter(new java.io.FileOutputStream(out), "UTF-8");
      writer.write(xml.toString());
      writer.flush();
      return out.getAbsolutePath();
    } catch (Throwable failure) {
      return null;
    } finally {
      if (writer != null) {
        try {
          writer.close();
        } catch (Throwable ignored) {
          // Nothing useful left to do.
        }
      }
    }
  }

  /**
   * Appends one view and its subtree, skipping anything an ancestor clips away.
   *
   * <p>Android clips children to their parent's bounds, so a list a scroll view has laid out below
   * its viewport is not on the screen: it is measured, positioned, and invisible. Reporting it as
   * though it were visible made the gate's outside-display rule fire 400 times over four
   * configurations - every row of every long list, all of them reachable by scrolling and none of
   * them actually off the display. {@code clip} is the rectangle the parent is visible through, in
   * screen coordinates, or null for the root.
   */
  private static void appendView(StringBuilder out, View view, int depth, Rect clip,
      boolean insideVScroll, boolean insideHScroll) {
    if (view == null || view.getVisibility() != View.VISIBLE) return;
    int[] origin = new int[2];
    view.getLocationOnScreen(origin);
    int left = origin[0];
    int top = origin[1];
    int right = left + view.getWidth();
    int bottom = top + view.getHeight();
    Rect visible = new Rect(left, top, right, bottom);
    boolean unreachable = false;
    if (clip != null) {
      if (visible.isEmpty()) {
        // A view with no area is what the zero-size rule exists to find, so it is reported when it
        // sits inside the viewport rather than dropped with everything else that is clipped.
        if (!clip.contains(left, top)) unreachable = true;
      } else if (!visible.intersect(clip)) {
        unreachable = true;
      }
    }
    if (unreachable) {
      // Which way the ancestor clipped it decides whether a gesture can bring it back: a row below a
      // list's viewport is revealed by scrolling that list, a chip past a grid's right edge by
      // scrolling the grid sideways. A node clipped vertically inside something that only scrolls
      // horizontally is exactly as lost as one clipped by a container that cannot scroll at all, and
      // treating those alike would have dropped it from the dump and called it reachable.
      boolean vertical = top >= clip.bottom || bottom <= clip.top;
      boolean horizontal = left >= clip.right || right <= clip.left;
      if ((vertical && insideVScroll) || (horizontal && insideHScroll)) {
        // Below the fold of something the user can scroll: off screen now, reachable in a moment.
        // Reporting these as violations was 400 of the 404 findings in the first complete gate run.
        return;
      }
      // Nothing reveals it. Dropping this node too would have left the dump unable to describe the
      // very thing the off-display rules exist to find: the clip becomes the reason a control cannot
      // be reached instead of the display edge. Its descendants are lost for the same reason, so
      // they are not walked.
      visible.setEmpty();
    }
    // What the user can actually scroll, not what class the container happens to be: a ScrollView
    // whose content fits cannot reveal anything, and its clipped children are unreachable.
    boolean scrollY = view.canScrollVertically(1) || view.canScrollVertically(-1);
    boolean scrollX = view.canScrollHorizontally(1) || view.canScrollHorizontally(-1);
    boolean scroller = view instanceof ScrollView || view instanceof AbsListView || scrollY || scrollX;
    String text = "";
    if (view instanceof TextView) {
      CharSequence value = ((TextView) view).getText();
      if (value != null) text = value.toString();
    }
    CharSequence description = view.getContentDescription();
    StringBuilder indent = new StringBuilder();
    for (int i = 0; i < depth; i++) indent.append("  ");
    out.append(indent).append("<node")
        .append(attribute("index", "0"))
        .append(attribute("text", text))
        .append(attribute("content-desc", description == null ? "" : description.toString()))
        .append(attribute("resource-id", idName(view)))
        .append(attribute("class", view.getClass().getName()))
        .append(attribute("package", "com.timeline24.tracker"))
        .append(attribute("checkable", view instanceof android.widget.Checkable
            && ((android.widget.Checkable) view).isChecked()))
        .append(attribute("checked", view instanceof android.widget.Checkable
            && ((android.widget.Checkable) view).isChecked()))
        .append(attribute("clickable", view.isClickable()))
        .append(attribute("enabled", view.isEnabled()))
        .append(attribute("focusable", view.isFocusable()))
        .append(attribute("focused", view.isFocused()))
        .append(attribute("scrollable", scroller))
        .append(attribute("long-clickable", view.isLongClickable()))
        .append(attribute("selected", view.isSelected()))
        .append(attribute("bounds", "[" + left + "," + top + "][" + right + "," + bottom + "]"))
        // bounds is the view's own rectangle, as uiautomator reports it. visible-bounds is the part
        // of it actually on screen after every ancestor has clipped it, which is what a position
        // rule has to judge: a row half scrolled out of a list overlaps the navigation bar in its
        // own coordinates while the part the user can see does not. A size rule still wants bounds,
        // because a 48dp control that is half scrolled away is still a 48dp control.
        .append(attribute("visible-bounds",
            "[" + visible.left + "," + visible.top + "][" + visible.right + "," + visible.bottom
                + "]"));
    // Only on the nodes it describes: an attribute on every node would grow each dump by kilobytes
    // to say "false" two hundred times.
    if (unreachable) out.append(attribute("unreachable", true));
    if (scrollY) out.append(attribute("scroll-y", true));
    if (scrollX) out.append(attribute("scroll-x", true));
    if (!unreachable && view instanceof ViewGroup && ((ViewGroup) view).getChildCount() > 0) {
      out.append(">\n");
      ViewGroup group = (ViewGroup) view;
      Rect childClip = visible.isEmpty() ? clip : visible;
      for (int i = 0; i < group.getChildCount(); i++) {
        appendView(out, group.getChildAt(i), depth + 1, childClip, insideVScroll || scrollY,
            insideHScroll || scrollX);
      }
      out.append(indent).append("</node>\n");
    } else {
      out.append(" />\n");
    }
  }

  private static String attribute(String name, boolean value) {
    return " " + name + "=\"" + value + "\"";
  }

  private static String attribute(String name, String value) {
    StringBuilder out = new StringBuilder(" ").append(name).append("=\"");
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '&') out.append("&amp;");
      else if (c == '<') out.append("&lt;");
      else if (c == '>') out.append("&gt;");
      else if (c == '"') out.append("&quot;");
      else if (c == '\'') out.append("&apos;");
      else if (c == '\n') out.append(" ");
      else if (c == '\r' || c == '\t') continue;
      else out.append(c);
    }
    return out.append("\"").toString();
  }

  private static String idName(View view) {
    int id = view.getId();
    if (id == View.NO_ID) return "";
    try {
      return view.getResources().getResourceEntryName(id);
    } catch (Throwable ignored) {
      return "";
    }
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
