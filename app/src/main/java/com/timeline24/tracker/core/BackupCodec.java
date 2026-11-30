package com.timeline24.tracker.core;

/**
 * Wraps the persisted state payload in a portable backup document and reads it back.
 *
 * <p>Deliberately plain string handling rather than {@code org.json}: the envelope is a thin
 * wrapper around the schema payload that {@code RoutineCodec} already produces, so this class
 * compiles and runs on a bare JVM. That keeps the export/import contract under test in
 * {@code tools/tests} alongside the engine rules it must never corrupt.
 *
 * <p>{@link #read(String)} accepts both the envelope and a bare payload, so a file written
 * directly from the state store by any earlier version still restores.
 */
public final class BackupCodec {

  /** Identifies the document so an unrelated JSON file is rejected rather than mis-decoded. */
  public static final String FORMAT = "24h-tracker-backup";
  public static final int ENVELOPE = 1;
  private static final String APP_LABEL = "24H Activity Tracker";

  /** A parsed backup document. {@code payload} is the schema JSON handed to RoutineCodec. */
  public static final class Info {
    public final String payload;
    public final String version;
    public final long exportedAt;
    public final String timeZoneId;
    public final int days;
    /** True when the file was a bare payload with no metadata. */
    public final boolean bare;

    Info(String payload, String version, long exportedAt, String timeZoneId, int days,
        boolean bare) {
      this.payload = payload;
      this.version = version;
      this.exportedAt = exportedAt;
      this.timeZoneId = timeZoneId;
      this.days = days;
      this.bare = bare;
    }
  }

  private BackupCodec() {}

  /**
   * Builds the backup document. {@code payload} must already be a complete JSON object; it is
   * embedded verbatim so re-importing reproduces exactly what was exported.
   */
  public static String wrap(String versionName, long exportedAt, String timeZoneId, int dayCount,
      String payload) {
    StringBuilder out = new StringBuilder((payload == null ? 0 : payload.length()) + 256);
    out.append('{');
    out.append("\"format\":").append(quote(FORMAT)).append(',');
    out.append("\"envelope\":").append(ENVELOPE).append(',');
    out.append("\"app\":").append(quote(APP_LABEL)).append(',');
    out.append("\"version\":").append(quote(versionName)).append(',');
    out.append("\"exportedAt\":").append(exportedAt).append(',');
    out.append("\"timeZone\":").append(quote(timeZoneId)).append(',');
    out.append("\"days\":").append(Math.max(0, dayCount)).append(',');
    out.append("\"state\":").append(payload == null || payload.trim().isEmpty() ? "null" : payload);
    out.append('}');
    return out.toString();
  }

  /** The payload of a backup document, or {@code null} when the file is not one. */
  public static String unwrap(String document) {
    Info info = read(document);
    return info == null ? null : info.payload;
  }

  /** Parses metadata and payload. Returns {@code null} for anything that is not a backup. */
  public static Info read(String document) {
    if (document == null) return null;
    String text = document.trim();
    if (text.length() < 2 || text.charAt(0) != '{') return null;

    int key = indexOfKey(text, "state");
    if (key < 0) {
      // No envelope: accept a bare payload, which is what the state store itself holds.
      return looksLikePayload(text) ? new Info(text, null, 0L, null, 0, true) : null;
    }
    int colon = text.indexOf(':', key);
    if (colon < 0) return null;
    int start = colon + 1;
    while (start < text.length() && Character.isWhitespace(text.charAt(start))) start++;
    if (start >= text.length()) return null;
    if (text.regionMatches(start, "null", 0, 4)) return null;
    String payload = extractObject(text, start);
    if (payload == null || !looksLikePayload(payload)) return null;
    return new Info(payload, stringField(text, "version"), longField(text, "exportedAt"),
        stringField(text, "timeZone"), (int) longField(text, "days"), false);
  }

  /** True when the JSON text carries the markers of a tracker payload rather than some other file. */
  public static boolean looksLikePayload(String text) {
    if (text == null) return false;
    return indexOfKey(text, "schema") >= 0 && indexOfKey(text, "schedule") >= 0;
  }

  // ------------------------------------------------------------------ scanning

  /** Index just past {@code "key":}, or -1. Skips occurrences inside string literals. */
  private static int indexOfKey(String text, String key) {
    boolean inString = false;
    boolean escaped = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (escaped) {
        escaped = false;
        continue;
      }
      if (c == '\\') {
        escaped = inString;
        continue;
      }
      if (c == '"') {
        if (!inString && text.regionMatches(i, "\"" + key + "\"", 0, key.length() + 2)) {
          int colon = text.indexOf(':', i + key.length() + 2);
          if (colon >= 0) return colon + 1;
        }
        inString = !inString;
      }
    }
    return -1;
  }

  /** The balanced JSON object starting at {@code start}, or {@code null} when unbalanced. */
  private static String extractObject(String text, int start) {
    if (start >= text.length() || text.charAt(start) != '{') return null;
    int depth = 0;
    boolean inString = false;
    boolean escaped = false;
    for (int i = start; i < text.length(); i++) {
      char c = text.charAt(i);
      if (escaped) {
        escaped = false;
        continue;
      }
      if (c == '\\') {
        escaped = inString;
        continue;
      }
      if (c == '"') {
        inString = !inString;
        continue;
      }
      if (inString) continue;
      if (c == '{') depth++;
      else if (c == '}') {
        depth--;
        if (depth == 0) return text.substring(start, i + 1);
        if (depth < 0) return null;
      }
    }
    return null;
  }

  private static String stringField(String text, String key) {
    int at = indexOfKey(text, key);
    if (at < 0) return null;
    while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
    if (at >= text.length() || text.charAt(at) != '"') return null;
    StringBuilder out = new StringBuilder();
    for (int i = at + 1; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\\' && i + 1 < text.length()) {
        char next = text.charAt(++i);
        if (next == 'n') out.append('\n');
        else if (next == 't') out.append('\t');
        else if (next == 'r') out.append('\r');
        else if (next == 'u' && i + 4 < text.length()) {
          try {
            out.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16));
            i += 4;
          } catch (RuntimeException ignored) {
            out.append(next);
          }
        } else out.append(next);
        continue;
      }
      if (c == '"') return out.toString();
      out.append(c);
    }
    return null;
  }

  private static long longField(String text, String key) {
    int at = indexOfKey(text, key);
    if (at < 0) return 0L;
    while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
    int end = at;
    if (end < text.length() && (text.charAt(end) == '-' || text.charAt(end) == '+')) end++;
    while (end < text.length() && Character.isDigit(text.charAt(end))) end++;
    if (end == at || (end == at + 1 && !Character.isDigit(text.charAt(at)))) return 0L;
    try {
      return Long.parseLong(text.substring(at, end));
    } catch (RuntimeException ignored) {
      return 0L;
    }
  }

  private static String quote(String value) {
    StringBuilder out = new StringBuilder((value == null ? 0 : value.length()) + 2);
    out.append('"');
    if (value != null) {
      for (int i = 0; i < value.length(); i++) {
        char c = value.charAt(i);
        switch (c) {
          case '"': out.append("\\\""); break;
          case '\\': out.append("\\\\"); break;
          case '\n': out.append("\\n"); break;
          case '\r': out.append("\\r"); break;
          case '\t': out.append("\\t"); break;
          default:
            if (c < 0x20) out.append(String.format(java.util.Locale.US, "\\u%04x", (int) c));
            else out.append(c);
        }
      }
    }
    out.append('"');
    return out.toString();
  }
}
