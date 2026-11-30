package com.timeline24.tracker.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import com.timeline24.tracker.R;
import com.timeline24.tracker.core.Palette;

/**
 * The design system: theme-resolved colours, the 4dp spacing grid, the sp type scale and the
 * shape/ripple factories every screen builds from.
 *
 * <p>Colours come from the {@code tsXxx} theme attributes, so Dark, Light and AMOLED need no
 * per-screen branching. Elevation is expressed with tonal surfaces (card / raised) instead of
 * heavy shadows, and every touchable gets a bounded ripple so feedback is consistent.
 *
 * <p>Instances are cheap and short-lived (one per bind); they never hold a Context.
 */
public final class Ds {

  /** Spacing grid. */
  public static final float S1 = 4f, S2 = 8f, S3 = 12f, S4 = 16f, S5 = 20f, S6 = 24f, S8 = 32f;

  /** Shape. */
  public static final float RADIUS_CARD = 18f, RADIUS_HERO = 20f, RADIUS_BUTTON = 13f,
      RADIUS_CHIP = 10f, RADIUS_SHEET = 24f, RADIUS_BAR = 5f;

  /** Type scale, in sp. */
  public static final float TEXT_DISPLAY = 28f, TEXT_HEADLINE = 22f, TEXT_TITLE = 20f,
      TEXT_SUBTITLE = 16f, TEXT_BODY = 15f, TEXT_BODY_SMALL = 14f, TEXT_LABEL = 12f,
      TEXT_EYEBROW = 11f;

  public final int base;
  public final int card;
  public final int raised;
  public final int outline;
  public final int track;
  public final int textPrimary;
  public final int textSecondary;
  public final int textMuted;
  public final int accent;
  public final int onAccent;
  public final int positive;
  public final int negative;
  public final int scrim;
  public final int widgetRow;
  public final boolean light;
  public final float density;
  public final float scaledDensity;

  private Ds(Context c) {
    base = attr(c, R.attr.tsBase, 0xFF111720);
    card = attr(c, R.attr.tsCard, 0xFF1B2431);
    raised = attr(c, R.attr.tsRaised, 0xFF212C3D);
    outline = attr(c, R.attr.tsOutline, 0xFF2C3849);
    track = attr(c, R.attr.tsTrack, 0xFF26313F);
    textPrimary = attr(c, R.attr.tsTextPrimary, 0xFFF1F5F9);
    textSecondary = attr(c, R.attr.tsTextSecondary, 0xFF9AA8BC);
    textMuted = attr(c, R.attr.tsTextMuted, 0xFF65738A);
    int themed = attr(c, R.attr.tsAccent, Palette.AMBER);
    int stored = Prefs.accentIndex(c);
    accent = stored > 0 && stored < Palette.SWATCHES.length ? Palette.SWATCHES[stored] : themed;
    onAccent = Palette.onColor(accent);
    positive = attr(c, R.attr.tsPositive, Palette.EMERALD);
    negative = attr(c, R.attr.tsNegative, Palette.CORAL);
    scrim = attr(c, R.attr.tsScrim, 0xB3000000);
    widgetRow = attr(c, R.attr.tsWidgetRow, 0xFF1A2130);
    light = Prefs.isLight(c);
    density = c.getResources().getDisplayMetrics().density;
    scaledDensity = c.getResources().getDisplayMetrics().scaledDensity;
  }

  /** Resolves the palette for {@code context}'s current theme (call after setTheme). */
  public static Ds of(Context c) {
    return new Ds(c);
  }

  /**
   * True when the user has turned animations off (animator duration scale 0). Every animated
   * component in the app collapses to an instant state change when this is set.
   */
  public static boolean animationsOff(Context c) {
    try {
      float scale = android.provider.Settings.Global.getFloat(c.getContentResolver(),
          android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
      return scale == 0f;
    } catch (Throwable ignored) {
      return false;
    }
  }

  private static int attr(Context c, int attribute, int fallback) {
    TypedValue value = new TypedValue();
    if (c.getTheme().resolveAttribute(attribute, value, true) && value.type >= TypedValue.TYPE_FIRST_INT
        && value.type <= TypedValue.TYPE_LAST_INT) {
      return value.data;
    }
    return fallback;
  }

  // ------------------------------------------------------------------ metrics

  public int dp(float value) {
    return Math.round(value * density);
  }

  public float spPx(float valueSp) {
    return valueSp * scaledDensity;
  }

  // ------------------------------------------------------------------ shapes

  public GradientDrawable surface(float radiusDp, int color) {
    GradientDrawable drawable = new GradientDrawable();
    drawable.setCornerRadius(dp(radiusDp));
    drawable.setColor(color);
    return drawable;
  }

  public GradientDrawable card(float radiusDp) {
    return surface(radiusDp, card);
  }

  public GradientDrawable cardOutlined(float radiusDp) {
    GradientDrawable drawable = surface(radiusDp, card);
    drawable.setStroke(Math.max(1, dp(1)), outline);
    return drawable;
  }

  /** A tonal surface tinted towards {@code color}: Material-style elevation without shadows. */
  public GradientDrawable tonal(float radiusDp, int color, float ratio) {
    return surface(radiusDp, Palette.blend(color, card, ratio));
  }

  public GradientDrawable pill(int color) {
    GradientDrawable drawable = new GradientDrawable();
    drawable.setCornerRadius(dp(999));
    drawable.setColor(color);
    return drawable;
  }

  public GradientDrawable ring(float radiusDp, int color, float strokeDp) {
    GradientDrawable drawable = new GradientDrawable();
    drawable.setCornerRadius(dp(radiusDp));
    drawable.setColor(0);
    drawable.setStroke(Math.max(1, dp(strokeDp)), color);
    return drawable;
  }

  public RippleDrawable touch(Drawable content) {
    int highlight = light ? 0x1F000000 : 0x2EFFFFFF;
    return new RippleDrawable(ColorStateList.valueOf(highlight), content, null);
  }

  public RippleDrawable touch(float radiusDp, int color) {
    return touch(surface(radiusDp, color));
  }

  public RippleDrawable touchBorderless() {
    int highlight = light ? 0x1F000000 : 0x2EFFFFFF;
    return new RippleDrawable(ColorStateList.valueOf(highlight), null,
        surface(RADIUS_CHIP, 0xFFFFFFFF));
  }

  // ------------------------------------------------------------------ typography

  public static Typeface medium() {
    return Typeface.create("sans-serif-medium", Typeface.NORMAL);
  }

  public static Typeface regular() {
    return Typeface.create("sans-serif", Typeface.NORMAL);
  }

  public TextView eyebrow(Context c, CharSequence text) {
    TextView view = text(c, text, TEXT_EYEBROW, textMuted, false);
    view.setLetterSpacing(0.1f);
    return view;
  }

  public TextView title(Context c, CharSequence text) {
    return text(c, text, TEXT_TITLE, textPrimary, true);
  }

  public TextView headline(Context c, CharSequence text) {
    return text(c, text, TEXT_HEADLINE, textPrimary, true);
  }

  public TextView display(Context c, CharSequence text) {
    return text(c, text, TEXT_DISPLAY, textPrimary, true);
  }

  public TextView body(Context c, CharSequence text) {
    return text(c, text, TEXT_BODY, textSecondary, false);
  }

  public TextView bodyPrimary(Context c, CharSequence text) {
    return text(c, text, TEXT_BODY, textPrimary, false);
  }

  public TextView small(Context c, CharSequence text) {
    return text(c, text, TEXT_LABEL, textMuted, false);
  }

  public TextView text(Context c, CharSequence value, float sizeSp, int color, boolean medium) {
    TextView view = new TextView(c);
    view.setText(value);
    view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
    view.setTextColor(color);
    view.setTypeface(medium ? medium() : regular());
    view.setIncludeFontPadding(false);
    return view;
  }

  // ------------------------------------------------------------------ layout helpers

  public void pad(View view, float allDp) {
    int value = dp(allDp);
    view.setPaddingRelative(value, value, value, value);
  }

  public void pad(View view, float horizontalDp, float verticalDp) {
    int h = dp(horizontalDp);
    int v = dp(verticalDp);
    view.setPaddingRelative(h, v, h, v);
  }

  /** Enforces the 48dp minimum touch target without changing the visual size. */
  public void enforceTouchTarget(View view) {
    view.setMinimumHeight(dp(48));
    view.setMinimumWidth(dp(48));
  }

  public View divider(Context c) {
    View view = new View(c);
    view.setBackgroundColor(outline);
    view.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
    return view;
  }
}
