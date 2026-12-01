import com.timeline24.tracker.core.PayloadCodec;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.StateRepository;
import com.timeline24.tracker.core.StateStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * File-mechanics tests for the atomic store: rotation, heal-from-backup, quarantine on
 * undecodable payloads. Uses a temp directory per run; cleans up after itself.
 */
public final class StateStoreTest {
  static int assertions;
  static final long MIN = 60_000L;
  static final java.util.TimeZone UTC = java.util.TimeZone.getTimeZone("UTC");

  public static void main(String[] args) throws Exception {
    File dir = tempDir();
    try {
      freshStoreStartsEmpty(dir);
      writesRotateBackupsInOrder(dir);
      healFromBackup1(dir);
      healFromBackup2(dir);
      everythingCorruptPreservesBytes(dir);
      repeatedCorruptionAccumulatesQuarantine(dir);
      fullCycleThroughRepository(dir);
    } finally {
      deleteRecursively(dir);
    }
    System.out.println("StateStore: " + assertions + " assertions passed");
  }

  static void freshStoreStartsEmpty(File dir) throws Exception {
    reset(dir);
    StateStore store = new StateStore(dir);
    List<StateStore.Candidate> candidates = store.readCandidates();
    eq(candidates.size(), 0, "a fresh directory yields no candidates");
    check(!store.liveFile().exists(), "no live file before the first write");
  }

  static void writesRotateBackupsInOrder(File dir) throws Exception {
    reset(dir);
    StateStore store = new StateStore(dir);
    check(store.write("payload-A"), "first write succeeds");
    eq(read(store.liveFile()), "payload-A", "live file carries the latest payload");
    eq(store.readCandidates().size(), 1, "no backups after the first write");
    check(store.write("payload-B"), "second write succeeds");
    check(store.write("payload-C"), "third write succeeds");
    eq(read(store.liveFile()), "payload-C", "live is the newest");
    eq(read(new File(dir, "current.json.backup.1")), "payload-B", "backup.1 is the previous payload");
    eq(read(new File(dir, "current.json.backup.2")), "payload-A", "backup.2 is the oldest payload");
    List<StateStore.Candidate> candidates = store.readCandidates();
    eq(candidates.size(), 3, "all three generations are offered for reading");
    eq(candidates.get(0).source, "live", "live is tried first");
    eq(candidates.get(1).source, "backup.1", "backup.1 is tried second");
    eq(candidates.get(2).source, "backup.2", "backup.2 is tried third");
    // The tmp file never survives a successful write.
    check(!new File(dir, "current.json.tmp").exists(), "no tmp file is left behind");
  }

  static void healFromBackup1(File dir) throws Exception {
    reset(dir);
    StateRepository repo = repository(dir);
    repo.save(validData("walk", 1));   // generation 1
    repo.save(validData("walk", 2));   // generation 2 is live; backup.1 holds generation 1
    // Corrupt only the live file; backup.1 remains healthy.
    write(new File(dir, "current.json"), "%%% corrupt garbage %%%");
    StateRepository.LoadResult result = repo.load();
    check(result.data != null, "state heals from backup.1");
    eq(result.source, "backup.1", "backup.1 rescues the state");
    eq(result.data.state.consumed("walk"), 1L, "the previous generation is restored");
    check(result.quarantined, "the corrupt live payload is quarantined");
  }

  static void healFromBackup2(File dir) throws Exception {
    reset(dir);
    StateStore store = new StateStore(dir);
    repository(dir).save(validData("walk", 1));            // gen 1
    // Force two more generations so backup.2 holds generation 1.
    check(store.write(rawPayloadWithWalk(2)), "gen 2 written");
    check(store.write(rawPayloadWithWalk(3)), "gen 3 written");
    // Corrupt live (gen 3) and backup.1 (gen 2); backup.2 (gen 1) must rescue.
    write(new File(dir, "current.json"), "%%% corrupt live %%%");
    write(new File(dir, "current.json.backup.1"), "%%% corrupt backup 1 %%%");
    StateRepository.LoadResult result = repository(dir).load();
    check(result.data != null, "state heals from backup.2");
    eq(result.source, "backup.2", "the oldest intact generation is used");
    check(result.healed, "healing is reported");
    check(result.quarantined, "corrupt candidates are quarantined");
    eq(result.data.state.consumed("walk"), 1L, "the rescued generation is the original one");
    // The rescued payload is restored as live.
    check(read(store.liveFile()).contains("\"walk\""), "the healed payload is persisted as live");
  }

  static void everythingCorruptPreservesBytes(File dir) throws Exception {
    reset(dir);
    StateRepository repo = repository(dir);
    write(new File(dir, "current.json"), "%%% garbage live %%%");
    write(new File(dir, "current.json.backup.1"), "%%% garbage backup 1 %%%");
    write(new File(dir, "current.json.backup.2"), "%%% garbage backup 2 %%%");
    StateRepository.LoadResult result = repo.load();
    eq(result.data, null, "no decodable generation means no data");
    File quarantine = new File(dir, "quarantine");
    File[] quarantined = quarantine.listFiles();
    check(quarantined != null && quarantined.length == 3, "all three corrupt payloads are quarantined");
    boolean sawLive = false;
    for (File file : quarantined) {
      String content = read(file);
      if ("%%% garbage live %%%".equals(content)) sawLive = true;
    }
    check(sawLive, "quarantine preserves the exact corrupt bytes");
    check(!new File(dir, "current.json").exists(), "the corrupt live file is moved aside, not overwritten");
  }

  static void repeatedCorruptionAccumulatesQuarantine(File dir) throws Exception {
    reset(dir);
    StateRepository repo = repository(dir);
    write(new File(dir, "current.json"), "%%% first corruption %%%");
    repo.load();
    write(new File(dir, "current.json"), "%%% second corruption %%%");
    repo.load();
    File[] quarantined = new File(dir, "quarantine").listFiles();
    check(quarantined != null && quarantined.length >= 2, "successive corruptions accumulate in quarantine");
  }

  static void fullCycleThroughRepository(File dir) throws Exception {
    reset(dir);
    StateRepository repo = repository(dir);
    RoutineEngine.Data data = RoutineEngine.freshData(time("2026-02-11 00:00"), UTC);
    RoutineEngine.settle(data, time("2026-02-11 00:20"), time("2026-02-11 00:20"), false, UTC);
    check(repo.save(data), "save succeeds");
    StateRepository.LoadResult result = repo.load();
    check(result.data != null, "saved state reloads");
    eq(result.data.state.consumed("sleep"), 20 * MIN, "the full save/load cycle is lossless");
    eq(result.source, "live", "a healthy store reads from live");
    check(!result.healed, "no healing needed for a healthy store");
  }

  // ------------------------------------------------------------------ helpers

  static StateRepository repository(File dir) {
    return new StateRepository(dir, new StateRepository.Logger() {
      @Override public void warn(String message, Throwable error) { /* quiet in tests */ }
    });
  }

  static RoutineEngine.Data validData(String id, int walkMinutes) {
    try {
      return validDataUnsafe(id, walkMinutes);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  static RoutineEngine.Data validDataUnsafe(String id, int walkMinutes) throws Exception {
    RoutineEngine.Data data = new RoutineEngine.Data();
    data.state = new RoutineEngine.State();
    data.state.phase = RoutineEngine.Phase.TRACKING;
    data.state.activeId = id;
    data.state.dayStart = time("2026-02-11 00:00");
    data.state.nextMidnight = time("2026-02-12 00:00");
    data.state.lastSettleWall = time("2026-02-11 00:00");
    data.state.consumedMs.put(id, (long) walkMinutes);
    for (RoutineEngine.Task task : data.schedule.tasks) {
      data.state.consumedMs.put(task.id, 0L);
      data.state.splitPartIndex.put(task.id, 0);
      RoutineEngine.DayTask snapshot = new RoutineEngine.DayTask();
      snapshot.id = task.id; snapshot.name = task.name; snapshot.icon = task.icon;
      snapshot.plannedMinutes = task.durationMinutes;
      data.state.dayTasks.add(snapshot);
    }
    data.state.consumedMs.put(id, (long) walkMinutes);
    return data;
  }

  static String rawPayloadWithWalk(int consumed) {
    RoutineEngine.Data data = validData("walk", consumed);
    return PayloadCodec.encode(data);
  }

  static File tempDir() throws IOException {
    File dir = File.createTempFile("state-store-test", "");
    if (!dir.delete() || !dir.mkdirs()) throw new IOException("Could not create temp dir");
    return dir;
  }

  static void reset(File dir) throws IOException {
    deleteRecursively(dir);
    if (!dir.mkdirs()) throw new IOException("Could not reset temp dir");
  }

  static void write(File file, String content) throws IOException {
    FileOutputStream out = new FileOutputStream(file);
    try {
      out.write(content.getBytes(StandardCharsets.UTF_8.name()));
    } finally {
      out.close();
    }
  }

  static String read(File file) throws IOException {
    FileInputStream in = new FileInputStream(file);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    try {
      int read;
      while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
    } finally {
      in.close();
    }
    return new String(out.toByteArray(), StandardCharsets.UTF_8.name());
  }

  static long time(String value) throws Exception {
    java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
    format.setTimeZone(UTC);
    return format.parse(value).getTime();
  }

  static void deleteRecursively(File file) {
    if (file == null || !file.exists()) return;
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children != null) for (File child : children) deleteRecursively(child);
    }
    //noinspection ResultOfMethodCallIgnored
    file.delete();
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
