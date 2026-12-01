package com.timeline24.tracker;

import com.timeline24.tracker.core.Json;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.RoutineEngine.Preset;
import com.timeline24.tracker.core.RoutineEngine.Schedule;
import com.timeline24.tracker.core.RoutineEngine.Segment;
import com.timeline24.tracker.core.RoutineEngine.Settings;
import com.timeline24.tracker.core.RoutineEngine.State;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Versioned JSON codec for the local tracker record, plus the schema-migration framework.
 *
 * <p>Schema history:
 * <ul>
 *   <li>v1.2 fixed-index SharedPreferences (no "payload" key) — migrated by
 *       {@link #migrateLegacyV12}; fixtures in {@code tools/tests/CodecMigrationTest}.</li>
 *   <li>Schema 2 — the v1.3 payload ({@code RoutineCodec} with {@code org.json}); decoded by
 *       {@link #decode} and upgraded to schema 3 in memory.</li>
 *   <li>Schema 3 — current: settings (day mode / day start / roles / retention), segment log,
 *       archived tasks, per-task custom colour and icon key.</li>
 * </ul>
 *
 * <p>Pure Java (built on {@link core.Json}) so the codec and its migrations are JVM-testable.
 */
public final class RoutineCodec {
  static final int SCHEMA = 3;
  static final int SCHEMA_MIN = 2;

  private RoutineCodec() {}

  // ---------------------------------------------------------------- encoding

  public static String encode(Data data) {
    Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
    root.put("schema", (long) SCHEMA);
    root.put("retiredMinutes", (long) data.retiredMinutes);
    root.put("settings", settingsToJson(data.settings));
    root.put("schedule", scheduleToJson(data.schedule));
    root.put("state", stateToJson(data.state));
    List<Object> history = new ArrayList<Object>();
    for (DailyRecord record : data.history) history.add(recordToJson(record));
    root.put("history", history);
    List<Object> presets = new ArrayList<Object>();
    for (Preset preset : data.presets) {
      Map<String, Object> p = new java.util.LinkedHashMap<String, Object>();
      p.put("name", preset.name);
      p.put("schedule", scheduleToJson(preset.schedule));
      presets.add(p);
    }
    root.put("presets", presets);
    List<Object> archived = new ArrayList<Object>();
    for (Task task : data.archived) archived.add(taskToJson(task));
    root.put("archived", archived);
    return Json.write(root);
  }

  // ---------------------------------------------------------------- decoding

  /** Decodes schema 2 or 3; returns null for anything undecodable (never throws). */
  public static Data decode(String encoded) {
    if (encoded == null || encoded.length() == 0) return null;
    try {
      Map<String, Object> root = Json.parseObject(encoded);
      int schema = Json.asInt(root.get("schema"), 0);
      if (schema < SCHEMA_MIN || schema > SCHEMA) return null;
      Data data = new Data();
      data.schedule = scheduleFromJson(map(root.get("schedule")));
      data.state = stateFromJson(map(root.get("state")));
      data.retiredMinutes = Math.max(0, Json.asInt(root.get("retiredMinutes"), 0));
      // Schema 2 has no settings block: defaults reproduce v1.3 semantics.
      Map<String, Object> settings = map(root.get("settings"));
      data.settings = settings == null ? new Settings() : settingsFromJson(settings);
      List<Object> history = list(root.get("history"));
      if (history != null) {
        for (Object value : history) {
          Map<String, Object> item = map(value);
          if (item != null) data.history.add(recordFromJson(item));
        }
      }
      List<Object> presets = list(root.get("presets"));
      if (presets != null) {
        for (Object value : presets) {
          Map<String, Object> item = map(value);
          if (item == null) continue;
          Preset p = new Preset();
          p.name = Json.asString(item.get("name"), "");
          Map<String, Object> schedule = map(item.get("schedule"));
          if (schedule != null && p.name.length() > 0) {
            p.schedule = scheduleFromJson(schedule);
            data.presets.add(p);
          }
        }
      }
      List<Object> archived = list(root.get("archived"));
      if (archived != null) {
        for (Object value : archived) {
          Map<String, Object> item = map(value);
          if (item != null) data.archived.add(taskFromJson(item));
        }
      }
      if (!RoutineEngine.validSchedule(data)) return null;
      if (data.state.nextMidnight <= 0L) return null;
      return data;
    } catch (Throwable t) {
      return null;
    }
  }

  /** True when {@link #decode} would accept the payload (PayloadStore decoder hook). */
  public static boolean accepts(String payload) {
    return decode(payload) != null;
  }

  // ---------------------------------------------------------------- migrations

  /**
   * One-time migration from the fixed-index v1.2 SharedPreferences record. Returns null when
   * the map is not a v1.2 record. Keeps all elapsed time and anchors, as v1.3 did.
   */
  public static Data migrateLegacyV12(Map<String, Object> prefs) {
    if (prefs == null || prefs.containsKey("payload")
        || Json.asInt(prefs.get("v"), 0) != 1) return null;
    try {
      long now = System.currentTimeMillis();
      java.util.TimeZone tz = java.util.TimeZone.getDefault();
      Data data = new Data();
      data.schedule = RoutineEngine.defaultSchedule();
      State state = new State();
      int phase = Json.asInt(prefs.get("phase"), 0);
      if (phase == 1) state.phase = RoutineEngine.Phase.TRACKING;
      else if (phase == 2) state.phase = RoutineEngine.Phase.USER_LEFT;
      else state.phase = RoutineEngine.Phase.WAITING;
      String[] ids = { "walk", "study", "eat", "sleep", RoutineEngine.OTHER_ID };
      int oldActive = Json.asInt(prefs.get("active"), -1);
      state.activeId = oldActive >= 0 && oldActive < ids.length ? ids[oldActive] : null;
      state.dayStart = Json.asLong(prefs.get("dayStart"), 0L);
      state.nextMidnight = Json.asLong(prefs.get("nextMidnight"),
          RoutineEngine.nextMidnight(now, tz));
      state.lastSettleWall = Json.asLong(prefs.get("lastWall"), now);
      state.lastSettleElapsed = Json.asLong(prefs.get("lastElapsed"), 0L);
      state.unresolvedUserLeft = state.phase == RoutineEngine.Phase.USER_LEFT;
      for (int i = 0; i < ids.length; i++) {
        long consumed = Math.max(0L, Json.asLong(prefs.get("c" + i), 0L));
        state.consumedMs.put(ids[i], consumed);
        state.splitPartIndex.put(ids[i], 0);
      }
      if (state.dayStart > 0L) {
        for (Task task : data.schedule.tasks) {
          DayTask snapshot = new DayTask();
          snapshot.id = task.id; snapshot.name = task.name; snapshot.icon = task.icon;
          snapshot.plannedMinutes = task.durationMinutes;
          state.dayTasks.add(snapshot);
        }
      }
      data.state = state;
      RoutineEngine.updateTodayRecord(data, tz);
      return data;
    } catch (Throwable t) {
      return null;
    }
  }

  // ---------------------------------------------------------------- settings

  private static Map<String, Object> settingsToJson(Settings settings) {
    Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
    out.put("dayMode", (long) settings.dayMode);
    out.put("dayStartMinutes", (long) settings.dayStartMinutes);
    out.put("firstActivityId", settings.firstActivityId);
    out.put("retentionDays", (long) settings.retentionDays);
    return out;
  }

  private static Settings settingsFromJson(Map<String, Object> in) {
    Settings s = new Settings();
    int mode = Json.asInt(in.get("dayMode"), RoutineEngine.MODE_STRICT_BUDGET);
    s.dayMode = mode == RoutineEngine.MODE_FLEXIBLE_LOG
        ? RoutineEngine.MODE_FLEXIBLE_LOG : RoutineEngine.MODE_STRICT_BUDGET;
    s.dayStartMinutes = Math.max(0, Math.min(1439, Json.asInt(in.get("dayStartMinutes"), 0)));
    Object first = in.get("firstActivityId");
    s.firstActivityId = first == null ? null : Json.asString(first, null);
    int retention = Json.asInt(in.get("retentionDays"), 30);
    s.retentionDays = retention == 0 ? 0 : retention == 90 ? 90 : retention == 365 ? 365 : 30;
    return s;
  }

  // ---------------------------------------------------------------- schedule

  private static Map<String, Object> scheduleToJson(Schedule schedule) {
    Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
    out.put("otherId", schedule.otherId);
    List<Object> tasks = new ArrayList<Object>();
    for (Task task : schedule.tasks) tasks.add(taskToJson(task));
    out.put("tasks", tasks);
    return out;
  }

  private static Map<String, Object> taskToJson(Task task) {
    Map<String, Object> t = new java.util.LinkedHashMap<String, Object>();
    t.put("id", task.id);
    t.put("name", task.name);
    t.put("icon", (long) task.icon);
    t.put("iconKey", task.iconKey);
    t.put("color", (long) task.color);
    t.put("duration", (long) task.durationMinutes);
    t.put("interval", (long) task.intervalMinutes);
    t.put("automaticTransitions", task.automaticTransitions);
    List<Object> parts = new ArrayList<Object>();
    if (task.partsMinutes != null) for (int part : task.partsMinutes) parts.add((long) part);
    t.put("parts", parts);
    return t;
  }

  private static Schedule scheduleFromJson(Map<String, Object> in) {
    Schedule schedule = new Schedule();
    schedule.otherId = Json.asString(in.get("otherId"), RoutineEngine.OTHER_ID);
    List<Object> tasks = list(in.get("tasks"));
    if (tasks == null) throw new Json.JsonException("Missing tasks");
    for (Object value : tasks) {
      Map<String, Object> item = map(value);
      if (item == null) continue;
      schedule.tasks.add(taskFromJson(item));
    }
    return schedule;
  }

  private static Task taskFromJson(Map<String, Object> in) {
    String id = Json.asString(in.get("id"), "");
    String name = Json.asString(in.get("name"), "");
    int duration = Json.asInt(in.get("duration"), 1);
    Task task = new Task(id, name, Json.asInt(in.get("icon"), 4), duration);
    Object iconKey = in.get("iconKey");
    task.iconKey = iconKey == null ? null : Json.asString(iconKey, null);
    task.color = Json.asInt(in.get("color"), 0);
    task.intervalMinutes = Json.asInt(in.get("interval"), 0);
    task.automaticTransitions = Json.asBoolean(in.get("automaticTransitions"), false);
    List<Object> parts = list(in.get("parts"));
    if (parts != null && parts.size() > 0) {
      task.partsMinutes = new int[parts.size()];
      for (int j = 0; j < parts.size(); j++) task.partsMinutes[j] = Json.asInt(parts.get(j), 1);
    }
    return task;
  }

  // ---------------------------------------------------------------- state

  private static Map<String, Object> stateToJson(State state) {
    Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
    out.put("phase", (long) state.phase.ordinal());
    out.put("activeId", state.activeId);
    out.put("dayStart", state.dayStart);
    out.put("nextMidnight", state.nextMidnight);
    out.put("lastSettleWall", state.lastSettleWall);
    out.put("lastSettleElapsed", state.lastSettleElapsed);
    out.put("completedAt", state.completedAt);
    out.put("splitResumeTaskId", state.splitResumeTaskId);
    out.put("splitResumePart", (long) state.splitResumePart);
    out.put("splitBreakRemainingMs", state.splitBreakRemainingMs);
    out.put("splitBreakElapsedMs", state.splitBreakElapsedMs);
    out.put("lastInterruptedTaskId", state.lastInterruptedTaskId);
    out.put("lastInterruptedRemainingMs", state.lastInterruptedRemainingMs);
    out.put("unresolvedUserLeft", state.unresolvedUserLeft);
    out.put("dayFinalized", state.dayFinalized);
    out.put("recoveredMinutes", (long) state.recoveredMinutes);
    out.put("dayLengthAdjustmentMs", state.dayLengthAdjustmentMs);
    out.put("consumedMs", longMap(state.consumedMs));
    out.put("splitPartIndex", intMap(state.splitPartIndex));
    out.put("splitBreaksConsumedMs", longMap(state.splitBreaksConsumedMs));
    out.put("segments", segmentsToJson(state.segments));
    out.put("dayTasks", dayTasksToJson(state.dayTasks));
    List<Object> adjustments = new ArrayList<Object>();
    for (String adjustment : state.adjustments) adjustments.add(adjustment);
    out.put("adjustments", adjustments);
    return out;
  }

  private static State stateFromJson(Map<String, Object> in) {
    State state = new State();
    int phase = Json.asInt(in.get("phase"), RoutineEngine.Phase.WAITING.ordinal());
    RoutineEngine.Phase[] phases = RoutineEngine.Phase.values();
    state.phase = phase >= 0 && phase < phases.length ? phases[phase] : RoutineEngine.Phase.WAITING;
    state.activeId = stringOrNull(in.get("activeId"));
    state.dayStart = Json.asLong(in.get("dayStart"), 0L);
    state.nextMidnight = Json.asLong(in.get("nextMidnight"), 0L);
    state.lastSettleWall = Json.asLong(in.get("lastSettleWall"), 0L);
    state.lastSettleElapsed = Json.asLong(in.get("lastSettleElapsed"), 0L);
    state.completedAt = Json.asLong(in.get("completedAt"), 0L);
    state.splitResumeTaskId = stringOrNull(in.get("splitResumeTaskId"));
    state.splitResumePart = Json.asInt(in.get("splitResumePart"), -1);
    state.splitBreakRemainingMs = Math.max(0L, Json.asLong(in.get("splitBreakRemainingMs"), 0L));
    state.splitBreakElapsedMs = Math.max(0L, Json.asLong(in.get("splitBreakElapsedMs"), 0L));
    state.lastInterruptedTaskId = stringOrNull(in.get("lastInterruptedTaskId"));
    state.lastInterruptedRemainingMs =
        Math.max(0L, Json.asLong(in.get("lastInterruptedRemainingMs"), 0L));
    state.unresolvedUserLeft = Json.asBoolean(in.get("unresolvedUserLeft"), false);
    state.dayFinalized = Json.asBoolean(in.get("dayFinalized"), false);
    state.recoveredMinutes = Math.max(0, Json.asInt(in.get("recoveredMinutes"), 0));
    state.dayLengthAdjustmentMs = Json.asLong(in.get("dayLengthAdjustmentMs"), 0L);
    readLongMap(map(in.get("consumedMs")), state.consumedMs);
    readIntMap(map(in.get("splitPartIndex")), state.splitPartIndex);
    readLongMap(map(in.get("splitBreaksConsumedMs")), state.splitBreaksConsumedMs);
    readSegments(list(in.get("segments")), state.segments);
    List<Object> tasks = list(in.get("dayTasks"));
    if (tasks != null) {
      for (Object value : tasks) {
        Map<String, Object> item = map(value);
        if (item != null) state.dayTasks.add(dayTaskFromJson(item));
      }
    }
    List<Object> adjustments = list(in.get("adjustments"));
    if (adjustments != null) {
      for (Object value : adjustments) {
        String text = Json.asString(value, "");
        if (text.length() > 0) state.adjustments.add(text);
      }
    }
    return state;
  }

  // ---------------------------------------------------------------- history

  private static Map<String, Object> recordToJson(DailyRecord record) {
    Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
    out.put("dayStart", record.dayStart);
    out.put("completionPercent", (long) record.completionPercent);
    out.put("recoveryMinutes", (long) record.recoveryMinutes);
    out.put("qualifying", record.qualifying);
    out.put("userLeft", record.userLeft);
    out.put("finalized", record.finalized);
    out.put("segments", segmentsToJson(record.segments));
    out.put("tasks", dayTasksToJson(record.tasks));
    List<Object> adjustments = new ArrayList<Object>();
    for (String adjustment : record.adjustments) adjustments.add(adjustment);
    out.put("adjustments", adjustments);
    return out;
  }

  private static DailyRecord recordFromJson(Map<String, Object> in) {
    DailyRecord record = new DailyRecord();
    record.dayStart = Json.asLong(in.get("dayStart"), 0L);
    record.completionPercent =
        Math.max(0, Math.min(100, Json.asInt(in.get("completionPercent"), 0)));
    record.recoveryMinutes = Math.max(0, Json.asInt(in.get("recoveryMinutes"), 0));
    record.qualifying = Json.asBoolean(in.get("qualifying"), false);
    record.userLeft = Json.asBoolean(in.get("userLeft"), false);
    record.finalized = Json.asBoolean(in.get("finalized"), false);
    readSegments(list(in.get("segments")), record.segments);
    List<Object> tasks = list(in.get("dayTasks") == null ? in.get("tasks") : in.get("dayTasks"));
    if (tasks != null) {
      for (Object value : tasks) {
        Map<String, Object> item = map(value);
        if (item != null) record.tasks.add(dayTaskFromJson(item));
      }
    }
    List<Object> adjustments = list(in.get("adjustments"));
    if (adjustments != null) {
      for (Object value : adjustments) {
        String text = Json.asString(value, "");
        if (text.length() > 0) record.adjustments.add(text);
      }
    }
    return record;
  }

  // ---------------------------------------------------------------- segments

  /** Compact form: {@code [activityId|null, startMs, endMs]} per entry. */
  private static List<Object> segmentsToJson(List<Segment> segments) {
    List<Object> out = new ArrayList<Object>();
    for (Segment segment : segments) {
      List<Object> item = new ArrayList<Object>();
      item.add(segment.activityId);
      item.add(segment.startMs);
      item.add(segment.endMs);
      out.add(item);
    }
    return out;
  }

  private static void readSegments(List<Object> in, List<Segment> out) {
    if (in == null) return;
    for (Object value : in) {
      List<Object> item = list(value);
      if (item == null || item.size() < 3) continue;
      String activityId = stringOrNull(item.get(0));
      long startMs = Json.asLong(item.get(1), 0L);
      long endMs = Json.asLong(item.get(2), 0L);
      if (endMs > startMs) out.add(new Segment(activityId, startMs, endMs));
    }
  }

  // ---------------------------------------------------------------- helpers

  private static List<Object> dayTasksToJson(List<DayTask> tasks) {
    List<Object> out = new ArrayList<Object>();
    for (DayTask task : tasks) {
      Map<String, Object> t = new java.util.LinkedHashMap<String, Object>();
      t.put("id", task.id);
      t.put("name", task.name);
      t.put("icon", (long) task.icon);
      t.put("plannedMinutes", (long) task.plannedMinutes);
      t.put("actualMs", task.actualMs);
      t.put("interrupted", task.interrupted);
      out.add(t);
    }
    return out;
  }

  private static DayTask dayTaskFromJson(Map<String, Object> in) {
    DayTask task = new DayTask();
    task.id = Json.asString(in.get("id"), "");
    task.name = Json.asString(in.get("name"), "");
    task.icon = Json.asInt(in.get("icon"), 4);
    task.plannedMinutes = Math.max(0, Json.asInt(in.get("plannedMinutes"), 0));
    task.actualMs = Math.max(0L, Json.asLong(in.get("actualMs"), 0L));
    task.interrupted = Json.asBoolean(in.get("interrupted"), false);
    return task;
  }

  private static Map<String, Object> longMap(Map<String, Long> map) {
    Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
    for (Map.Entry<String, Long> entry : map.entrySet()) out.put(entry.getKey(), entry.getValue());
    return out;
  }

  private static Map<String, Object> intMap(Map<String, Integer> map) {
    Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
    for (Map.Entry<String, Integer> entry : map.entrySet()) out.put(entry.getKey(), entry.getValue());
    return out;
  }

  private static void readLongMap(Map<String, Object> json, Map<String, Long> out) {
    if (json == null) return;
    for (Map.Entry<String, Object> entry : json.entrySet()) {
      out.put(entry.getKey(), Math.max(0L, Json.asLong(entry.getValue(), 0L)));
    }
  }

  private static void readIntMap(Map<String, Object> json, Map<String, Integer> out) {
    if (json == null) return;
    for (Map.Entry<String, Object> entry : json.entrySet()) {
      out.put(entry.getKey(), Json.asInt(entry.getValue(), 0));
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object value) {
    return value instanceof Map ? (Map<String, Object>) value : null;
  }

  @SuppressWarnings("unchecked")
  private static List<Object> list(Object value) {
    return value instanceof List ? (List<Object>) value : null;
  }

  private static String stringOrNull(Object value) {
    return value instanceof String ? (String) value : null;
  }
}
