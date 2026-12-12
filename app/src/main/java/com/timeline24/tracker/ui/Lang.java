package com.timeline24.tracker.ui;

import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/**
 * The in-app language override.
 *
 * <p>Android resolves string resources from the configuration, so switching the whole catalogue -
 * English and Hindi are both bundled - only needs a context whose configuration carries the chosen
 * locale. No AndroidX, no per-view string tables, and no restart of anything but the activity.
 *
 * <p>Applied where text is produced rather than in one global place, because there is no
 * {@code Application} subclass to hook: {@code MainActivity.attachBaseContext} covers every screen,
 * sheet and picker; {@code Tracker} wraps the contexts it hands to the widget renderer and to
 * {@link Notifier}, so a notification and the widget match the language the user chose instead of
 * silently falling back to the system locale.
 */
public final class Lang {

  /** Follow Android's own language. The default, and the only value a fresh install has. */
  public static final String SYSTEM = "system";

  private Lang() {
  }

  /** The locale a stored code asks for, or null when the app should follow Android. */
  public static Locale locale(String code) {
    if (code == null || code.length() == 0 || SYSTEM.equals(code)) return null;
    Locale locale = Locale.forLanguageTag(code);
    // An unparseable tag resolves to "und", which would render nothing; treat it as no override.
    return "und".equals(locale.toLanguageTag()) ? null : locale;
  }

  /** A context that resolves resources in the chosen language, or {@code base} when there is none. */
  public static Context wrap(Context base) {
    if (base == null) return null;
    Locale wanted = locale(Prefs.language(base));
    if (wanted == null) return base;
    Configuration current = base.getResources().getConfiguration();
    if (wanted.equals(current.getLocales().get(0))) return base;
    Configuration config = new Configuration(current);
    config.setLocale(wanted);
    return base.createConfigurationContext(config);
  }
}
