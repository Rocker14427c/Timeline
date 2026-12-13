package com.timeline24.tracker.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

import com.timeline24.tracker.R;
import com.timeline24.tracker.core.Palette;

/**
 * The component library every screen builds from: cards, buttons, chips, fields, switches,
 * settings rows and progress bars, all styled from the resolved theme.
 *
 * <p>Buttons are TextViews with a shaped, rippled background rather than framework Buttons so
 * the 13dp radius, 44dp minimum height and tonal colours are identical in every theme (and no
 * AppCompat inflation is needed). Touch targets are padded to 48dp even where the visual is
 * smaller.
 */
public final class Widgets {

  private Widgets() {}

  // ------------------------------------------------------------------ containers

  public static LinearLayout card(Context c, Ds ds) {
    LinearLayout layout = new LinearLayout(c);
    layout.setOrientation(LinearLayout.VERTICAL);
    layout.setBackground(ds.card(Ds.RADIUS_CARD));
    layout.setPaddingRelative(ds.dp(Ds.S4), ds.dp(Ds.S4), ds.dp(Ds.S4), ds.dp(Ds.S4));
    return layout;
  }

  public static LinearLayout heroCard(Context c, Ds ds) {
    LinearLayout layout = new LinearLayout(c);
    layout.setOrientation(LinearLayout.VERTICAL);
    layout.setBackground(ds.card(Ds.RADIUS_HERO));
    layout.setPaddingRelative(ds.dp(Ds.S5), ds.dp(Ds.S5), ds.dp(Ds.S5), ds.dp(Ds.S5));
    return layout;
  }

  public static LinearLayout row(Context c, Ds ds) {
    LinearLayout layout = new LinearLayout(c);
    layout.setOrientation(LinearLayout.HORIZONTAL);
    layout.setGravity(Gravity.CENTER_VERTICAL);
    return layout;
  }

  public static LinearLayout.LayoutParams fill() {
    return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT);
  }

  public static LinearLayout.LayoutParams weight(float value) {
    return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, value);
  }

  public static LinearLayout.LayoutParams gap(Ds ds, float heightDp) {
    return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ds.dp(heightDp));
  }

  public static View spacer(Context c, Ds ds, float heightDp) {
    View view = new View(c);
    view.setLayoutParams(gap(ds, heightDp));
    return view;
  }

  public static TextView sectionHeader(Context c, Ds ds, CharSequence label) {
    TextView view = ds.eyebrow(c, label);
    view.setPaddingRelative(0, 0, 0, ds.dp(Ds.S2));
    return view;
  }

  // ------------------------------------------------------------------ buttons

  public static TextView filledButton(Context c, Ds ds, CharSequence label) {
    TextView view = ds.text(c, label, Ds.TEXT_BODY_SMALL, ds.onAccent, true);
    view.setGravity(Gravity.CENTER);
    view.setBackground(ds.touch(Ds.RADIUS_BUTTON, ds.accent));
    view.setMinHeight(ds.dp(48));
    view.setMinimumHeight(ds.dp(48));
    int horizontal = ds.dp(Ds.S5);
    view.setPaddingRelative(horizontal, ds.dp(Ds.S3), horizontal, ds.dp(Ds.S3));
    view.setClickable(true);
    view.setFocusable(true);
    return view;
  }

  public static TextView tonalButton(Context c, Ds ds, CharSequence label, int color) {
    TextView view = ds.text(c, label, Ds.TEXT_BODY_SMALL, color, true);
    view.setGravity(Gravity.CENTER);
    view.setBackground(ds.touch(Ds.RADIUS_BUTTON, Palette.withAlpha(color, ds.light ? 0x22 : 0x2E)));
    view.setMinHeight(ds.dp(48));
    view.setMinimumHeight(ds.dp(48));
    int horizontal = ds.dp(Ds.S4);
    view.setPaddingRelative(horizontal, ds.dp(Ds.S3), horizontal, ds.dp(Ds.S3));
    view.setClickable(true);
    view.setFocusable(true);
    return view;
  }

  public static TextView textButton(Context c, Ds ds, CharSequence label) {
    TextView view = ds.text(c, label, Ds.TEXT_BODY_SMALL, ds.textSecondary, true);
    view.setGravity(Gravity.CENTER);
    view.setBackground(ds.touch(Ds.RADIUS_BUTTON, 0));
    view.setMinHeight(ds.dp(48));
    view.setMinimumHeight(ds.dp(48));
    int horizontal = ds.dp(Ds.S4);
    view.setPaddingRelative(horizontal, ds.dp(Ds.S3), horizontal, ds.dp(Ds.S3));
    view.setClickable(true);
    view.setFocusable(true);
    return view;
  }

  public static TextView destructiveButton(Context c, Ds ds, CharSequence label) {
    TextView view = textButton(c, ds, label);
    view.setTextColor(ds.negative);
    return view;
  }

  public static ImageView iconButton(Context c, Ds ds, int drawableRes, int tint,
      CharSequence description) {
    ImageView view = new ImageView(c);
    view.setImageResource(drawableRes);
    view.setImageTintList(ColorStateList.valueOf(tint));
    view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    view.setBackground(ds.touchBorderless());
    view.setContentDescription(description);
    int pad = ds.dp(Ds.S3);
    view.setPadding(pad, pad, pad, pad);
    view.setClickable(true);
    view.setFocusable(true);
    view.setMinimumHeight(ds.dp(48));
    view.setMinimumWidth(ds.dp(48));
    return view;
  }

  /** The coloured identity circle used for a task glyph in lists, editors and the hero card. */
  public static LinearLayout iconCircle(Context c, Ds ds, int iconRes, int color, float sizeDp) {
    LinearLayout host = new LinearLayout(c);
    host.setOrientation(LinearLayout.VERTICAL);
    host.setGravity(Gravity.CENTER);
    GradientDrawable background = new GradientDrawable();
    background.setCornerRadius(ds.dp(sizeDp / 2f));
    background.setColor(Palette.withAlpha(color, ds.light ? 0x24 : 0x2E));
    background.setStroke(Math.max(1, ds.dp(1)), Palette.withAlpha(color, 0x66));
    host.setBackground(background);
    ImageView glyph = new ImageView(c);
    glyph.setImageResource(iconRes);
    glyph.setImageTintList(ColorStateList.valueOf(color));
    glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
    int glyphSize = ds.dp(sizeDp * 0.52f);
    host.addView(glyph, new LinearLayout.LayoutParams(glyphSize, glyphSize));
    return host;
  }

  // ------------------------------------------------------------------ selection

  /** A Material-style choice chip; selected chips take a tonal accent fill. */
  public static TextView choiceChip(Context c, Ds ds, CharSequence label, boolean selected) {
    TextView view = ds.text(c, label, Ds.TEXT_BODY_SMALL, selected ? ds.accent : ds.textSecondary,
        selected);
    view.setGravity(Gravity.CENTER);
    int background = selected ? Palette.withAlpha(ds.accent, ds.light ? 0x22 : 0x2E) : ds.raised;
    GradientDrawable shape = new GradientDrawable();
    shape.setCornerRadius(ds.dp(Ds.RADIUS_CHIP));
    shape.setColor(background);
    shape.setStroke(Math.max(1, ds.dp(1)), selected ? Palette.withAlpha(ds.accent, 0x88) : ds.outline);
    view.setBackground(ds.touch(shape));
    // 48dp, not 40dp. A chip is the only way to pick a task template, a duration, a day boundary or a
    // recovery donor, and the device gate measured these at 54x40dp and 44x40dp - under the platform's
    // own minimum in both axes. The chips flow and wrap, so the wider minimum costs a little height
    // and nothing else; where a grid cell gives the chip an exact width the minimum does not apply.
    view.setMinHeight(ds.dp(48));
    view.setMinimumHeight(ds.dp(48));
    view.setMinimumWidth(ds.dp(48));
    int horizontal = ds.dp(Ds.S3);
    view.setPaddingRelative(horizontal, ds.dp(Ds.S2), horizontal, ds.dp(Ds.S2));
    view.setClickable(true);
    view.setFocusable(true);
    view.setSelected(selected);
    return view;
  }

  public static ImageView iconChip(Context c, Ds ds, int iconRes, int tint, boolean selected) {
    ImageView view = new ImageView(c);
    view.setImageResource(iconRes);
    view.setImageTintList(ColorStateList.valueOf(selected ? tint : ds.textSecondary));
    view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    GradientDrawable shape = new GradientDrawable();
    shape.setCornerRadius(ds.dp(Ds.RADIUS_CHIP));
    shape.setColor(selected ? Palette.withAlpha(tint, ds.light ? 0x26 : 0x33) : ds.raised);
    shape.setStroke(Math.max(1, ds.dp(1)), selected ? tint : ds.outline);
    view.setBackground(ds.touch(shape));
    int pad = ds.dp(Ds.S3);
    view.setPadding(pad, pad, pad, pad);
    view.setClickable(true);
    view.setFocusable(true);
    view.setSelected(selected);
    return view;
  }

  // ------------------------------------------------------------------ forms

  public static EditText textField(Context c, Ds ds, CharSequence hint, String value,
      boolean numeric) {
    EditText field = new EditText(c);
    field.setHint(hint);
    field.setText(value == null ? "" : value);
    field.setTextSize(TypedValue.COMPLEX_UNIT_SP, Ds.TEXT_SUBTITLE);
    field.setTextColor(ds.textPrimary);
    field.setHintTextColor(ds.textMuted);
    field.setTypeface(Ds.regular());
    field.setSingleLine(true);
    field.setBackground(ds.surface(Ds.RADIUS_CHIP, ds.raised));
    int horizontal = ds.dp(Ds.S3);
    int vertical = ds.dp(Ds.S3);
    field.setPaddingRelative(horizontal, vertical, horizontal, vertical);
    field.setMinHeight(ds.dp(48));
    if (numeric) {
      field.setInputType(InputType.TYPE_CLASS_NUMBER);
      field.setGravity(Gravity.CENTER);
    } else {
      field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    }
    return field;
  }

  public static EditText multilineField(Context c, Ds ds, CharSequence hint, String value) {
    EditText field = textField(c, ds, hint, value, false);
    field.setSingleLine(false);
    field.setMinLines(2);
    field.setMaxLines(4);
    field.setGravity(Gravity.TOP | Gravity.START);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    return field;
  }

  public static LinearLayout labeled(Context c, Ds ds, CharSequence label, View control) {
    LinearLayout layout = new LinearLayout(c);
    layout.setOrientation(LinearLayout.VERTICAL);
    TextView labelView = ds.eyebrow(c, label);
    labelView.setPaddingRelative(0, 0, 0, ds.dp(Ds.S2));
    layout.addView(labelView, fill());
    layout.addView(control, fill());
    return layout;
  }

  public static LinearLayout switchRow(Context c, Ds ds, CharSequence title, CharSequence summary,
      boolean checked, android.widget.CompoundButton.OnCheckedChangeListener listener) {
    LinearLayout layout = new LinearLayout(c);
    layout.setOrientation(LinearLayout.HORIZONTAL);
    layout.setGravity(Gravity.CENTER_VERTICAL);
    layout.setMinimumHeight(ds.dp(56));
    layout.setPaddingRelative(0, ds.dp(Ds.S2), 0, ds.dp(Ds.S2));
    LinearLayout texts = new LinearLayout(c);
    texts.setOrientation(LinearLayout.VERTICAL);
    texts.addView(ds.text(c, title, Ds.TEXT_BODY, ds.textPrimary, false), fill());
    if (summary != null) {
      TextView summaryView = ds.text(c, summary, Ds.TEXT_LABEL, ds.textMuted, false);
      summaryView.setPaddingRelative(0, ds.dp(2), 0, 0);
      texts.addView(summaryView, fill());
    }
    layout.addView(texts, weight(1f));
    final Switch toggle = new Switch(c);
    toggle.setChecked(checked);
    toggle.setOnCheckedChangeListener(listener);
    toggle.setThumbTintList(ColorStateList.valueOf(checked ? ds.accent : ds.textMuted));
    toggle.setTrackTintList(ColorStateList.valueOf(checked
        ? Palette.withAlpha(ds.accent, 0x55) : ds.track));
    // The switch is the indicator, the row is the target. A Switch measures about 52x32dp, which is
    // under the 48dp minimum, and it is the only thing a thumb can hit if the row is inert; a row
    // that takes the tap anywhere along its 56dp height is both easier to hit and what every other
    // settings row in the app does.
    toggle.setClickable(false);
    toggle.setFocusable(false);
    toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    layout.addView(toggle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));
    layout.setClickable(true);
    layout.setFocusable(true);
    layout.setContentDescription(title);
    layout.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        // One path to the listener: the row flips the switch, the switch fires it.
        toggle.setChecked(!toggle.isChecked());
      }
    });
    // TalkBack gets the switch role and its state from the row, since the switch itself is now
    // invisible to accessibility.
    layout.setAccessibilityDelegate(new View.AccessibilityDelegate() {
      @Override
      public void onInitializeAccessibilityNodeInfo(View host,
          android.view.accessibility.AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(host, info);
        info.setClassName("android.widget.Switch");
        info.setCheckable(true);
        info.setChecked(toggle.isChecked());
      }
    });
    return layout;
  }

  /** A settings row whose trailing control is a chevron, a value label or a chip group. */
  public static LinearLayout settingRow(Context c, Ds ds, int iconRes, CharSequence title,
      CharSequence summary, View trailing) {
    LinearLayout layout = new LinearLayout(c);
    layout.setOrientation(LinearLayout.HORIZONTAL);
    layout.setGravity(Gravity.CENTER_VERTICAL);
    layout.setMinimumHeight(ds.dp(56));
    layout.setPaddingRelative(0, ds.dp(Ds.S3), 0, ds.dp(Ds.S3));
    if (iconRes != 0) {
      ImageView icon = new ImageView(c);
      icon.setImageResource(iconRes);
      icon.setImageTintList(ColorStateList.valueOf(ds.textSecondary));
      icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
      int size = ds.dp(22);
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
      params.rightMargin = ds.dp(Ds.S4);
      layout.addView(icon, params);
    }
    LinearLayout texts = new LinearLayout(c);
    texts.setOrientation(LinearLayout.VERTICAL);
    texts.addView(ds.text(c, title, Ds.TEXT_BODY, ds.textPrimary, false), fill());
    if (summary != null && summary.length() > 0) {
      TextView summaryView = ds.text(c, summary, Ds.TEXT_LABEL, ds.textMuted, false);
      summaryView.setPaddingRelative(0, ds.dp(2), 0, 0);
      texts.addView(summaryView, fill());
    }
    layout.addView(texts, weight(1f));
    if (trailing != null) {
      capTrailing(c, ds, trailing);
      LinearLayout.LayoutParams trailingParams = new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      trailingParams.leftMargin = ds.dp(Ds.S3);
      layout.addView(trailing, trailingParams);
    }
    return layout;
  }

  /**
   * Bounds the trailing column, because a horizontal LinearLayout measures a weighted child last and
   * a WRAP_CONTENT child first, at whatever width it asks for. A value label like "System default" at
   * font scale 2.0 on a 320dp row asks for more than the row has, the title column is left with
   * nothing, and the overflow does not stop at the row's edge: the device gate found the row's own
   * 18dp chevron at x=660 of a 640px display, clipped away where no gesture could reach it, so the
   * row lost both its value and the affordance that says it can be tapped. Capped to a share of the
   * display and ellipsised, the row always fits and the title keeps whatever width is left.
   */
  private static void capTrailing(Context c, Ds ds, View trailing) {
    if (trailing instanceof TextView) {
      TextView text = (TextView) trailing;
      // A chip is a choice the user makes, not a value the row reports: its own sizing is deliberate,
      // and single-lining a long task name to fit a row would hide the thing being chosen.
      if (text.isClickable()) return;
      text.setSingleLine(true);
      text.setEllipsize(android.text.TextUtils.TruncateAt.END);
      text.setMaxWidth(Math.max(ds.dp(64),
          c.getResources().getDisplayMetrics().widthPixels * 2 / 5));
      return;
    }
    if (trailing instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) trailing;
      for (int i = 0; i < group.getChildCount(); i++) capTrailing(c, ds, group.getChildAt(i));
    }
  }

  // ------------------------------------------------------------------ progress

  /** A rounded horizontal bar whose fill is the task's own identity colour. */
  public static ProgressBar bar(Context c, Ds ds, int color, float heightDp) {
    ProgressBar bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
    bar.setMax(1000);
    GradientDrawable trackShape = new GradientDrawable();
    trackShape.setCornerRadius(ds.dp(Ds.RADIUS_BAR));
    trackShape.setColor(ds.track);
    GradientDrawable fillShape = new GradientDrawable();
    fillShape.setCornerRadius(ds.dp(Ds.RADIUS_BAR));
    fillShape.setColor(color);
    LayerDrawable layers = new LayerDrawable(new Drawable[] { trackShape,
        new ClipDrawable(fillShape, Gravity.LEFT, ClipDrawable.HORIZONTAL) });
    layers.setId(0, android.R.id.background);
    layers.setId(1, android.R.id.progress);
    bar.setProgressDrawable(layers);
    bar.setMinimumHeight(ds.dp(heightDp));
    bar.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ds.dp(heightDp)));
    return bar;
  }

  public static void setBarProgress(ProgressBar bar, int permille, boolean animate) {
    if (bar == null) return;
    bar.setProgress(Math.max(0, Math.min(1000, permille)), animate);
  }

  /** Tints an ImageView with a task's resolved identity colour. */
  public static void tint(ImageView view, int color) {
    view.setImageTintList(ColorStateList.valueOf(color));
  }
}
