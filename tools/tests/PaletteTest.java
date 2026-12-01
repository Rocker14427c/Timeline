import com.timeline24.tracker.ui.Palette;
import com.timeline24.tracker.ui.Palette.Tokens;

/**
 * WCAG contrast verification for the hand-rolled schemes. These ratios are the accessibility
 * contract of the design system; a palette edit that regresses them fails the build.
 */
public final class PaletteTest {
  static int assertions;

  public static void main(String[] args) {
    schemeIsComplete("dark", Palette.DARK);
    schemeIsComplete("light", Palette.LIGHT);
    schemeIsComplete("amoled", Palette.AMOLED);
    checkScheme("dark", Palette.DARK, 4.5);
    checkScheme("light", Palette.LIGHT, 4.5);
    checkScheme("amoled", Palette.AMOLED, 4.5);
    // Outline only needs to separate UI components: 3:1.
    outlineIsVisible("dark", Palette.DARK);
    outlineIsVisible("light", Palette.LIGHT);
    outlineIsVisible("amoled", Palette.AMOLED);
    resolutionMapsEveryScheme();

    System.out.println("Palette: " + assertions + " assertions passed");
  }

  static void schemeIsComplete(String name, Tokens t) {
    check((t.primary & 0xFF000000) != 0, name + ": primary is set");
    check((t.onPrimary & 0xFF000000) != 0, name + ": onPrimary is set");
    check((t.surface & 0xFF000000) != 0, name + ": surface is set");
    check((t.surfaceRaised & 0xFF000000) != 0, name + ": surfaceRaised is set");
    check((t.onSurface & 0xFF000000) != 0, name + ": onSurface is set");
    check((t.onSurfaceMuted & 0xFF000000) != 0, name + ": onSurfaceMuted is set");
    check((t.outline & 0xFF000000) != 0, name + ": outline is set");
    check((t.success & 0xFF000000) != 0, name + ": success is set");
    check((t.danger & 0xFF000000) != 0, name + ": danger is set");
  }

  static void checkScheme(String name, Tokens t, double min) {
    contrastAtLeast(name + ": onSurface on surface", t.onSurface, t.surface, min);
    contrastAtLeast(name + ": onSurfaceMuted on surface", t.onSurfaceMuted, t.surface, min);
    contrastAtLeast(name + ": onSurface on raised", t.onSurface, t.surfaceRaised, min);
    contrastAtLeast(name + ": onSurfaceMuted on raised", t.onSurfaceMuted, t.surfaceRaised, min);
    contrastAtLeast(name + ": primary on surface", t.primary, t.surface, min);
    contrastAtLeast(name + ": primary on raised", t.primary, t.surfaceRaised, min);
    contrastAtLeast(name + ": onPrimary on primary", t.onPrimary, t.primary, min);
    contrastAtLeast(name + ": success on surface", t.success, t.surface, min);
    contrastAtLeast(name + ": success on raised", t.success, t.surfaceRaised, min);
    contrastAtLeast(name + ": danger on surface", t.danger, t.surface, min);
    contrastAtLeast(name + ": danger on raised", t.danger, t.surfaceRaised, min);
  }

  static void outlineIsVisible(String name, Tokens t) {
    contrastAtLeast(name + ": outline on surface", t.outline, t.surface, 3.0);
    contrastAtLeast(name + ": outline on raised", t.outline, t.surfaceRaised, 3.0);
  }

  static void resolutionMapsEveryScheme() {
    check(Palette.resolve(Palette.SCHEME_LIGHT, true) == Palette.LIGHT, "light resolves");
    check(Palette.resolve(Palette.SCHEME_DARK, false) == Palette.DARK, "dark resolves");
    check(Palette.resolve(Palette.SCHEME_AMOLED, false) == Palette.AMOLED, "amoled resolves");
    check(Palette.resolve(Palette.SCHEME_SYSTEM, true) == Palette.DARK, "system dark resolves");
    check(Palette.resolve(Palette.SCHEME_SYSTEM, false) == Palette.LIGHT, "system light resolves");
    check(Palette.resolve("bogus", true) == Palette.DARK, "unknown falls back to dark under dark system");
    check(Palette.resolve("bogus", false) == Palette.LIGHT, "unknown falls back to light under light system");
  }

  static void contrastAtLeast(String label, int a, int b, double min) {
    double ratio = contrast(a, b);
    assertions++;
    if (ratio < min) {
      throw new AssertionError(label + String.format(" (ratio %.2f < %.1f)", ratio, min));
    }
  }

  static double contrast(int a, int b) {
    double l1 = luminance(a), l2 = luminance(b);
    return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
  }

  static double luminance(int color) {
    double r = channel(color, 16), g = channel(color, 8), b = channel(color, 0);
    return 0.2126 * linearize(r) + 0.7152 * linearize(g) + 0.0722 * linearize(b);
  }

  static double channel(int color, int shift) {
    return ((color >> shift) & 0xFF) / 255.0;
  }

  static double linearize(double c) {
    return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  }

  static void check(boolean got, String msg) { assertions++; if (!got) throw new AssertionError(msg); }
}
