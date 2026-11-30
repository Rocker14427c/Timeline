package com.timeline24.tracker;

import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.RoutineEngine.Preset;
import com.timeline24.tracker.core.RoutineEngine.Schedule;
import com.timeline24.tracker.core.RoutineEngine.State;
import com.timeline24.tracker.core.RoutineEngine.Task;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.Map;

/**
 * Small versioned JSON codec for the local, mirrored SharedPreferences record.
 *
 * <p>Schema 3 adds the per-task accent colour, the per-task note, the history-snapshot colour
 * and the configurable day-start hour. Payloads written by schema 2 (v1.3) decode unchanged:
 * every new field is optional and defaults to the shipped behaviour (family colour, no note,
 * local-midnight boundary), so an in-place upgrade never loses or reinterprets stored time.
 */
final class RoutineCodec {
  private static final int SCHEMA = 3;
  /** Oldest payload this build still decodes. */
  private static final int SCHEMA_MIN = 2;

  private RoutineCodec() {}

  static String encode(Data data) {
    try {
      JSONObject root = new JSONObject();
      root.put("schema", SCHEMA);
      root.put("retiredMinutes", data.retiredMinutes);
      root.put("dayStartHour", RoutineEngine.normalizeHour(data.dayStartHour));
      root.put("schedule", scheduleToJson(data.schedule));
      root.put("state", stateToJson(data.state));
      JSONArray history = new JSONArray();
      for (DailyRecord record : data.history) history.put(recordToJson(record));
      root.put("history", history);
      JSONArray presets = new JSONArray();
      for (Preset preset : data.presets) {
        JSONObject p = new JSONObject(); p.put("name", preset.name);
        p.put("schedule", scheduleToJson(preset.schedule)); presets.put(p);
      }
      root.put("presets", presets);
      return root.toString();
    } catch (JSONException e) {
      throw new IllegalStateException("Could not encode tracker state", e);
    }
  }

  static Data decode(String encoded) {
    if (encoded == null || encoded.length() == 0) return null;
    try {
      JSONObject root = new JSONObject(encoded);
      int schema = root.optInt("schema", 0);
      if (schema < SCHEMA_MIN || schema > SCHEMA) return null;
      Data data = new Data();
      data.schedule = scheduleFromJson(root.getJSONObject("schedule"));
      data.state = stateFromJson(root.getJSONObject("state"));
      data.retiredMinutes = Math.max(0, root.optInt("retiredMinutes", 0));
      data.dayStartHour = RoutineEngine.normalizeHour(root.optInt("dayStartHour", 0));
      JSONArray history = root.optJSONArray("history");
      if (history != null) {
        for (int i = 0; i < history.length(); i++) {
          JSONObject value = history.optJSONObject(i);
          if (value != null) data.history.add(recordFromJson(value));
        }
      }
      JSONArray presets = root.optJSONArray("presets");
      if (presets != null) {
        for (int i = 0; i < presets.length(); i++) {
          JSONObject value = presets.optJSONObject(i);
          if (value == null) continue;
          Preset p = new Preset(); p.name = value.optString("name", "");
          JSONObject schedule = value.optJSONObject("schedule");
          if (schedule != null && p.name.length() > 0) {
            p.schedule = scheduleFromJson(schedule); data.presets.add(p);
          }
        }
      }
      if (!RoutineEngine.validSchedule(data)) return null;
      if (data.state.nextMidnight <= 0L) return null;
      return data;
    } catch (Exception e) {
      return null;
    }
  }

  private static JSONObject scheduleToJson(Schedule schedule) throws JSONException {
    JSONObject out = new JSONObject();
    out.put("otherId", schedule.otherId);
    JSONArray tasks = new JSONArray();
    for (Task task : schedule.tasks) {
      JSONObject t = new JSONObject();
      t.put("id", task.id); t.put("name", task.name); t.put("icon", task.icon);
      t.put("color", Math.max(0, Math.min(RoutineEngine.MAX_COLOR, task.color)));
      if (task.notes != null && task.notes.length() > 0) t.put("notes", task.notes);
      t.put("duration", task.durationMinutes); t.put("interval", task.intervalMinutes);
      t.put("automaticTransitions", task.automaticTransitions);
      JSONArray parts = new JSONArray();
      if (task.partsMinutes != null) for (int part : task.partsMinutes) parts.put(part);
      t.put("parts", parts); tasks.put(t);
    }
    out.put("tasks", tasks);
    return out;
  }

  private static Schedule scheduleFromJson(JSONObject in) throws JSONException {
    Schedule schedule = new Schedule();
    schedule.otherId = in.optString("otherId", RoutineEngine.OTHER_ID);
    JSONArray tasks = in.optJSONArray("tasks");
    if (tasks == null) throw new JSONException("Missing tasks");
    for (int i = 0; i < tasks.length(); i++) {
      JSONObject value = tasks.optJSONObject(i);
      if (value == null) continue;
      String id = value.optString("id", "");
      String name = value.optString("name", "");
      int duration = value.optInt("duration", 1);
      Task task = new Task(id, name, clampIcon(value.optInt("icon", 4)), duration);
      task.color = Math.max(0, Math.min(RoutineEngine.MAX_COLOR, value.optInt("color", 0)));
      String notes = value.isNull("notes") ? null : value.optString("notes", null);
      task.notes = notes == null || notes.trim().length() == 0 ? null : notes.trim();
      task.intervalMinutes = value.optInt("interval", 0);
      task.automaticTransitions = value.optBoolean("automaticTransitions", false);
      JSONArray parts = value.optJSONArray("parts");
      if (parts != null && parts.length() > 0) {
        task.partsMinutes = new int[parts.length()];
        for (int j = 0; j < parts.length(); j++) task.partsMinutes[j] = parts.optInt(j, 1);
      }
      schedule.tasks.add(task);
    }
    return schedule;
  }

  private static JSONObject stateToJson(State state) throws JSONException {
    JSONObject out = new JSONObject();
    out.put("phase", state.phase.ordinal());
    putNullable(out, "activeId", state.activeId);
    out.put("dayStart", state.dayStart); out.put("nextMidnight", state.nextMidnight);
    out.put("lastSettleWall", state.lastSettleWall); out.put("lastSettleElapsed", state.lastSettleElapsed);
    out.put("completedAt", state.completedAt);
    out.put("splitResumeTaskId", state.splitResumeTaskId == null ? JSONObject.NULL : state.splitResumeTaskId);
    out.put("splitResumePart", state.splitResumePart);
    out.put("splitBreakRemainingMs", state.splitBreakRemainingMs);
    out.put("splitBreakElapsedMs", state.splitBreakElapsedMs);
    out.put("lastInterruptedTaskId", state.lastInterruptedTaskId == null ? JSONObject.NULL : state.lastInterruptedTaskId);
    out.put("lastInterruptedRemainingMs", state.lastInterruptedRemainingMs);
    out.put("unresolvedUserLeft", state.unresolvedUserLeft);
    out.put("dayFinalized", state.dayFinalized);
    out.put("recoveredMinutes", state.recoveredMinutes);
    out.put("consumedMs", longMap(state.consumedMs));
    out.put("splitPartIndex", intMap(state.splitPartIndex));
    out.put("splitBreaksConsumedMs", longMap(state.splitBreaksConsumedMs));
    out.put("dayTasks", dayTasksToJson(state.dayTasks));
    JSONArray adjustments = new JSONArray();
    for (String adjustment : state.adjustments) adjustments.put(adjustment);
    out.put("adjustments", adjustments);
    return out;
  }

  private static State stateFromJson(JSONObject in) throws JSONException {
    State state = new State();
    int phase = in.optInt("phase", RoutineEngine.Phase.WAITING.ordinal());
    RoutineEngine.Phase[] phases = RoutineEngine.Phase.values();
    state.phase = phase >= 0 && phase < phases.length ? phases[phase] : RoutineEngine.Phase.WAITING;
    state.activeId = nullableString(in, "activeId");
    state.dayStart = in.optLong("dayStart", 0L); state.nextMidnight = in.optLong("nextMidnight", 0L);
    state.lastSettleWall = in.optLong("lastSettleWall", 0L);
    state.lastSettleElapsed = in.optLong("lastSettleElapsed", 0L);
    state.completedAt = in.optLong("completedAt", 0L);
    state.splitResumeTaskId = nullableString(in, "splitResumeTaskId");
    state.splitResumePart = in.optInt("splitResumePart", -1);
    state.splitBreakRemainingMs = Math.max(0L, in.optLong("splitBreakRemainingMs", 0L));
    state.splitBreakElapsedMs = Math.max(0L, in.optLong("splitBreakElapsedMs", 0L));
    state.lastInterruptedTaskId = nullableString(in, "lastInterruptedTaskId");
    state.lastInterruptedRemainingMs = Math.max(0L, in.optLong("lastInterruptedRemainingMs", 0L));
    state.unresolvedUserLeft = in.optBoolean("unresolvedUserLeft", false);
    state.dayFinalized = in.optBoolean("dayFinalized", false);
    state.recoveredMinutes = Math.max(0, in.optInt("recoveredMinutes", 0));
    readLongMap(in.optJSONObject("consumedMs"), state.consumedMs);
    readIntMap(in.optJSONObject("splitPartIndex"), state.splitPartIndex);
    readLongMap(in.optJSONObject("splitBreaksConsumedMs"), state.splitBreaksConsumedMs);
    JSONArray tasks = in.optJSONArray("dayTasks");
    if (tasks != null) for (int i = 0; i < tasks.length(); i++) {
      JSONObject value = tasks.optJSONObject(i); if (value != null) state.dayTasks.add(dayTaskFromJson(value));
    }
    JSONArray adjustments = in.optJSONArray("adjustments");
    if (adjustments != null) for (int i = 0; i < adjustments.length(); i++) {
      String value = adjustments.optString(i, ""); if (value.length() > 0) state.adjustments.add(value);
    }
    return state;
  }

  private static JSONObject recordToJson(DailyRecord record) throws JSONException {
    JSONObject out = new JSONObject();
    out.put("dayStart", record.dayStart); out.put("completionPercent", record.completionPercent);
    out.put("recoveryMinutes", record.recoveryMinutes); out.put("qualifying", record.qualifying);
    out.put("userLeft", record.userLeft); out.put("finalized", record.finalized);
    out.put("tasks", dayTasksToJson(record.tasks));
    JSONArray adjustments = new JSONArray();
    for (String adjustment : record.adjustments) adjustments.put(adjustment);
    out.put("adjustments", adjustments);
    return out;
  }

  private static DailyRecord recordFromJson(JSONObject in) throws JSONException {
    DailyRecord record = new DailyRecord();
    record.dayStart = in.optLong("dayStart", 0L);
    record.completionPercent = Math.max(0, Math.min(100, in.optInt("completionPercent", 0)));
    record.recoveryMinutes = Math.max(0, in.optInt("recoveryMinutes", 0));
    record.qualifying = in.optBoolean("qualifying", false);
    record.userLeft = in.optBoolean("userLeft", false);
    record.finalized = in.optBoolean("finalized", false);
    JSONArray tasks = in.optJSONArray("tasks");
    if (tasks != null) for (int i = 0; i < tasks.length(); i++) {
      JSONObject value = tasks.optJSONObject(i); if (value != null) record.tasks.add(dayTaskFromJson(value));
    }
    JSONArray adjustments = in.optJSONArray("adjustments");
    if (adjustments != null) for (int i = 0; i < adjustments.length(); i++) {
      String value = adjustments.optString(i, ""); if (value.length() > 0) record.adjustments.add(value);
    }
    return record;
  }

  private static JSONArray dayTasksToJson(ArrayList<DayTask> tasks) throws JSONException {
    JSONArray out = new JSONArray();
    for (DayTask task : tasks) {
      JSONObject t = new JSONObject(); t.put("id", task.id); t.put("name", task.name);
      t.put("icon", clampIcon(task.icon));
      t.put("color", Math.max(0, Math.min(RoutineEngine.MAX_COLOR, task.color)));
      t.put("plannedMinutes", task.plannedMinutes);
      t.put("actualMs", task.actualMs); t.put("interrupted", task.interrupted); out.put(t);
    }
    return out;
  }

  private static DayTask dayTaskFromJson(JSONObject in) {
    DayTask task = new DayTask(); task.id = in.optString("id", "");
    task.name = in.optString("name", ""); task.icon = clampIcon(in.optInt("icon", 4));
    task.color = Math.max(0, Math.min(RoutineEngine.MAX_COLOR, in.optInt("color", 0)));
    task.plannedMinutes = Math.max(0, in.optInt("plannedMinutes", 0));
    task.actualMs = Math.max(0L, in.optLong("actualMs", 0L));
    task.interrupted = in.optBoolean("interrupted", false); return task;
  }

  /** A glyph index from an older or hand-edited payload is clamped, never rejected. */
  private static int clampIcon(int icon) {
    return Math.max(0, Math.min(RoutineEngine.MAX_ICON, icon));
  }

  private static JSONObject longMap(Map<String, Long> map) throws JSONException {
    JSONObject out = new JSONObject(); for (Map.Entry<String, Long> entry : map.entrySet()) out.put(entry.getKey(), entry.getValue()); return out;
  }

  private static JSONObject intMap(Map<String, Integer> map) throws JSONException {
    JSONObject out = new JSONObject(); for (Map.Entry<String, Integer> entry : map.entrySet()) out.put(entry.getKey(), entry.getValue()); return out;
  }

  private static void readLongMap(JSONObject json, Map<String, Long> out) {
    if (json == null) return;
    Iterator<String> keys = json.keys();
    while (keys.hasNext()) { String key = keys.next(); out.put(key, Math.max(0L, json.optLong(key, 0L))); }
  }

  private static void readIntMap(JSONObject json, Map<String, Integer> out) {
    if (json == null) return;
    Iterator<String> keys = json.keys();
    while (keys.hasNext()) { String key = keys.next(); out.put(key, json.optInt(key, 0)); }
  }

  private static void putNullable(JSONObject out, String key, String value) throws JSONException {
    out.put(key, value == null ? JSONObject.NULL : value);
  }

  private static String nullableString(JSONObject in, String key) {
    return in.isNull(key) ? null : in.optString(key, null);
  }
}
