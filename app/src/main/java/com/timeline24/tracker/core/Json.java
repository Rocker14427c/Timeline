package com.timeline24.tracker.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal, dependency-free JSON parser/writer (RFC 8259 subset).
 *
 * <p>Exists so the persistence codec and its migration fixtures are JVM-testable:
 * {@code android.jar}'s {@code org.json} classes are compile-time stubs and cannot run
 * off-device. Values map to {@link String}, {@link Long}, {@link Double}, {@link Boolean},
 * {@code null}, {@code Map<String,Object>} and {@code List<Object>}.
 */
public final class Json {

  private Json() {}

  // ---------------------------------------------------------------- writing

  public static String write(Object value) {
    StringBuilder out = new StringBuilder();
    writeValue(value, out);
    return out.toString();
  }

  private static void writeValue(Object value, StringBuilder out) {
    if (value == null) { out.append("null"); return; }
    if (value instanceof String) { writeString((String) value, out); return; }
    if (value instanceof Boolean) { out.append(((Boolean) value).booleanValue() ? "true" : "false"); return; }
    if (value instanceof Double || value instanceof Float) {
      double d = ((Number) value).doubleValue();
      if (Double.isNaN(d) || Double.isInfinite(d)) out.append("null");
      else out.append(trimNumber(d));
      return;
    }
    if (value instanceof Number) { out.append(((Number) value).longValue()); return; }
    if (value instanceof Map) {
      out.append('{');
      boolean first = true;
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        if (!first) out.append(',');
        first = false;
        writeString(String.valueOf(entry.getKey()), out);
        out.append(':');
        writeValue(entry.getValue(), out);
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
        writeValue(item, out);
      }
      out.append(']');
      return;
    }
    writeString(String.valueOf(value), out);
  }

  private static String trimNumber(double d) {
    long asLong = (long) d;
    return asLong == d ? String.valueOf(asLong) : String.valueOf(d);
  }

  private static void writeString(String value, StringBuilder out) {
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
          if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
          else out.append(c);
      }
    }
    out.append('"');
  }

  // ---------------------------------------------------------------- parsing

  /** @throws JsonException on malformed input. */
  public static Object parse(String text) {
    if (text == null) throw new JsonException("null input");
    Parser parser = new Parser(text);
    Object value = parser.parseValue();
    parser.skipWhitespace();
    if (!parser.atEnd()) throw new JsonException("trailing characters at " + parser.pos);
    return value;
  }

  /** @throws JsonException if the text is not a JSON object. */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> parseObject(String text) {
    Object value = parse(text);
    if (!(value instanceof Map)) throw new JsonException("not a JSON object");
    return (Map<String, Object>) value;
  }

  public static final class JsonException extends RuntimeException {
    public JsonException(String message) { super(message); }
  }

  /** Convenience accessors tolerant of Long/Double representations. */
  public static long asLong(Object value, long fallback) {
    if (value instanceof Number) return ((Number) value).longValue();
    try { return Long.parseLong(String.valueOf(value)); } catch (Exception e) { return fallback; }
  }

  public static int asInt(Object value, int fallback) {
    long v = asLong(value, fallback);
    return v < Integer.MIN_VALUE || v > Integer.MAX_VALUE ? fallback : (int) v;
  }

  public static boolean asBoolean(Object value, boolean fallback) {
    if (value instanceof Boolean) return ((Boolean) value).booleanValue();
    if ("true".equals(value)) return true;
    if ("false".equals(value)) return false;
    return fallback;
  }

  public static String asString(Object value, String fallback) {
    return value instanceof String ? (String) value : fallback;
  }

  private static final class Parser {
    final String text;
    int pos;

    Parser(String text) { this.text = text; }

    boolean atEnd() { return pos >= text.length(); }

    void skipWhitespace() {
      while (pos < text.length()) {
        char c = text.charAt(pos);
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
        else break;
      }
    }

    char peek() {
      if (atEnd()) throw new JsonException("unexpected end of input");
      return text.charAt(pos);
    }

    char next() {
      char c = peek();
      pos++;
      return c;
    }

    void expect(char c) {
      char got = next();
      if (got != c) throw new JsonException("expected '" + c + "' got '" + got + "' at " + (pos - 1));
    }

    Object parseValue() {
      skipWhitespace();
      char c = peek();
      switch (c) {
        case '{': return parseObject();
        case '[': return parseArray();
        case '"': return parseString();
        case 't': expectWord("true"); return Boolean.TRUE;
        case 'f': expectWord("false"); return Boolean.FALSE;
        case 'n': expectWord("null"); return null;
        default: return parseNumber();
      }
    }

    void expectWord(String word) {
      if (!text.startsWith(word, pos)) throw new JsonException("invalid literal at " + pos);
      pos += word.length();
    }

    Map<String, Object> parseObject() {
      expect('{');
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      skipWhitespace();
      if (peek() == '}') { pos++; return map; }
      while (true) {
        skipWhitespace();
        String key = parseString();
        skipWhitespace();
        expect(':');
        map.put(key, parseValue());
        skipWhitespace();
        char c = next();
        if (c == '}') return map;
        if (c != ',') throw new JsonException("expected ',' or '}' at " + (pos - 1));
      }
    }

    List<Object> parseArray() {
      expect('[');
      List<Object> list = new ArrayList<Object>();
      skipWhitespace();
      if (peek() == ']') { pos++; return list; }
      while (true) {
        list.add(parseValue());
        skipWhitespace();
        char c = next();
        if (c == ']') return list;
        if (c != ',') throw new JsonException("expected ',' or ']' at " + (pos - 1));
      }
    }

    String parseString() {
      expect('"');
      StringBuilder out = new StringBuilder();
      while (true) {
        char c = next();
        if (c == '"') return out.toString();
        if (c == '\\') {
          char escape = next();
          switch (escape) {
            case '"': out.append('"'); break;
            case '\\': out.append('\\'); break;
            case '/': out.append('/'); break;
            case 'b': out.append('\b'); break;
            case 'f': out.append('\f'); break;
            case 'n': out.append('\n'); break;
            case 'r': out.append('\r'); break;
            case 't': out.append('\t'); break;
            case 'u':
              if (pos + 4 > text.length()) throw new JsonException("bad \\u escape");
              String hex = text.substring(pos, pos + 4);
              pos += 4;
              try { out.append((char) Integer.parseInt(hex, 16)); }
              catch (NumberFormatException e) { throw new JsonException("bad \\u escape: " + hex); }
              break;
            default: throw new JsonException("bad escape '\\" + escape + "'");
          }
        } else if (c < 0x20) {
          throw new JsonException("unescaped control character in string");
        } else {
          out.append(c);
        }
      }
    }

    Object parseNumber() {
      int start = pos;
      if (peek() == '-') pos++;
      boolean isDouble = false;
      while (!atEnd()) {
        char c = text.charAt(pos);
        if (c >= '0' && c <= '9') pos++;
        else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') { isDouble = true; pos++; }
        else break;
      }
      String token = text.substring(start, pos);
      try {
        return isDouble ? (Object) Double.valueOf(token) : (Object) Long.valueOf(token);
      } catch (NumberFormatException e) {
        throw new JsonException("invalid number '" + token + "'");
      }
    }
  }
}
