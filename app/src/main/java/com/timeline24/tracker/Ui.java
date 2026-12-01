package com.timeline24.tracker;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Task;

/**
 * Theme-aware visual toolkit shared by every screen (design system, Phase 2):
 * spacing/typography scale, cards, chips, buttons, task avatars with per-task
 * icon keys and colours, and rounded progress bars. All text sizing is in sp and
 * all content wraps, so font scales 1.0/1.3/2.0 never clip.
 */
public final class Ui {

  /** Full icon registry (audit problem 6: beyond the five legacy families). */
  public static final String[] ICON_KEYS = {
      "walk", "book", "food", "moon", "dots", "dumbbell", "briefcase", "music",
      "code", "people", "car", "home", "heart", "star", "art", "money"
  };

  /** Custom colour palette for the picker (audit problem 6). */
  public static final int[] PALETTE = {
      0xFFF5B942, 0xFFF06470, 0xFF36B779, 0xFFA78BFA, 0xFF94A3B8,
      0xFF3B82F6, 0xFF22D3EE, 0xFFFB923C, 0xFFEC4899, 0xFF14B8A6,
      0xFF84CC16, 0xFF6366F1, 0xFFEF4444, 0xFF8B5E3C
  };

  private Ui() {}

  // ------------------------------------------------------------------ metrics

  public static int px(Context c, float dp) {
    return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
        c.getResources().getDisplayMetrics()));
  }

  public static int sp(Context c, float size) {
    return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size,
        c.getResources().getDisplayMetrics()));
  }

  public static int color(Context c, int resId) { return c.getResources().getColor(resId); }

  // ------------------------------------------------------------------ shapes

  public static GradientDrawable rounded(int color, float radiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(radiusPx);
    return d;
  }

  public static GradientDrawable circle(int color) {
    GradientDrawable d = new GradientDrawable();
    d.setShape(GradientDrawable.OVAL);
    d.setColor(color);
    return d;
  }

  public static GradientDrawable strokeRounded(int strokeColor, float radiusPx, int fillColor) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(fillColor);
    d.setStroke(pxStroke(strokeColor), strokeColor);
    d.setCornerRadius(radiusPx);
    return d;
  }

  private static int pxStroke(int color) { return 2; }

  /** Rounded two-tone progress drawable (track + fill). */
  public static Drawable progressDrawable(Context c, int fill, int track) {
    GradientDrawable trackD = rounded(track, px(c, 3));
    GradientDrawable fillD = rounded(fill, px(c, 3));
    LayerDrawable layer = new LayerDrawable(new Drawable[] { trackD, fillD });
    layer.setId(0, android.R.id.background);
    layer.setId(1, android.R.id.progress);
    return layer;
  }

  // ------------------------------------------------------------------ icon + colour model

  /** Resolves the drawable for a task: icon key first, legacy family index second. */
  public static int iconRes(Context c, Task task) {
    String key = task.iconKey;
    if (key != null) {
      int res = c.getResources().getIdentifier("ic_" + key, "drawable", c.getPackageName());
      if (res != 0) return res;
    }
    switch (Math.max(0, Math.min(4, task.icon))) {
      case 0: return R.drawable.ic_walk;
      case 1: return R.drawable.ic_book;
      case 2: return R.drawable.ic_food;
      case 3: return R.drawable.ic_moon;
      default: return R.drawable.ic_dots;
    }
  }

  /** Task identity colour: explicit colour, else the legacy family colour. */
  public static int taskColor(Context c, Task task) {
    if (task.color != 0) return task.color;
    switch (Math.max(0, Math.min(4, task.icon))) {
      case 0: return color(c, R.color.walk);
      case 1: return color(c, R.color.study);
      case 2: return color(c, R.color.eat);
      case 3: return color(c, R.color.sleep);
      default: return color(c, R.color.other);
    }
  }

  /** Nearest palette slot for a task colour (drives per-colour widget drawables). */
  public static int paletteIndex(Context c, Task task) {
    int target = taskColor(c, task);
    int best = 0;
    long bestDistance = Long.MAX_VALUE;
    for (int i = 0; i < PALETTE.length; i++) {
      long dr = ((target >> 16) & 0xFF) - ((PALETTE[i] >> 16) & 0xFF);
      long dg = ((target >> 8) & 0xFF) - ((PALETTE[i] >> 8) & 0xFF);
      long db = (target & 0xFF) - (PALETTE[i] & 0xFF);
      long distance = dr * dr + dg * dg + db * db;
      if (distance < bestDistance) { bestDistance = distance; best = i; }
    }
    return best;
  }

  /** Looks up a per-palette drawable ("bar_c3"), falling back to a legacy resource. */
  public static int paletteRes(Context c, String prefix, int index, int fallback) {
    int res = c.getResources().getIdentifier(prefix + index, "drawable", c.getPackageName());
    return res != 0 ? res : fallback;
  }

  /** Coloured circle with the white task glyph — the app avatar (and the widget's icbg). */
  public static FrameLayout avatar(Context c, Task task, int sizeDp) {
    FrameLayout frame = new FrameLayout(c);
    frame.setLayoutParams(new LinearLayout.LayoutParams(px(c, sizeDp), px(c, sizeDp)));
    ImageView bg = new ImageView(c);
    bg.setImageDrawable(circle(taskColor(c, task)));
    frame.addView(bg, new FrameLayout.LayoutParams(-1, -1));
    ImageView icon = new ImageView(c);
    icon.setImageResource(iconRes(c, task));
    icon.setColorFilter(0xFFFFFFFF);
    int pad = Math.round(px(c, sizeDp) * 0.26f);
    icon.setPadding(pad, pad, pad, pad);
    frame.addView(icon, new FrameLayout.LayoutParams(-1, -1));
    return frame;
  }

  // ------------------------------------------------------------------ text + controls

  public static TextView text(Context c, CharSequence value, float sizeSp, int color) {
    TextView t = new TextView(c);
    t.setText(value);
    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
    t.setTextColor(color);
    t.setGravity(Gravity.START);
    return t;
  }

  public static TextView title(Context c, CharSequence value) {
    return text(c, value, 18, color(c, R.color.text_primary));
  }

  public static TextView body(Context c, CharSequence value) {
    return text(c, value, 15, color(c, R.color.text_primary));
  }

  public static TextView secondary(Context c, CharSequence value) {
    return text(c, value, 13, color(c, R.color.text_secondary));
  }

  public static TextView caption(Context c, CharSequence value) {
    return text(c, value, 12, color(c, R.color.text_tertiary));
  }

  /** Standard content card. */
  public static LinearLayout card(Context c) {
    LinearLayout card = new LinearLayout(c);
    card.setOrientation(LinearLayout.VERTICAL);
    card.setBackground(rounded(color(c, R.color.surface), px(c, 16)));
    int pad = px(c, 16);
    card.setPadding(pad, pad, pad, pad);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = px(c, 12);
    card.setLayoutParams(lp);
    return card;
  }

  /** Pill chip; selected state uses the active chip colours. */
  public static TextView chip(Context c, CharSequence label, boolean selected) {
    TextView chip = text(c, label, 13, color(c, selected ? R.color.text_primary : R.color.text_secondary));
    chip.setGravity(Gravity.CENTER);
    int h = px(c, 10), v = px(c, 6);
    chip.setPadding(px(c, 14), v, px(c, 14), v);
    chip.setBackground(rounded(color(c, selected ? R.color.chip_bg_active : R.color.chip_bg),
        px(c, 999)));
    chip.setMinHeight(px(c, 36));
    return chip;
  }

  /** Filled primary button. */
  public static Button primary(Context c, CharSequence label) {
    Button b = new Button(c);
    b.setText(label);
    b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
    b.setTextColor(0xFF141A22);
    b.setAllCaps(false);
    b.setBackground(rounded(color(c, R.color.walk), px(c, 999)));
    b.setMinHeight(px(c, 48));
    b.setPadding(px(c, 20), 0, px(c, 20), 0);
    return b;
  }

  /** Tonal (secondary) button. */
  public static Button tonal(Context c, CharSequence label) {
    Button b = new Button(c);
    b.setText(label);
    b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
    b.setTextColor(color(c, R.color.text_primary));
    b.setAllCaps(false);
    b.setBackground(rounded(color(c, R.color.chip_bg), px(c, 999)));
    b.setMinHeight(px(c, 48));
    b.setPadding(px(c, 20), 0, px(c, 20), 0);
    return b;
  }

  /** Icon-only button (48dp touch target, content description required). */
  public static ImageView iconButton(Context c, int drawable, String contentDescription,
      View.OnClickListener click) {
    ImageView view = new ImageView(c);
    view.setImageResource(drawable);
    view.setColorFilter(color(c, R.color.text_secondary));
    int pad = px(c, 12);
    view.setPadding(pad, pad, pad, pad);
    view.setMinimumWidth(px(c, 48));
    view.setMinimumHeight(px(c, 48));
    view.setBackground(rounded(color(c, R.color.chip_bg), px(c, 999)));
    view.setContentDescription(contentDescription);
    view.setOnClickListener(click);
    return view;
  }

  /** Horizontal hairline divider. */
  public static View divider(Context c) {
    View v = new View(c);
    v.setBackgroundColor(color(c, R.color.outline));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(c, 1));
    lp.topMargin = px(c, 4);
    lp.bottomMargin = px(c, 4);
    v.setLayoutParams(lp);
    return v;
  }

  /** Standard banner block (info/warn/danger/ok). */
  public static TextView banner(Context c, CharSequence message, int bg, int fg) {
    TextView t = text(c, message, 13, fg);
    t.setBackground(rounded(bg, px(c, 12)));
    int pad = px(c, 12);
    t.setPadding(pad, pad, pad, pad);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = px(c, 12);
    t.setLayoutParams(lp);
    return t;
  }

  public static void bold(TextView t) { t.setTypeface(Typeface.DEFAULT_BOLD); }
}
