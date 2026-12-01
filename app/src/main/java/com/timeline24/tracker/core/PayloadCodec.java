package com.timeline24.tracker.core;

import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.RoutineEngine.Preset;
import com.timeline24.tracker.core.RoutineEngine.Schedule;
import com.timeline24.tracker.core.RoutineEngine.State;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Android-free codec for the persisted payload (schema 3). Schema 2 payloads are migrated
 * on the fly through {@link Migrations#migrateToCurrent}. Every operation either returns a
 * complete, validated Data or null; nothing is half-decoded.
 */
public final class PayloadCodec {

  private PayloadCodec() {}

  public static String encode(Data data) {
    Map<String, Object> root = new LinkedHashMap<String, Object>();
    root.put("schema", (long) Migrations.CURRENT_SCHEMA);
    root.put("retiredMinutes", (long) data.retiredMinutes);
    root.put("settings", settingsToJson(data.settings));
    root.put("schedule", scheduleToJson(data.schedule));
    root.put("state", stateToJson(data.state));
    List<Object> history = new ArrayList<Object>();
    for (DailyRecord record : data.history) history.add(recordToJson(record));
    root.put("history", history);
    List<Object> presets = new ArrayList<Object>();
    for (Preset preset : data.presets) {
      Map<String, Object> p = new LinkedHashMap<String, Object>();
      p.put("name", preset.name);
      p.put("schedule", scheduleToJson(preset.schedule));
      presets.add(p);
    }
    root.put("presets", presets);
    return MiniJson.stringify(root);
  }

  /** Decodes any supported payload schema into a validated Data, or null if impossible. */
  public static Data decode(String encoded) {
    if (encoded == null || encoded.length() == 0) return null;
    try {
      Object parsed = MiniJson.parse(encoded);
      Map<String, Object> root = Migrations.migrateToCurrent(MiniJson.asObject(parsed));
      Data data = new Data();
      data.schedule = scheduleFromJson(MiniJson.asObject(root.get("schedule")));
      data.state = stateFromJson(MiniJson.asObject(root.get("state")));
      data.settings = settingsFromJson(MiniJson.objectOrNull(root, "settings"));
      data.retiredMinutes = Math.max(0, MiniJson.intValue(root, "retiredMinutes", 0));
      data.history.clear();
      data.presets.clear();
      List<Object> history = MiniJson.arrayOrNull(root, "history");
      if (history != null) {
        for (Object entry : history) {
          if (entry instanceof Map) data.history.add(recordFromJson(MiniJson.asObject(entry)));
        }
      }
      List<Object> presets = MiniJson.arrayOrNull(root, "presets");
      if (presets != null) {
        for (Object entry : presets) {
          if (!(entry instanceof Map)) continue;
          Map<String, Object> value = MiniJson.asObject(entry);
          String name = MiniJson.string(value, "name", "");
          Object scheduleValue = value.get("schedule");
          if (name.length() > 0 && scheduleValue instanceof Map) {
            Preset preset = new Preset(); preset.name = name;
            preset.schedule = scheduleFromJson(MiniJson.asObject(scheduleValue));
            data.presets.add(preset);
          }
        }
      }
      if (!RoutineEngine.validSchedule(data)) return null;
      if (data.state.nextMidnight <= 0L && data.state.phase != RoutineEngine.Phase.WAITING) {
        return null; // mid-day payloads must carry their boundary anchor
      }
      return data;
    } catch (RuntimeException e) {
      return null;
    }
  }

  // ---------------------------------------------------------------- settings

  private static Map<String, Object> settingsToJson(RoutineEngine.Settings settings) {
    Map<String, Object> out = new LinkedHashMap<String, Object>();
    RoutineEngine.Settings s = settings == null ? new RoutineEngine.Settings() : settings;
    out.put("dayMode", s.dayMode == null ? RoutineEngine.Settings.MODE_STRICT : s.dayMode);
    out.put("dayStartMinutes", (long) s.dayStartMinutes);
    out.put("firstTaskId", s.firstTaskId);
    out.put("fallbackTaskId", s.fallbackTaskId);
    out.put("retentionDays", (long) s.retentionDays);
    return out;
  }

  private static RoutineEngine.Settings settingsFromJson(Map<String, Object> in) {
    RoutineEngine.Settings settings = new RoutineEngine.Settings();
    if (in == null) return settings;
    String mode = MiniJson.string(in, "dayMode", RoutineEngine.Settings.MODE_STRICT);
    settings.dayMode = RoutineEngine.Settings.MODE_FLEXIBLE.equals(mode)
        ? RoutineEngine.Settings.MODE_FLEXIBLE : RoutineEngine.Settings.MODE_STRICT;
    settings.dayStartMinutes = MiniJson.intValue(in, "dayStartMinutes", 0);
    if (settings.dayStartMinutes < 0) settings.dayStartMinutes = 0;
    if (settings.dayStartMinutes > 1439) settings.dayStartMinutes = 1439;
    settings.firstTaskId = MiniJson.stringOrNull(in, "firstTaskId");
    if (settings.firstTaskId == null) settings.firstTaskId = RoutineEngine.SLEEP_ID;
    settings.fallbackTaskId = MiniJson.stringOrNull(in, "fallbackTaskId");
    settings.retentionDays = MiniJson.intValue(in, "retentionDays", 90);
    if (settings.retentionDays < 0) settings.retentionDays = 0;
    if (settings.retentionDays > 3660) settings.retentionDays = 3660;
    return settings;
  }

  // ---------------------------------------------------------------- schedule

  private static Map<String, Object> scheduleToJson(Schedule schedule) {
    Map<String, Object> out = new LinkedHashMap<String, Object>();
    out.put("otherId", schedule.otherId);
    List<Object> tasks = new ArrayList<Object>();
    for (Task task : schedule.tasks) {
      Map<String, Object> t = new LinkedHashMap<String, Object>();
      t.put("id", task.id); t.put("name", task.name); t.put("icon", (long) task.icon);
      t.put("duration", (long) task.durationMinutes); t.put("interval", (long) task.intervalMinutes);
      t.put("automaticTransitions", task.automaticTransitions);
      List<Object> parts = new ArrayList<Object>();
      if (task.partsMinutes != null) for (int part : task.partsMinutes) parts.add((long) part);
      t.put("parts", parts); tasks.add(t);
    }
    out.put("tasks", tasks);
    return out;
  }

  private static Schedule scheduleFromJson(Map<String, Object> in) {
    Schedule schedule = new Schedule();
    if (in == null) throw new MiniJson.MiniJsonException("Missing schedule");
    String otherId = MiniJson.string(in, "otherId", RoutineEngine.OTHER_ID);
    schedule.otherId = (otherId == null || otherId.length() == 0) ? RoutineEngine.OTHER_ID : otherId;
    List<Object> tasks = MiniJson.arrayOrNull(in, "tasks");
    if (tasks == null) throw new MiniJson.MiniJsonException("Missing tasks");
    for (Object entry : tasks) {
      if (!(entry instanceof Map)) continue;
      Map<String, Object> value = MiniJson.asObject(entry);
      String id = MiniJson.string(value, "id", "");
      String name = MiniJson.string(value, "name", "");
      int duration = MiniJson.intValue(value, "duration", 1);
      Task task = new Task(id, name, MiniJson.intValue(value, "icon", 4), duration);
      task.intervalMinutes = MiniJson.intValue(value, "interval", 0);
      task.automaticTransitions = MiniJson.boolValue(value, "automaticTransitions", false);
      List<Object> parts = MiniJson.arrayOrNull(value, "parts");
      if (parts != null && !parts.isEmpty()) {
        task.partsMinutes = new int[parts.size()];
        for (int j = 0; j < parts.size(); j++) {
          Number part = (Number) parts.get(j);
          task.partsMinutes[j] = part == null ? 1 : part.intValue();
        }
      }
      schedule.tasks.add(task);
    }
    return schedule;
  }

  // ---------------------------------------------------------------- state

  private static Map<String, Object> stateToJson(State state) {
    Map<String, Object> out = new LinkedHashMap<String, Object>();
    out.put("phase", (long) state.phase.ordinal());
    out.put("activeId", state.activeId);
    out.put("dayStart", state.dayStart); out.put("nextMidnight", state.nextMidnight);
    out.put("lastSettleWall", state.lastSettleWall); out.put("lastSettleElapsed", state.lastSettleElapsed);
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
    out.put("consumedMs", longMapToJson(state.consumedMs));
    out.put("splitPartIndex", intMapToJson(state.splitPartIndex));
    out.put("splitBreaksConsumedMs", longMapToJson(state.splitBreaksConsumedMs));
    out.put("segments", segmentsToJson(state.segments));
    out.put("segmentsLost", state.segmentsLost);
    out.put("dayTasks", dayTasksToJson(state.dayTasks));
    List<Object> adjustments = new ArrayList<Object>();
    for (String adjustment : state.adjustments) adjustments.add(adjustment);
    out.put("adjustments", adjustments);
    return out;
  }

  private static State stateFromJson(Map<String, Object> in) {
    State state = new State();
    if (in == null) throw new MiniJson.MiniJsonException("Missing state");
    int phase = MiniJson.intValue(in, "phase", RoutineEngine.Phase.WAITING.ordinal());
    RoutineEngine.Phase[] phases = RoutineEngine.Phase.values();
    state.phase = phase >= 0 && phase < phases.length ? phases[phase] : RoutineEngine.Phase.WAITING;
    state.activeId = MiniJson.stringOrNull(in, "activeId");
    state.dayStart = MiniJson.longValue(in, "dayStart", 0L);
    state.nextMidnight = MiniJson.longValue(in, "nextMidnight", 0L);
    state.lastSettleWall = MiniJson.longValue(in, "lastSettleWall", 0L);
    state.lastSettleElapsed = MiniJson.longValue(in, "lastSettleElapsed", 0L);
    state.completedAt = MiniJson.longValue(in, "completedAt", 0L);
    state.splitResumeTaskId = MiniJson.stringOrNull(in, "splitResumeTaskId");
    state.splitResumePart = MiniJson.intValue(in, "splitResumePart", -1);
    state.splitBreakRemainingMs = Math.max(0L, MiniJson.longValue(in, "splitBreakRemainingMs", 0L));
    state.splitBreakElapsedMs = Math.max(0L, MiniJson.longValue(in, "splitBreakElapsedMs", 0L));
    state.lastInterruptedTaskId = MiniJson.stringOrNull(in, "lastInterruptedTaskId");
    state.lastInterruptedRemainingMs = Math.max(0L, MiniJson.longValue(in, "lastInterruptedRemainingMs", 0L));
    state.unresolvedUserLeft = MiniJson.boolValue(in, "unresolvedUserLeft", false);
    state.dayFinalized = MiniJson.boolValue(in, "dayFinalized", false);
    state.recoveredMinutes = Math.max(0, MiniJson.intValue(in, "recoveredMinutes", 0));
    readLongMap(MiniJson.objectOrNull(in, "consumedMs"), state.consumedMs);
    readIntMap(MiniJson.objectOrNull(in, "splitPartIndex"), state.splitPartIndex);
    readLongMap(MiniJson.objectOrNull(in, "splitBreaksConsumedMs"), state.splitBreaksConsumedMs);
    readSegments(MiniJson.arrayOrNull(in, "segments"), state.segments);
    state.segmentsLost = MiniJson.boolValue(in, "segmentsLost", false);
    List<Object> tasks = MiniJson.arrayOrNull(in, "dayTasks");
    if (tasks != null) for (Object entry : tasks) {
      if (entry instanceof Map) state.dayTasks.add(dayTaskFromJson(MiniJson.asObject(entry)));
    }
    List<Object> adjustments = MiniJson.arrayOrNull(in, "adjustments");
    if (adjustments != null) for (Object entry : adjustments) {
      if (entry instanceof String && ((String) entry).length() > 0) state.adjustments.add((String) entry);
    }
    return state;
  }

  // ---------------------------------------------------------------- history

  private static Map<String, Object> recordToJson(DailyRecord record) {
    Map<String, Object> out = new LinkedHashMap<String, Object>();
    out.put("dayStart", record.dayStart); out.put("completionPercent", (long) record.completionPercent);
    out.put("recoveryMinutes", (long) record.recoveryMinutes); out.put("qualifying", record.qualifying);
    out.put("userLeft", record.userLeft); out.put("finalized", record.finalized);
    out.put("tasks", dayTasksToJson(record.tasks));
    out.put("segments", segmentsToJson(record.segments));
    out.put("totalsOnly", record.totalsOnly);
    List<Object> adjustments = new ArrayList<Object>();
    for (String adjustment : record.adjustments) adjustments.add(adjustment);
    out.put("adjustments", adjustments);
    return out;
  }

  private static DailyRecord recordFromJson(Map<String, Object> in) {
    DailyRecord record = new DailyRecord();
    record.dayStart = MiniJson.longValue(in, "dayStart", 0L);
    record.completionPercent = MiniJson.intValue(in, "completionPercent", 0);
    if (record.completionPercent < 0) record.completionPercent = 0;
    if (record.completionPercent > 100) record.completionPercent = 100;
    record.recoveryMinutes = Math.max(0, MiniJson.intValue(in, "recoveryMinutes", 0));
    record.qualifying = MiniJson.boolValue(in, "qualifying", false);
    record.userLeft = MiniJson.boolValue(in, "userLeft", false);
    record.finalized = MiniJson.boolValue(in, "finalized", false);
    record.totalsOnly = MiniJson.boolValue(in, "totalsOnly", false);
    List<Object> tasks = MiniJson.arrayOrNull(in, "tasks");
    if (tasks != null) for (Object entry : tasks) {
      if (entry instanceof Map) record.tasks.add(dayTaskFromJson(MiniJson.asObject(entry)));
    }
    readSegments(MiniJson.arrayOrNull(in, "segments"), record.segments);
    List<Object> adjustments = MiniJson.arrayOrNull(in, "adjustments");
    if (adjustments != null) for (Object entry : adjustments) {
      if (entry instanceof String && ((String) entry).length() > 0) record.adjustments.add((String) entry);
    }
    return record;
  }

  // ---------------------------------------------------------------- shared bits

  private static List<Object> segmentsToJson(List<Segments.Segment> segments) {
    List<Object> out = new ArrayList<Object>();
    if (segments == null) return out;
    for (Segments.Segment segment : segments) {
      List<Object> row = new ArrayList<Object>();
      row.add(segment.activityId); row.add(segment.startMs); row.add(segment.endMs);
      row.add((long) segment.kind);
      out.add(row);
    }
    return out;
  }

  private static void readSegments(List<Object> in, List<Segments.Segment> out) {
    if (in == null) return;
    for (Object entry : in) {
      Segments.Segment segment = Migrations.segmentFromArray(entry);
      if (segment != null) out.add(segment);
    }
  }

  private static List<Object> dayTasksToJson(List<DayTask> tasks) {
    List<Object> out = new ArrayList<Object>();
    for (DayTask task : tasks) {
      Map<String, Object> t = new LinkedHashMap<String, Object>();
      t.put("id", task.id); t.put("name", task.name); t.put("icon", (long) task.icon);
      t.put("plannedMinutes", (long) task.plannedMinutes); t.put("actualMs", task.actualMs);
      t.put("interrupted", task.interrupted); out.add(t);
    }
    return out;
  }

  private static DayTask dayTaskFromJson(Map<String, Object> in) {
    DayTask task = new DayTask();
    task.id = MiniJson.string(in, "id", ""); task.name = MiniJson.string(in, "name", "");
    task.icon = MiniJson.intValue(in, "icon", 4);
    task.plannedMinutes = Math.max(0, MiniJson.intValue(in, "plannedMinutes", 0));
    task.actualMs = Math.max(0L, MiniJson.longValue(in, "actualMs", 0L));
    task.interrupted = MiniJson.boolValue(in, "interrupted", false);
    return task;
  }

  private static Map<String, Object> longMapToJson(Map<String, Long> map) {
    Map<String, Object> out = new LinkedHashMap<String, Object>();
    if (map != null) for (Map.Entry<String, Long> entry : map.entrySet()) out.put(entry.getKey(), entry.getValue());
    return out;
  }

  private static Map<String, Object> intMapToJson(Map<String, Integer> map) {
    Map<String, Object> out = new LinkedHashMap<String, Object>();
    if (map != null) for (Map.Entry<String, Integer> entry : map.entrySet()) out.put(entry.getKey(), (long) entry.getValue().intValue());
    return out;
  }

  private static void readLongMap(Map<String, Object> in, Map<String, Long> out) {
    if (in == null) return;
    for (Map.Entry<String, Object> entry : in.entrySet()) {
      Number value = entry.getValue() instanceof Number ? (Number) entry.getValue() : null;
      if (value != null) out.put(entry.getKey(), Math.max(0L, value.longValue()));
    }
  }

  private static void readIntMap(Map<String, Object> in, Map<String, Integer> out) {
    if (in == null) return;
    for (Map.Entry<String, Object> entry : in.entrySet()) {
      Number value = entry.getValue() instanceof Number ? (Number) entry.getValue() : null;
      if (value != null) out.put(entry.getKey(), value.intValue());
    }
  }
}
