package com.timeline24.tracker.core;

import java.util.Locale;

/** Time formatting helpers shared by the widget renderer (pure Java, JVM-testable). */
public final class Fmt {

  private static final long HOUR = 3_600_000L;
  private static final long MINUTE = 60_000L;

  private Fmt() {}

  /** 19_200_000 → "5h 20m"; 3_600_000 → "1h"; 600_000 → "10m"; 0 → "0m". */
  public static String hm(long ms) {
    if (ms < 0) ms = 0;
    long h = ms / HOUR;
    long m = (ms % HOUR) / MINUTE;
    if (h == 0) return m + "m";
    if (m == 0) return h + "h";
    return h + "h " + m + "m";
  }

  /** "5h 20m / 15h" */
  public static String used(long consumed, long limit) {
    return hm(consumed) + " / " + hm(limit);
  }

  /** "9h 40m remaining" */
  public static String remaining(long remaining) {
    return hm(remaining) + " remaining";
  }

  /** "Starts in 08h 25m" (zero-padded, matching the spec example). */
  public static String countdown(long deltaMs) {
    if (deltaMs < 0) deltaMs = 0;
    long max = 23 * HOUR + 59 * MINUTE + 59_000L;
    if (deltaMs > max) deltaMs = 23 * HOUR + 59 * MINUTE;
    long h = deltaMs / HOUR;
    long m = (deltaMs % HOUR) / MINUTE;
    return String.format(Locale.US, "Starts in %02dh %02dm", h, m);
  }

  /** "5:58:14" (H:MM:SS, hour not zero-padded) — the widget header clock. */
  public static String hms(long ms) {
    if (ms < 0) ms = 0;
    long total = ms / 1000L;
    long h = total / 3600L;
    long m = (total % 3600L) / 60L;
    long s = total % 60L;
    if (h > 0L) {
      return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
    }
    return String.format(Locale.US, "%02d:%02d", m, s);
  }

  /** Boundary minute (0..1439) → "00:00" / "06:30". */
  public static String minuteOfDay(int minute) {
    if (minute < 0) minute = 0;
    if (minute > 1439) minute = 1439;
    return String.format(Locale.US, "%02d:%02d", minute / 60, minute % 60);
  }
}
