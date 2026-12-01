package com.timeline24.tracker.ui;

/**
 * Hand-rolled Material 3 tonal schemes (the app ships zero UI dependencies — see
 * docs/DEPENDENCIES.md). Three static schemes; the wallpaper-dynamic scheme is applied by the
 * Android layer on API 31+ by substituting the accent roles at runtime.
 *
 * <p>Contrast contract (enforced by tools/tests/PaletteTest.java): body text roles are
 * ≥ 4.5:1 on surface/raised surfaces, outline is ≥ 3:1, in every scheme.
 */
public final class Palette {

  public static final class Tokens {
    public final int primary;
    public final int onPrimary;
    public final int surface;
    public final int surfaceRaised;
    public final int onSurface;
    public final int onSurfaceMuted;
    public final int outline;
    public final int success;
    public final int danger;

    Tokens(int primary, int onPrimary, int surface, int surfaceRaised, int onSurface,
        int onSurfaceMuted, int outline, int success, int danger) {
      this.primary = primary; this.onPrimary = onPrimary;
      this.surface = surface; this.surfaceRaised = surfaceRaised;
      this.onSurface = onSurface; this.onSurfaceMuted = onSurfaceMuted;
      this.outline = outline; this.success = success; this.danger = danger;
    }
  }

  private Palette() {}

  /** Warm dark (default): deep brown-charcoal surfaces, warm off-white text, amber accent. */
  public static final Tokens DARK = new Tokens(
      0xFFE8C268, 0xFF241A08,
      0xFF1C1A17, 0xFF26231F,
      0xFFF3EDE4, 0xFFA89F92,
      0xFF7F7A70, 0xFF6FD3A0, 0xFFF0716C);

  /** Warm light: paper surfaces, deep amber accent that carries onPrimary white. */
  public static final Tokens LIGHT = new Tokens(
      0xFF8A5200, 0xFFFFFFFF,
      0xFFFBF7EF, 0xFFF1ECE0,
      0xFF241F18, 0xFF6F675C,
      0xFF7A746A, 0xFF1E7A46, 0xFFB3261E);

  /** True-black AMOLED variant of the warm dark scheme. */
  public static final Tokens AMOLED = new Tokens(
      0xFFE8C268, 0xFF241A08,
      0xFF000000, 0xFF12100E,
      0xFFF3EDE4, 0xFFA89F92,
      0xFF7F7A70, 0xFF6FD3A0, 0xFFF0716C);

  public static final String SCHEME_SYSTEM = "system";
  public static final String SCHEME_LIGHT = "light";
  public static final String SCHEME_DARK = "dark";
  public static final String SCHEME_AMOLED = "amoled";

  /** Resolves a scheme id ("system"/"light"/"dark"/"amoled") to static tokens. */
  public static Tokens resolve(String scheme, boolean systemDark) {
    if (SCHEME_LIGHT.equals(scheme)) return LIGHT;
    if (SCHEME_DARK.equals(scheme)) return DARK;
    if (SCHEME_AMOLED.equals(scheme)) return AMOLED;
    return systemDark ? DARK : LIGHT; // "system"
  }
}
