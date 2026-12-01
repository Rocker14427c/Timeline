package com.timeline24.tracker.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal, correct JSON reader/writer used by the local codec and backup export.
 *
 * <p>The Android runtime ships org.json, but the engine and its migration framework are
 * Android-free and unit-tested on the JVM, so the codec cannot depend on it. This parser
 * is strict (rejects trailing garbage, bare keys, single quotes) and total (every input
 * either parses or throws {@link MiniJsonException}); numbers parse as {@code Long} when
 * they fit, else {@code Double}. Objects preserve insertion order.
 */
public final class MiniJson {

  public static final class MiniJsonException extends RuntimeException {
    public MiniJsonException(String message) { super(message); }
  }

  private MiniJson() {}

  // ------------------------------------------------------------------ public API

  /** Parses a JSON document. Returns Map/List/String/Long/Double/Boolean or null. */
  public static Object parse(String text) {
    if (text == null) throw new MiniJsonException("No JSON text");
    Parser parser = new Parser(text);
    Object value = parser.parseValue();
    parser.skipWhitespace();
    if (!parser.atEnd()) throw parser.error("Trailing content after JSON value");
    return value;
  }

  /** Serializes a value produced by {@link #parse} or built from Maps/Lists/primitives. */
  public static String stringify(Object value) {
    StringBuilder out = new StringBuilder();
    writeValue(out, value);
    return out.toString();
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> asObject(Object value) {
    if (!(value instanceof Map)) throw new MiniJsonException("Expected a JSON object");
    return (Map<String, Object>) value;
  }

  @SuppressWarnings("unchecked")
  public static List<Object> asArray(Object value) {
    if (!(value instanceof List)) throw new MiniJsonException("Expected a JSON array");
    return (List<Object>) value;
  }

  public static boolean has(Map<String, Object> object, String key) {
    return object != null && object.containsKey(key);
  }

  public static Map<String, Object> objectOrNull(Map<String, Object> object, String key) {
    Object value = object == null ? null : object.get(key);
    return value instanceof Map ? asObject(value) : null;
  }

  public static List<Object> arrayOrNull(Map<String, Object> object, String key) {
    Object value = object == null ? null : object.get(key);
    return value instanceof List ? asArray(value) : null;
  }

  public static String string(Map<String, Object> object, String key, String fallback) {
    Object value = object == null ? null : object.get(key);
    return value instanceof String ? (String) value : fallback;
  }

  public static String stringOrNull(Map<String, Object> object, String key) {
    Object value = object == null ? null : object.get(key);
    return value instanceof String ? (String) value : null;
  }

  public static long longValue(Map<String, Object> object, String key, long fallback) {
    Object value = object == null ? null : object.get(key);
    if (value instanceof Number) return ((Number) value).longValue();
    if (value instanceof Boolean) return ((Boolean) value) ? 1L : 0L;
    return fallback;
  }

  public static int intValue(Map<String, Object> object, String key, int fallback) {
    Object value = object == null ? null : object.get(key);
    if (value instanceof Number) return ((Number) value).intValue();
    if (value instanceof Boolean) return ((Boolean) value) ? 1 : 0;
    return fallback;
  }

  public static boolean boolValue(Map<String, Object> object, String key, boolean fallback) {
    Object value = object == null ? null : object.get(key);
    if (value instanceof Boolean) return (Boolean) value;
    if (value instanceof Number) return ((Number) value).intValue() != 0;
    return fallback;
  }

  /** New empty object preserving insertion order. */
  public static LinkedHashMap<String, Object> newObject() {
    return new LinkedHashMap<String, Object>();
  }

  // ------------------------------------------------------------------ writer

  private static void writeValue(StringBuilder out, Object value) {
    if (value == null) { out.append("null"); return; }
    if (value instanceof Map) {
      out.append('{');
      boolean first = true;
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        if (!first) out.append(',');
        first = false;
        writeString(out, String.valueOf(entry.getKey()));
        out.append(':');
        writeValue(out, entry.getValue());
      }
      out.append('}');
      return;
    }
    if (value instanceof List) {
      out.append('[');
      boolean first = true;
      for (Object item : (List<?>) value) {
        if (!first) out.append(',');
        first = false;
        writeValue(out, item);
      }
      out.append(']');
      return;
    }
    if (value instanceof String) { writeString(out, (String) value); return; }
    if (value instanceof Boolean) { out.append(value); return; }
    if (value instanceof Number) {
      Number number = (Number) value;
      double d = number.doubleValue();
      if (d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
        out.append(number.longValue());
      } else {
        out.append(Double.toString(d));
      }
      return;
    }
    throw new MiniJsonException("Unsupported value type: " + value.getClass().getName());
  }

  private static void writeString(StringBuilder out, String value) {
    out.append('"');
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"': out.append("\\\""); break;
        case '\\': out.append("\\\\"); break;
        case '\b': out.append("\\b"); break;
        case '\f': out.append("\\f"); break;
        case '\n': out.append("\\n"); break;
        case '\r': out.append("\\r"); break;
        case '\t': out.append("\\t"); break;
        default:
          if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
      }
    }
    out.append('"');
  }

  // ------------------------------------------------------------------ parser

  private static final class Parser {
    private final String text;
    private int pos;

    Parser(String text) { this.text = text; }

    boolean atEnd() { return pos >= text.length(); }

    void skipWhitespace() {
      while (pos < text.length()) {
        char c = text.charAt(pos);
        if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++; else break;
      }
    }

    MiniJsonException error(String message) {
      return new MiniJsonException(message + " (at offset " + pos + ")");
    }

    Object parseValue() {
      skipWhitespace();
      if (atEnd()) throw error("Unexpected end of JSON");
      char c = text.charAt(pos);
      switch (c) {
        case '{': return parseObject();
        case '[': return parseArray();
        case '"': return parseString();
        case 't': expect("true"); return Boolean.TRUE;
        case 'f': expect("false"); return Boolean.FALSE;
        case 'n': expect("null"); return null;
        default:
          if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
          throw error("Unexpected character '" + c + "'");
      }
    }

    private void expect(String literal) {
      if (text.startsWith(literal, pos)) { pos += literal.length(); return; }
      throw error("Expected '" + literal + "'");
    }

    private Map<String, Object> parseObject() {
      pos++; // '{'
      LinkedHashMap<String, Object> out = new LinkedHashMap<String, Object>();
      skipWhitespace();
      if (!atEnd() && text.charAt(pos) == '}') { pos++; return out; }
      while (true) {
        skipWhitespace();
        if (atEnd() || text.charAt(pos) != '"') throw error("Expected object key");
        String key = parseString();
        skipWhitespace();
        if (atEnd() || text.charAt(pos) != ':') throw error("Expected ':' after object key");
        pos++;
        Object value = parseValue();
        out.put(key, value);
        skipWhitespace();
        if (atEnd()) throw error("Unterminated object");
        char c = text.charAt(pos);
        if (c == ',') { pos++; continue; }
        if (c == '}') { pos++; return out; }
        throw error("Expected ',' or '}' in object");
      }
    }

    private List<Object> parseArray() {
      pos++; // '['
      ArrayList<Object> out = new ArrayList<Object>();
      skipWhitespace();
      if (!atEnd() && text.charAt(pos) == ']') { pos++; return out; }
      while (true) {
        out.add(parseValue());
        skipWhitespace();
        if (atEnd()) throw error("Unterminated array");
        char c = text.charAt(pos);
        if (c == ',') { pos++; continue; }
        if (c == ']') { pos++; return out; }
        throw error("Expected ',' or ']' in array");
      }
    }

    private String parseString() {
      pos++; // '"'
      StringBuilder out = new StringBuilder();
      while (true) {
        if (atEnd()) throw error("Unterminated string");
        char c = text.charAt(pos++);
        if (c == '"') return out.toString();
        if (c == '\\') {
          if (atEnd()) throw error("Unterminated escape");
          char esc = text.charAt(pos++);
          switch (esc) {
            case '"': out.append('"'); break;
            case '\\': out.append('\\'); break;
            case '/': out.append('/'); break;
            case 'b': out.append('\b'); break;
            case 'f': out.append('\f'); break;
            case 'n': out.append('\n'); break;
            case 'r': out.append('\r'); break;
            case 't': out.append('\t'); break;
            case 'u': appendUnicodeEscape(out); break;
            default: throw error("Invalid escape '\\" + esc + "'");
          }
        } else {
          if (c < 0x20) throw error("Unescaped control character in string");
          out.append(c);
        }
      }
    }

    private void appendUnicodeEscape(StringBuilder out) {
      int hi = readHex4();
      if (hi >= 0xD800 && hi <= 0xDBFF) {
        if (pos + 1 < text.length() && text.charAt(pos) == '\\' && text.charAt(pos + 1) == 'u') {
          pos += 2;
          int lo = readHex4();
          if (lo < 0xDC00 || lo > 0xDFFF) throw error("Invalid low surrogate");
          out.append((char) hi).append((char) lo);
          return;
        }
        throw error("Unpaired high surrogate");
      }
      if (hi >= 0xDC00 && hi <= 0xDFFF) throw error("Unpaired low surrogate");
      out.append((char) hi);
    }

    private int readHex4() {
      if (pos + 4 > text.length()) throw error("Truncated \\u escape");
      int value = 0;
      for (int i = 0; i < 4; i++) {
        char c = text.charAt(pos++);
        int digit = Character.digit(c, 16);
        if (digit < 0) throw error("Invalid hex digit in \\u escape");
        value = (value << 4) | digit;
      }
      return value;
    }

    private Object parseNumber() {
      int start = pos;
      if (text.charAt(pos) == '-') pos++;
      boolean any = false;
      while (!atEnd() && Character.isDigit(text.charAt(pos))) { pos++; any = true; }
      boolean fraction = false;
      if (!atEnd() && text.charAt(pos) == '.') {
        fraction = true; pos++;
        boolean fracAny = false;
        while (!atEnd() && Character.isDigit(text.charAt(pos))) { pos++; fracAny = true; }
        if (!fracAny) throw error("Expected digits after decimal point");
      }
      if (!atEnd() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
        fraction = true; pos++;
        if (!atEnd() && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) pos++;
        boolean expAny = false;
        while (!atEnd() && Character.isDigit(text.charAt(pos))) { pos++; expAny = true; }
        if (!expAny) throw error("Expected exponent digits");
      }
      if (!any) throw error("Expected digits");
      String raw = text.substring(start, pos);
      try {
        if (!fraction) {
          long asLong = Long.parseLong(raw);
          return asLong;
        }
        return Double.parseDouble(raw);
      } catch (NumberFormatException e) {
        return Double.parseDouble(raw);
      }
    }
  }
}
