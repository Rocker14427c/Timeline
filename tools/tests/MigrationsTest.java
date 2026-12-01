import com.timeline24.tracker.core.Migrations;
import com.timeline24.tracker.core.MiniJson;
import com.timeline24.tracker.core.PayloadCodec;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.Segments;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/**
 * Fixture-driven tests for the codec and the schema migration chain.
 * Fixtures live in tools/fixtures/ and mirror what the shipping v1.2/1.3 app persisted.
 */
public final class MigrationsTest {
  static int assertions;
  static final TimeZone UTC = TimeZone.getTimeZone("UTC");
  static final long MIN = 60_000L;
  static final File FIXTURES = new File("tools/fixtures");

  public static void main(String[] args) throws Exception {
    schema2FixtureMigratesToV3();
    schema3RoundTripIsStable();
    legacyFixedIndexMigrates();
    legacyWaitingMigratesIntoImmediateDay();
    corruptAndUnknownPayloadsAreRejected();
    miniJsonEnforcesStrictSyntax();
    miniJsonRoundTrips();
    engineDataSurvivesSaveLoadCycle();

    System.out.println("Migrations: " + assertions + " assertions passed");
  }

  static void schema2FixtureMigratesToV3() throws Exception {
    String raw = readFixture("schema2-full.json");
    Data data = PayloadCodec.decode(raw);
    check(data != null, "schema 2 fixture decodes through the migration chain");
    eq(data.schedule.tasks.size(), 5, "all five default tasks decode");
    eq(data.schedule.tasks.get(0).durationMinutes, 30, "walk duration decodes");
    eq(data.state.phase, Phase.TRACKING, "in-flight day decodes as TRACKING");
    eq(data.state.activeId, "sleep", "active task survives migration");
    eq(data.state.consumed("sleep"), 3600000L, "consumed time survives migration");
    eq(data.state.dayStart, 1768435200000L, "day anchor survives migration");
    eq(data.state.nextMidnight, 1768521600000L, "rollover anchor survives migration");
    // v2 carried no settings; the chain must default them for upgraders.
    eq(data.settings.dayMode, RoutineEngine.Settings.MODE_STRICT, "upgraders keep strict mode");
    eq(data.settings.dayStartMinutes, 0, "upgraders keep midnight boundaries");
    eq(data.settings.firstTaskId, RoutineEngine.SLEEP_ID, "upgraders keep Sleep first");
    eq(data.settings.retentionDays, 90, "upgraders get the new 90 day retention");
    // Legacy days are totals only.
    eq(data.history.size(), 1, "history decodes");
    DailyRecord legacy = data.history.get(0);
    check(legacy.totalsOnly, "pre-segment history is marked totals-only");
    eq(legacy.segments.size(), 0, "pre-segment history carries no fake timeline");
    eq(legacy.completionPercent, 100, "legacy totals survive");
    check(legacy.finalized && legacy.qualifying, "legacy finalization flags survive");
    // Legacy presets survive.
    eq(data.presets.size(), 1, "presets decode");
    eq(data.presets.get(0).name, "Evening shift", "preset name decodes");
    eq(data.presets.get(0).schedule.tasks.get(1).durationMinutes, 840, "preset schedule decodes");
    check(data.state.segments.isEmpty(), "in-flight day gains an empty segment log");
    eq(data.state.segmentsLost, false, "in-flight day is not flagged as legacy");
    eq(rawSchemaOf(PayloadCodec.encode(data)), 3, "re-encoding upgrades the payload to schema 3");
  }

  static void schema3RoundTripIsStable() throws Exception {
    String raw = readFixture("schema2-full.json");
    Data once = PayloadCodec.decode(raw);
    String encoded = PayloadCodec.encode(once);
    Data twice = PayloadCodec.decode(encoded);
    String doubleEncoded = PayloadCodec.encode(twice);
    eq(encoded, doubleEncoded, "schema 3 encode is stable");
    eq(twice.history.get(0).totalsOnly, true, "totals-only flag round-trips");
    eq(twice.settings.retentionDays, 90, "settings round-trip");
    eq(twice.presets.size(), 1, "presets round-trip");
  }

  static void engineDataSurvivesSaveLoadCycle() throws Exception {
    long midnight = time("2026-02-10 00:00");
    Data d = RoutineEngine.freshData(midnight, UTC);
    RoutineEngine.settle(d, midnight + 12 * MIN, midnight + 12 * MIN, false, UTC);
    RoutineEngine.select(d, "study", midnight + 12 * MIN, midnight + 12 * MIN, UTC);
    RoutineEngine.settle(d, midnight + 30 * MIN, midnight + 30 * MIN, false, UTC);
    String encoded = PayloadCodec.encode(d);
    Data back = PayloadCodec.decode(encoded);
    check(back != null, "live engine state decodes after save");
    eq(back.state.phase, d.state.phase, "phase round-trips");
    eq(back.state.activeId, "study", "active task round-trips");
    eq(back.state.consumed("sleep"), 12 * MIN, "consumed time round-trips exactly");
    eq(back.state.consumed("study"), 18 * MIN, "in-flight study time round-trips");
    long segMs = 0L;
    for (Segments.Segment segment : back.state.segments) segMs += segment.lengthMs();
    eq(segMs, 30 * MIN, "the segment log round-trips every accounted minute");
    eq(back.state.segments.size(), 2, "merged segments round-trip");
    eq(back.settings.dayMode, RoutineEngine.Settings.MODE_STRICT, "settings round-trip");
  }

  static void legacyFixedIndexMigrates() throws Exception {
    Map<String, String> flat = readFlat("legacy-v1.2-fixed-index.txt");
    Data data = Migrations.fromLegacyFixedIndex(flat, time("2026-02-15 14:00"), UTC);
    check(data != null, "v1 fixed-index payload migrates");
    eq(data.state.phase, Phase.TRACKING, "legacy TRACKING phase migrates");
    eq(data.state.activeId, "sleep", "legacy active index maps onto sleep");
    eq(data.state.consumed("walk"), 60000L, "legacy c0 consumed migrates");
    eq(data.state.consumed("study"), 3600000L, "legacy c1 consumed migrates");
    eq(data.state.consumed("other"), 120000L, "legacy c4 consumed migrates");
    eq(data.state.dayStart, 1768435200000L, "legacy dayStart migrates");
    eq(data.state.nextMidnight, 1768521600000L, "legacy nextMidnight migrates");
    check(data.state.segmentsLost, "pre-segment legacy days are flagged segments-lost");
    check(!data.history.isEmpty() && data.history.get(0).totalsOnly,
        "migrated history rows are totals-only");
    // The migrated payload must re-encode into the current schema.
    eq(rawSchemaOf(PayloadCodec.encode(data)), Migrations.CURRENT_SCHEMA,
        "migrated v1 payload persists as current schema");
  }

  static void legacyWaitingMigratesIntoImmediateDay() throws Exception {
    Map<String, String> flat = readFlat("legacy-v1.2-fixed-index.txt");
    flat.put("phase", "0"); // WAITING: nothing ever accrued
    flat.put("active", "-1");
    long migrationInstant = time("2026-02-15 14:00"); // pinned for determinism
    Data data = Migrations.fromLegacyFixedIndex(flat, migrationInstant, UTC);
    check(data != null, "a waiting v1 install still migrates");
    eq(data.state.phase, Phase.TRACKING, "waiting migrants start tracking immediately (new install contract)");
    for (String id : new String[] {"walk", "study", "eat", "sleep"}) {
      eq(data.state.consumed(id), 0L, "nothing was tracked before migration: " + id);
    }
    // Fresh-install contract: the elapsed part of the partial day charges the fallback
    // (clamped to Other's budget) through the same downtime rule as a new install.
    eq(data.state.consumed("other"), 120 * MIN, "the partial first day charges Other, clamped");
    eq(data.state.dayStart, time("2026-02-15 00:00"), "the migration day opens at the local boundary");
  }

  static void corruptAndUnknownPayloadsAreRejected() throws Exception {
    eq(PayloadCodec.decode(readFixture("corrupt-primary.json")), null, "truncated payload rejected");
    eq(PayloadCodec.decode(readFixture("corrupt-both.json")), null, "garbage payload rejected");
    eq(PayloadCodec.decode("{\"schema\": 4}"), null, "unknown schema rejected");
    eq(PayloadCodec.decode(""), null, "empty payload rejected");
    eq(PayloadCodec.decode(null), null, "missing payload rejected");
    eq(PayloadCodec.decode("{\"schema\": 3, \"schedule\": {\"tasks\": []}}"), null,
        "structurally invalid payload rejected by validation");
  }

  static void miniJsonEnforcesStrictSyntax() {
    assertThrows("{bad}", "bare tokens rejected");
    assertThrows("{\"a\": 1, trailing}", "trailing garbage rejected");
    assertThrows("{'a': 1}", "single quotes rejected");
    assertThrows("{\"a\": 01x}", "malformed numbers rejected");
    assertThrows("[1, 2", "unterminated arrays rejected");
    assertThrows("{\"a\": \"unterminated", "unterminated strings rejected");
    assertThrows("\"\\q\"", "invalid escapes rejected");
  }

  static void miniJsonRoundTrips() {
    Map<String, Object> root = new HashMap<String, Object>();
    root.put("text", "quote \" backslash \\ newline \n tab \t unicode Aé emoji 𝄞");
    root.put("long", 1768521600000L);
    root.put("negative", -42L);
    root.put("fraction", 1.5d);
    root.put("truthy", Boolean.TRUE);
    List<Object> list = new ArrayList<Object>();
    list.add(null); list.add("x"); list.add(7L);
    root.put("list", list);
    String encoded = MiniJson.stringify(root);
    String text = MiniJson.string(asObject(encoded), "text", "");
    eq(text, "quote \" backslash \\ newline \n tab \t unicode Aé emoji 𝄞", "strings round-trip exactly");
    eq(MiniJson.longValue(asObject(encoded), "long", 0L), 1768521600000L, "longs round-trip exactly");
    eq(MiniJson.longValue(asObject(encoded), "negative", 0L), -42L, "negatives round-trip");
    Map<String, Object> back = asObject(encoded);
    eq(back.get("fraction"), 1.5d, "fractions round-trip");
    eq(MiniJson.boolValue(back, "truthy", false), true, "booleans round-trip");
    List<?> round = (List<?>) back.get("list");
    check(round.size() == 3 && round.get(0) == null && "x".equals(round.get(1)),
        "arrays with nulls round-trip");
  }

  // ------------------------------------------------------------------ helpers

  static long rawSchemaOf(String payload) {
    try {
      Object parsed = MiniJson.parse(payload);
      return MiniJson.longValue(MiniJson.asObject(parsed), "schema", -1L);
    } catch (RuntimeException e) {
      return -1L;
    }
  }

  static Map<String, Object> asObject(String json) {
    return MiniJson.asObject(MiniJson.parse(json));
  }

  static String readFixture(String name) throws Exception {
    return new String(readBytes(new File(FIXTURES, name)), StandardCharsets.UTF_8.name());
  }

  static Map<String, String> readFlat(String name) throws Exception {
    Map<String, String> out = new HashMap<String, String>();
    String content = readFixture(name);
    for (String line : content.split("\n")) {
      String trimmed = line.trim();
      if (trimmed.length() == 0 || trimmed.startsWith("#")) continue;
      int eqAt = trimmed.indexOf('=');
      if (eqAt > 0) out.put(trimmed.substring(0, eqAt).trim(), trimmed.substring(eqAt + 1).trim());
    }
    return out;
  }

  static byte[] readBytes(File file) throws Exception {
    FileInputStream in = new FileInputStream(file);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    try {
      int read;
      while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
    } finally {
      in.close();
    }
    return out.toByteArray();
  }

  static long time(String value) throws Exception {
    java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
    format.setTimeZone(UTC);
    return format.parse(value).getTime();
  }

  static void assertThrows(String json, String msg) {
    assertions++;
    try {
      MiniJson.parse(json);
      throw new AssertionError(msg + " — no exception thrown");
    } catch (MiniJson.MiniJsonException expected) {
      // ok
    }
  }

  static void eq(Object got, Object want, String msg) {
    assertions++;
    if (want == null ? got != null : !want.equals(got)) {
      throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
    }
  }
  static void eq(long got, long want, String msg) {
    assertions++;
    if (got != want) throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  static void check(boolean got, String msg) { assertions++; if (!got) throw new AssertionError(msg); }
}
