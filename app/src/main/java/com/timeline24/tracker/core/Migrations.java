package com.timeline24.tracker.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Schema migration chain for the persisted JSON payload.
 *
 * <p>History of the payload format:
 * <ul>
 *   <li><b>v1 (fixed index, never JSON)</b> — raw SharedPreferences keys ({@code v=1}):
 *   {@code phase} (0 WAITING / 1 TRACKING / 2 USER_LEFT), {@code active} (task index),
 *   {@code dayStart}, {@code nextMidnight}, {@code lastWall}, {@code lastElapsed},
 *   {@code c0..c4}. Migrated here from a plain string map so it is JVM-testable with fixtures;
 *   the app layer supplies the prefs as key/value strings.</li>
 *   <li><b>v2 (schema=2)</b> — JSON with schedule/state/history/presets. Days carry totals only.</li>
 *   <li><b>v3 (current)</b> — adds top-level {@code settings}, {@code state.segments},
 *   {@code state.segmentsLost}, {@code history[].segments}, {@code history[].totalsOnly}.</li>
 * </ul>
 *
 * <p>Every step is a pure {@code Map<String,Object>} transformation so fixtures exercise the
 * exact production path. A payload is only ever mutated forward; undecodable payloads are
 * quarantined by {@link StateStore}, never silently rewritten.
 */
public final class Migrations {

  public static final int SCHEMA_FIXED_INDEX = 1;
  public static final int SCHEMA_V2 = 2;
  public static final int SCHEMA_V3 = 3;
  public static final int CURRENT_SCHEMA = SCHEMA_V3;

  private Migrations() {}

  /** (id-or-null, startMs, endMs, kind) tuple for one segment. */
  static Object[] segmentToArray(Segments.Segment segment) {
    return new Object[] { segment.activityId, segment.startMs, segment.endMs, (long) segment.kind };
  }

  static Segments.Segment segmentFromArray(Object value) {
    if (!(value instanceof List)) return null;
    List<?> arr = (List<?>) value;
    if (arr.size() != 4) return null;
    Object id = arr.get(0);
    Long start = numberValue(arr.get(1));
    Long end = numberValue(arr.get(2));
    Long kind = numberValue(arr.get(3));
    if (start == null || end == null || kind == null) return null;
    Segments.Segment segment = new Segments.Segment();
    segment.activityId = id instanceof String ? (String) id : null;
    segment.startMs = start.longValue();
    segment.endMs = end.longValue();
    // Kind 0 (TRACKED) is 0 which collapses; tolerate both stored ints and missing (null).
    segment.kind = kind.intValue();
    if (segment.endMs < segment.startMs) return null;
    return segment;
  }

  static Long numberValue(Object value) {
    return value instanceof Number ? ((Number) value).longValue() : null;
  }

  /**
   * Migrates a parsed v2 payload to v3 in place. Unknown fields are preserved.
   * v2 days have totals only, so every legacy history record is marked totalsOnly.
   */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> migrateV2toV3(Map<String, Object> root) {
    if (root == null) throw new IllegalArgumentException("Empty v2 payload");
    Map<String, Object> settings = new LinkedHashMap<String, Object>();
    settings.put("dayMode", RoutineEngine.Settings.MODE_STRICT); // upgrades keep strict semantics
    settings.put("dayStartMinutes", 0L);
    settings.put("firstTaskId", RoutineEngine.SLEEP_ID);
    settings.put("fallbackTaskId", null);
    settings.put("retentionDays", 90L);
    root.put("settings", settings);

    Object stateValue = root.get("state");
    if (stateValue instanceof Map) {
      Map<String, Object> state = (Map<String, Object>) stateValue;
      if (!state.containsKey("segments")) state.put("segments", new ArrayList<Object>());
      if (!state.containsKey("segmentsLost")) state.put("segmentsLost", Boolean.FALSE);
    }
    Object historyValue = root.get("history");
    if (historyValue instanceof List) {
      for (Object entry : (List<Object>) historyValue) {
        if (!(entry instanceof Map)) continue;
        Map<String, Object> record = (Map<String, Object>) entry;
        if (!record.containsKey("segments")) record.put("segments", new ArrayList<Object>());
        // Legacy records never carried segment timestamps.
        record.put("totalsOnly", Boolean.TRUE);
      }
    }
    root.put("schema", (long) SCHEMA_V3);
    return root;
  }

  /**
   * Migrates a parsed payload of any known schema to the current schema.
   * Throws MiniJson.MiniJsonException for payloads that cannot be understood.
   */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> migrateToCurrent(Map<String, Object> root) {
    if (root == null) throw new MiniJson.MiniJsonException("Empty payload");
    long schema = MiniJson.longValue(root, "schema", 0L);
    if (schema == SCHEMA_V2) root = migrateV2toV3(root);
    else if (schema != SCHEMA_V3) {
      throw new MiniJson.MiniJsonException("Unsupported schema " + schema);
    }
    return root;
  }

  /**
   * One-shot conversion of the v1.2 fixed-index SharedPreferences layout into a fresh
   * Engine {@link RoutineEngine.Data}. The prefs are supplied as plain strings so this is
   * testable without Android; the app layer reads them once and then never touches v1 again.
   *
   * @return the migrated Data, or null when the map does not describe a v1 payload
   */
  public static RoutineEngine.Data fromLegacyFixedIndex(Map<String, String> prefs) {
    return fromLegacyFixedIndex(prefs, System.currentTimeMillis(), java.util.TimeZone.getDefault());
  }

  /** Parameterized overload so tests can pin the migration instant. */
  public static RoutineEngine.Data fromLegacyFixedIndex(Map<String, String> prefs, long now,
      java.util.TimeZone tz) {
    if (prefs == null) return null;
    String version = prefs.get("v");
    if (version == null || !version.equals("1")) return null;
    try {
      java.util.TimeZone zone = tz == null ? java.util.TimeZone.getDefault() : tz;
      RoutineEngine.Data data = new RoutineEngine.Data();
      data.schedule = RoutineEngine.defaultSchedule();
      RoutineEngine.State state = new RoutineEngine.State();
      int phase = parseInt(prefs.get("phase"), 0);
      if (phase == 1) state.phase = RoutineEngine.Phase.TRACKING;
      else if (phase == 2) state.phase = RoutineEngine.Phase.USER_LEFT;
      else state.phase = RoutineEngine.Phase.WAITING;
      if (state.phase == RoutineEngine.Phase.WAITING || parseLong(prefs.get("dayStart"), 0L) <= 0L) {
        // Nothing ever accrued before the legacy first day; migrate into an immediate-tracking
        // day, exactly like a fresh install (v1.2's midnight wait no longer exists).
        return RoutineEngine.freshData(now, zone);
      }
      String[] ids = { "walk", "study", "eat", "sleep", RoutineEngine.OTHER_ID };
      int oldActive = parseInt(prefs.get("active"), -1);
      state.activeId = oldActive >= 0 && oldActive < ids.length ? ids[oldActive] : null;
      state.dayStart = parseLong(prefs.get("dayStart"), 0L);
      long nextMidnight = parseLong(prefs.get("nextMidnight"), 0L);
      state.nextMidnight = nextMidnight > 0L ? nextMidnight
          : RoutineEngine.nextMidnight(now, zone);
      state.lastSettleWall = parseLong(prefs.get("lastWall"), now);
      state.lastSettleElapsed = parseLong(prefs.get("lastElapsed"), 0L);
      state.unresolvedUserLeft = state.phase == RoutineEngine.Phase.USER_LEFT;
      for (int i = 0; i < ids.length; i++) {
        long consumed = Math.max(0L, parseLong(prefs.get("c" + i), 0L));
        state.consumedMs.put(ids[i], consumed);
        state.splitPartIndex.put(ids[i], 0);
      }
      if (state.dayStart > 0L) {
        for (RoutineEngine.Task task : data.schedule.tasks) {
          RoutineEngine.DayTask snapshot = new RoutineEngine.DayTask();
          snapshot.id = task.id; snapshot.name = task.name; snapshot.icon = task.icon;
          snapshot.plannedMinutes = task.durationMinutes;
          state.dayTasks.add(snapshot);
        }
        // Days recorded before segments existed can never get a timeline.
        state.segmentsLost = true;
      }
      data.state = state;
      RoutineEngine.updateTodayRecord(data, zone);
      // The record written above is a legacy totals-only day; mark it as such.
      for (int i = 0; i < data.history.size(); i++) data.history.get(i).totalsOnly = true;
      return data;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static int parseInt(String value, int fallback) {
    if (value == null) return fallback;
    try { return Integer.parseInt(value.trim()); } catch (NumberFormatException e) { return fallback; }
  }

  private static long parseLong(String value, long fallback) {
    if (value == null) return fallback;
    try { return Long.parseLong(value.trim()); } catch (NumberFormatException e) { return fallback; }
  }
}
