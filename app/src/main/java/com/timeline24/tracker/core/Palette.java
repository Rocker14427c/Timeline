package com.timeline24.tracker.core;

import com.timeline24.tracker.core.RoutineEngine.Task;

/**
 * Task identity colours: the five locked v1.2 families plus an expanded accent palette.
 *
 * <p>Pure Java (no Android types) so the app, the widget renderer and the JVM test suite all
 * resolve exactly the same ARGB values from the persisted {@code Task.icon}/{@code Task.color}
 * pair. Index 0 always means "use the icon family colour", which keeps every schedule written
 * by v1.2/v1.3 rendering identically after the upgrade.
 */
public final class Palette {

  /** Locked family colours from the v1.2 contract. */
  public static final int AMBER = 0xFFF5B942;    // Walk
  public static final int CORAL = 0xFFF06470;    // Study
  public static final int EMERALD = 0xFF36B779;  // Eat
  public static final int LAVENDER = 0xFFA78BFA; // Sleep
  public static final int SLATE = 0xFF94A3B8;    // Other

  /**
   * The two inks a label can be drawn in on top of an accent. Which one is used is measured, not
   * thresholded: the old rule compared perceived luminance against 0.62, which is not the WCAG
   * measure, and it picked the weaker of these two for five of the sixteen accents - coral at
   * 3.11:1, emerald at 2.56:1, sky at 2.14:1 - so a filled button's label was hard to read on two of
   * the three colours every new schedule starts with. Picking the larger ratio cannot fall below
   * 4.58:1, because the black and white ratios against any one colour multiply to 21.
   */
  private static final int DARK_INK = 0xFF0E141B;
  private static final int LIGHT_INK = 0xFFFFFFFF;

  /** Selectable accents; index 0 is {@code COLOR_AUTO}. Length must be MAX_COLOR + 1. */
  public static final int[] SWATCHES = {
      0,           // 0  auto: the icon family colour
      AMBER,       // 1
      CORAL,       // 2
      EMERALD,     // 3
      LAVENDER,    // 4
      SLATE,       // 5
      0xFF38BDF8,  // 6  sky
      0xFF60A5FA,  // 7  blue
      0xFF818CF8,  // 8  indigo
      0xFFE879F9,  // 9  fuchsia
      0xFFF472B6,  // 10 pink
      0xFFFB923C,  // 11 orange
      0xFFFACC15,  // 12 yellow
      0xFFA3E635,  // 13 lime
      0xFF2DD4BF,  // 14 teal
      0xFFD4A373,  // 15 sand
      0xFFB0BEC5,  // 16 graphite
  };

  /** Deterministic accents for glyphs added after the five shipped families. */
  private static final int[] EXTENDED_CYCLE = {
      0xFF38BDF8, 0xFF60A5FA, 0xFF818CF8, 0xFFE879F9, 0xFFF472B6,
      0xFFFB923C, 0xFFA3E635, 0xFF2DD4BF, 0xFF36B779, 0xFFF5B942,
  };

  private Palette() {}

  /** The family colour of an icon index; the five shipped glyphs keep their locked colours. */
  public static int familyColor(int icon) {
    switch (icon) {
      case RoutineEngine.ICON_WALK: return AMBER;
      case RoutineEngine.ICON_STUDY: return CORAL;
      case RoutineEngine.ICON_EAT: return EMERALD;
      case RoutineEngine.ICON_SLEEP: return LAVENDER;
      case RoutineEngine.ICON_OTHER: return SLATE;
      default: return extendedColor(icon);
    }
  }

  private static int extendedColor(int icon) {
    int index = icon < 5 ? 0 : (icon - 5) % EXTENDED_CYCLE.length;
    return EXTENDED_CYCLE[index];
  }

  /** Resolved ARGB for a task: its custom accent when one is set, else its family colour. */
  public static int colorOf(Task task) {
    if (task == null) return SLATE;
    return colorOf(task.icon, task.color);
  }

  /** Resolved ARGB for a persisted icon/colour pair (used for history snapshots). */
  public static int colorOf(int icon, int colorIndex) {
    if (colorIndex > 0 && colorIndex < SWATCHES.length) return SWATCHES[colorIndex];
    return familyColor(icon);
  }

  /** Legible foreground (near-black or white) for text/icons drawn on {@code background}. */
  public static int onColor(int background) {
    return contrast(DARK_INK, background) >= contrast(LIGHT_INK, background) ? DARK_INK : LIGHT_INK;
  }

  /**
   * The WCAG 2.1 contrast ratio between two opaque colours: 1.0 for identical, 21.0 for black on
   * white. {@link #onColor} picks by this rather than by perceived brightness, and so does
   * {@code tools/check-contrast.py}, which is how the two stay in step.
   */
  public static double contrast(int one, int other) {
    double first = luminance(one);
    double second = luminance(other);
    double lighter = Math.max(first, second);
    double darker = Math.min(first, second);
    return (lighter + 0.05) / (darker + 0.05);
  }

  private static double luminance(int argb) {
    return 0.2126 * linearChannel((argb >> 16) & 0xFF)
        + 0.7152 * linearChannel((argb >> 8) & 0xFF)
        + 0.0722 * linearChannel(argb & 0xFF);
  }

  private static double linearChannel(int channel) {
    double value = channel / 255.0;
    return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
  }

  /** Replaces the alpha byte; used for progress tracks, glows and tonal surfaces. */
  public static int withAlpha(int argb, int alpha) {
    return ((alpha & 0xFF) << 24) | (argb & 0x00FFFFFF);
  }

  /**
   * Blends {@code foreground} over {@code background} by {@code ratio} (0..1). Used to derive
   * Material-style tonal surfaces from a single accent without extra resources.
   */
  public static int blend(int foreground, int background, float ratio) {
    float t = ratio < 0f ? 0f : (ratio > 1f ? 1f : ratio);
    int a = mix((background >> 24) & 0xFF, (foreground >> 24) & 0xFF, t);
    int r = mix((background >> 16) & 0xFF, (foreground >> 16) & 0xFF, t);
    int g = mix((background >> 8) & 0xFF, (foreground >> 8) & 0xFF, t);
    int b = mix(background & 0xFF, foreground & 0xFF, t);
    return (a << 24) | (r << 16) | (g << 8) | b;
  }

  private static int mix(int from, int to, float t) {
    return Math.round(from + (to - from) * t);
  }
}
