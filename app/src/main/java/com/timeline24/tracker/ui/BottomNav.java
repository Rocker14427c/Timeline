package com.timeline24.tracker.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.core.Palette;

/**
 * The Material-style bottom navigation bar: four destinations, icon above label, with a tonal
 * pill behind the selected icon.
 *
 * <p>Built as a plain LinearLayout so it works without AndroidX. Selection state is restored by
 * the host activity across rotation and process death, and the pill cross-fades within the
 * 200ms motion budget (instantly when animations are disabled).
 */
public final class BottomNav extends LinearLayout {

  public interface Listener {
    void onTab(int index);
  }

  private final Ds ds;
  private final Listener listener;
  private final LinearLayout[] pills;
  private final ImageView[] icons;
  private final TextView[] labels;
  private final int[] iconRes;
  private int selected = -1;

  public BottomNav(Context context, Ds ds, int[] icons, CharSequence[] labels, Listener listener) {
    super(context);
    this.ds = ds;
    this.listener = listener;
    this.iconRes = icons;
    setOrientation(HORIZONTAL);
    setGravity(Gravity.CENTER_VERTICAL);
    setBackgroundColor(ds.card);
    setMinimumHeight(ds.dp(64));

    GradientDrawable hairline = new GradientDrawable();
    hairline.setColor(ds.card);
    hairline.setStroke(Math.max(1, ds.dp(1)), ds.outline);
    hairline.setCornerRadii(new float[] { ds.dp(Ds.RADIUS_CARD), ds.dp(Ds.RADIUS_CARD), 0f, 0f,
        0f, 0f, 0f, 0f });
    setBackground(hairline);

    int count = Math.min(icons.length, labels.length);
    pills = new LinearLayout[count];
    this.icons = new ImageView[count];
    this.labels = new TextView[count];
    for (int index = 0; index < count; index++) {
      addView(item(context, index, icons[index], labels[index]),
          new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }
  }

  private View item(Context context, final int index, int icon, CharSequence label) {
    LinearLayout item = new LinearLayout(context);
    item.setOrientation(VERTICAL);
    item.setGravity(Gravity.CENTER);
    item.setClickable(true);
    item.setFocusable(true);
    item.setMinimumHeight(ds.dp(56));
    item.setPaddingRelative(0, ds.dp(Ds.S2), 0, ds.dp(Ds.S2));
    item.setContentDescription(label);

    LinearLayout pill = new LinearLayout(context);
    pill.setOrientation(VERTICAL);
    pill.setGravity(Gravity.CENTER);
    GradientDrawable pillShape = new GradientDrawable();
    pillShape.setCornerRadius(ds.dp(16));
    pillShape.setColor(0);
    pill.setBackground(pillShape);
    ImageView glyph = new ImageView(context);
    glyph.setImageResource(icon);
    glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
    int glyphSize = ds.dp(22);
    pill.addView(glyph, new LinearLayout.LayoutParams(glyphSize, glyphSize));
    LinearLayout.LayoutParams pillParams = new LinearLayout.LayoutParams(ds.dp(56), ds.dp(32));
    item.addView(pill, pillParams);

    TextView text = ds.text(context, label, Ds.TEXT_LABEL, ds.textMuted, false);
    text.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    textParams.topMargin = ds.dp(2);
    item.addView(text, textParams);

    item.setOnClickListener(new OnClickListener() {
      @Override
      public void onClick(View clicked) {
        if (selected == index) return;
        select(index, true);
        if (listener != null) listener.onTab(index);
      }
    });

    pills[index] = pill;
    icons[index] = glyph;
    labels[index] = text;
    return item;
  }

  public void select(int index, boolean animate) {
    if (index < 0 || index >= pills.length) return;
    selected = index;
    for (int i = 0; i < pills.length; i++) {
      boolean active = i == index;
      GradientDrawable shape = new GradientDrawable();
      shape.setCornerRadius(ds.dp(16));
      shape.setColor(active ? Palette.withAlpha(ds.accent, ds.light ? 0x26 : 0x33) : 0);
      pills[i].setBackground(shape);
      icons[i].setImageTintList(ColorStateList.valueOf(active ? ds.accent : ds.textMuted));
      labels[i].setTextColor(active ? ds.textPrimary : ds.textMuted);
      labels[i].setTypeface(active ? Ds.medium() : Ds.regular());
      if (animate && !Ds.animationsOff(getContext())) {
        pills[i].setScaleX(0.86f);
        pills[i].setScaleY(0.86f);
        pills[i].animate().scaleX(1f).scaleY(1f).setDuration(200L).start();
      }
    }
  }

  public int getSelected() {
    return selected;
  }

  /** Re-applies the accent after a theme or accent change without rebuilding the bar. */
  public void refreshAccent() {
    if (selected >= 0) select(selected, false);
  }
}
