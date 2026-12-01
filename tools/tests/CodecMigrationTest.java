package com.timeline24.tracker.core;

import com.timeline24.tracker.RoutineCodec;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Segment;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.util.HashMap;
import java.util.Map;

/**
 * Migration fixtures: legacy v1.2 preferences and schema-2 payloads must load losslessly;
 * corrupt payloads must fail decode (never a silent wipe) so the store can quarantine them.
 */
public final class CodecMigrationTest {

  static int checks = 0;
  static int fails = 0;

  static void check(boolean ok, String msg) {
    checks++;
    if (!ok) { fails++; System.out.println("FAIL: " + msg); }
  }

  static void eq(Object got, Object want, String msg) {
    checks++;
    boolean same = want == null ? got == null : want.equals(got);
    if (!same) {
      fails++;
      System.out.println("FAIL: " + msg + " — expected " + want + ", got " + got);
    }
  }

  /** A realistic v1.2 fixed-index preferences record (mid-day, Study active). */
  static Map<String, Object> legacyPrefs() {
    Map<String, Object> prefs = new HashMap<String, Object>();
    prefs.put("v", 1);
    prefs.put("phase", 1); // TRACKING
    prefs.put("active", 1); // study
    prefs.put("dayStart", 1_767_225_600_000L); // 2026-01-01 00:00 UTC
    prefs.put("nextMidnight", 1_767_312_000_000L);
    prefs.put("lastWall", 1_767_225_600_000L + 5L * 3_600_000L);
    prefs.put("lastElapsed", 123_456L);
    prefs.put("c0", 30L * 60_000L); // walk complete
    prefs.put("c1", 5L * 3_600_000L); // study 5h in
    prefs.put("c2", 0L);
    prefs.put("c3", 0L);
    prefs.put("c4", 0L);
    return prefs;
  }

  /** A representative schema-2 payload exactly as the v1.3 RoutineCodec emitted it. */
  static final String SCHEMA2 = "{"
      + "\"schema\":2,"
      + "\"retiredMinutes\":0,"
      + "\"schedule\":{\"otherId\":\"other\",\"tasks\":["
      + "{\"id\":\"walk\",\"name\":\"Walk\",\"icon\":0,\"duration\":30,\"interval\":0,"
      + "\"automaticTransitions\":false,\"parts\":[30]},"
      + "{\"id\":\"study\",\"name\":\"Study\",\"icon\":1,\"duration\":900,\"interval\":0,"
      + "\"automaticTransitions\":false,\"parts\":[900]},"
      + "{\"id\":\"eat\",\"name\":\"Eat\",\"icon\":2,\"duration\":30,\"interval\":0,"
      + "\"automaticTransitions\":false,\"parts\":[30]},"
      + "{\"id\":\"sleep\",\"name\":\"Sleep\",\"icon\":3,\"duration\":360,\"interval\":0,"
      + "\"automaticTransitions\":false,\"parts\":[360]},"
      + "{\"id\":\"other\",\"name\":\"Other\",\"icon\":4,\"duration\":120,\"interval\":0,"
      + "\"automaticTransitions\":false,\"parts\":[120]}]},"
      + "\"state\":{\"phase\":1,\"activeId\":\"study\",\"dayStart\":1767225600000,"
      + "\"nextMidnight\":1767312000000,\"lastSettleWall\":1767225600000,"
      + "\"lastSettleElapsed\":999,\"completedAt\":0,"
      + "\"splitResumeTaskId\":null,\"splitResumePart\":-1,"
      + "\"splitBreakRemainingMs\":0,\"splitBreakElapsedMs\":0,"
      + "\"lastInterruptedTaskId\":null,\"lastInterruptedRemainingMs\":0,"
      + "\"unresolvedUserLeft\":false,\"dayFinalized\":false,\"recoveredMinutes\":0,"
      + "\"consumedMs\":{\"walk\":1800000,\"study\":9000000,\"eat\":0,\"sleep\":0,\"other\":0},"
      + "\"splitPartIndex\":{\"walk\":0,\"study\":0,\"eat\":0,\"sleep\":0,\"other\":0},"
      + "\"splitBreaksConsumedMs\":{},"
      + "\"dayTasks\":[{\"id\":\"walk\",\"name\":\"Walk\",\"icon\":0,\"plannedMinutes\":30,"
      + "\"actualMs\":1800000,\"interrupted\":false}],"
      + "\"adjustments\":[]},"
      + "\"history\":[{\"dayStart\":1767139200000,\"completionPercent\":100,"
      + "\"recoveryMinutes\":0,\"qualifying\":true,\"userLeft\":false,\"finalized\":true,"
      + "\"tasks\":[{\"id\":\"study\",\"name\":\"Study\",\"icon\":1,\"plannedMinutes\":900,"
      + "\"actualMs\":54000000,\"interrupted\":false}],\"adjustments\":[]}],"
      + "\"presets\":[{\"name\":\"My schedule\",\"schedule\":{\"otherId\":\"other\",\"tasks\":["
      + "{\"id\":\"walk\",\"name\":\"Walk\",\"icon\":0,\"duration\":30,\"interval\":0,"
      + "\"automaticTransitions\":false,\"parts\":[30]}]}}]}";

  static void legacyV12MigratesLosslessly() {
    Data data = RoutineCodec.migrateLegacyV12(legacyPrefs());
    check(data != null, "v1.2 record migrates");
    if (data == null) return;
    eq(data.schedule.tasks.size(), 5, "v1.2 migration keeps five default tasks");
    eq(data.state.phase, Phase.TRACKING, "v1.2 phase maps");
    eq(data.state.activeId, "study", "v1.2 active index maps to task id");
    eq(data.state.dayStart, 1_767_225_600_000L, "v1.2 day start preserved");
    eq(data.state.nextMidnight, 1_767_312_000_000L, "v1.2 next midnight preserved");
    eq(data.state.lastSettleWall, 1_767_225_600_000L + 5L * 3_600_000L, "v1.2 settle anchor preserved");
    eq(data.state.consumed("walk"), 30L * 60_000L, "v1.2 walk consumption preserved");
    eq(data.state.consumed("study"), 5L * 3_600_000L, "v1.2 study consumption preserved");
    eq(data.state.consumed("other"), 0L, "v1.2 other consumption preserved");
    check(!data.history.isEmpty(), "v1.2 migration snapshots the day");
    eq(data.settings.dayMode, RoutineEngine.MODE_STRICT_BUDGET,
        "migrated installs stay in Strict budget mode (product decision)");
  }

  static void legacyRejectsNonLegacy() {
    Map<String, Object> notLegacy = new HashMap<String, Object>(legacyPrefs());
    notLegacy.put("v", 2);
    check(RoutineCodec.migrateLegacyV12(notLegacy) == null, "non-v1.2 map is rejected");
    Map<String, Object> withPayload = new HashMap<String, Object>(legacyPrefs());
    withPayload.put("payload", "{}");
    check(RoutineCodec.migrateLegacyV12(withPayload) == null,
        "schema-2 style map is not handled by the v1.2 migrator");
  }

  static void schema2LoadsLosslessly() {
    Data data = RoutineCodec.decode(SCHEMA2);
    check(data != null, "schema 2 payload decodes");
    if (data == null) return;
    eq(data.schedule.tasks.size(), 5, "schema 2 keeps tasks");
    Task study = data.schedule.find("study");
    check(study != null && study.durationMinutes == 900, "schema 2 task fields preserved");
    eq(data.state.phase, Phase.TRACKING, "schema 2 phase preserved");
    eq(data.state.activeId, "study", "schema 2 active task preserved");
    eq(data.state.consumed("study"), 9_000_000L, "schema 2 consumption preserved");
    eq(data.history.size(), 1, "schema 2 history preserved");
    check(data.history.get(0).qualifying, "schema 2 history row preserved");
    eq(data.presets.size(), 1, "schema 2 presets preserved");
    // Schema 2 upgrades to schema 3 defaults in memory.
    eq(data.settings.dayMode, RoutineEngine.MODE_STRICT_BUDGET, "schema 2 upgrade: strict default");
    eq(data.settings.retentionDays, 30, "schema 2 upgrade: retention default");
    check(data.state.segments.isEmpty(), "schema 2 upgrade: empty segment log");
  }

  static void schema3RoundTrips() {
    Data data = RoutineCodec.decode(SCHEMA2);
    check(data != null, "round-trip start decodes");
    if (data == null) return;
    data.settings.dayMode = RoutineEngine.MODE_FLEXIBLE_LOG;
    data.settings.dayStartMinutes = 22 * 60 + 30;
    data.settings.firstActivityId = "study";
    data.settings.retentionDays = 90;
    Task study = data.schedule.find("study");
    study.iconKey = "book";
    study.color = 0xFF336699;
    data.state.segments.add(new Segment("study", 1_767_225_600_000L, 1_767_243_600_000L));
    data.state.segments.add(new Segment(null, 1_767_243_600_000L, 1_767_244_000_000L));
    data.state.dayLengthAdjustmentMs = 3_600_000L;

    String encoded = RoutineCodec.encode(data);
    Data again = RoutineCodec.decode(encoded);
    check(again != null, "schema 3 round-trip decodes");
    if (again == null) return;
    eq(again.settings.dayMode, RoutineEngine.MODE_FLEXIBLE_LOG, "round-trip day mode");
    eq(again.settings.dayStartMinutes, 22 * 60 + 30, "round-trip day start");
    eq(again.settings.firstActivityId, "study", "round-trip first activity");
    eq(again.settings.retentionDays, 90, "round-trip retention");
    Task study2 = again.schedule.find("study");
    eq(study2.iconKey, "book", "round-trip icon key");
    eq(study2.color, 0xFF336699, "round-trip custom colour");
    eq(again.state.segments.size(), 2, "round-trip segments");
    eq(again.state.segments.get(1).activityId, null, "round-trip untracked gap segment");
    eq(again.state.dayLengthAdjustmentMs, 3_600_000L, "round-trip day-length adjustment");
  }

  static void corruptPayloadsNeverDecode() {
    check(RoutineCodec.decode(null) == null, "null payload rejected");
    check(RoutineCodec.decode("") == null, "empty payload rejected");
    check(RoutineCodec.decode("{not json") == null, "malformed JSON rejected");
    check(RoutineCodec.decode("{\"schema\":3}") == null, "incomplete payload rejected");
    check(RoutineCodec.decode("{\"schema\":99,\"schedule\":{}}") == null, "future schema rejected");
    check(RoutineCodec.decode("{\"schema\":1}") == null, "pre-schema payload rejected");
    check(!RoutineCodec.accepts("{\"schema\":3}"), "accepts() rejects corrupt payloads");
    check(RoutineCodec.accepts(SCHEMA2), "accepts() accepts schema 2");
  }

  public static void main(String[] args) throws Exception {
    legacyV12MigratesLosslessly();
    legacyRejectsNonLegacy();
    schema2LoadsLosslessly();
    schema3RoundTrips();
    corruptPayloadsNeverDecode();
    System.out.println("CodecMigration: " + checks + " checks, " + fails + " failures");
    if (fails > 0) System.exit(1);
    System.out.println("CODEC MIGRATION TESTS PASSED");
  }
}
