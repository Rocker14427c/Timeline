package com.timeline24.tracker.core;

import java.io.File;
import java.io.FileWriter;
import java.nio.file.Files;

/**
 * PayloadStore guarantees: atomic save with rolling backup; recovery from backup when the
 * primary is undecodable; quarantine of bad payloads (never silently overwritten).
 */
public final class PayloadStoreTest {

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

  static final PayloadStore.Decoder GOOD = new PayloadStore.Decoder() {
    @Override public boolean accepts(String payload) {
      return payload != null && payload.startsWith("ok:");
    }
  };

  static File tempDir() throws Exception {
    File dir = Files.createTempDirectory("payload-store-test").toFile();
    dir.deleteOnExit();
    return dir;
  }

  static void write(File file, String content) throws Exception {
    FileWriter writer = new FileWriter(file);
    writer.write(content);
    writer.close();
  }

  static String read(File file) throws Exception {
    return new String(Files.readAllBytes(file.toPath()), "UTF-8");
  }

  static void saveAndLoadRoundTrip() throws Exception {
    PayloadStore store = new PayloadStore(tempDir(), "state");
    store.save("ok:first");
    PayloadStore.LoadResult result = store.load(GOOD);
    eq(result.payload, "ok:first", "saved payload loads");
    eq(result.source, PayloadStore.Source.PRIMARY, "primary is the first source");
    check(!result.quarantined, "no quarantine on clean load");
  }

  static void rollingBackupRecoversCorruptPrimary() throws Exception {
    File dir = tempDir();
    PayloadStore store = new PayloadStore(dir, "state");
    store.save("ok:first");
    store.save("ok:second"); // first rotates to backup
    write(new File(dir, "state.json"), "garbage-not-decodable"); // corrupt the primary
    PayloadStore.LoadResult result = store.load(GOOD);
    eq(result.payload, "ok:first", "backup is served when the primary is corrupt");
    eq(result.source, PayloadStore.Source.BACKUP, "source reports backup recovery");
    check(result.quarantined, "corrupt primary is quarantined, not silently replaced");
  }

  static void bothCorruptQuarantinesAndReports() throws Exception {
    File dir = tempDir();
    PayloadStore store = new PayloadStore(dir, "state");
    store.save("ok:first");
    store.save("ok:second");
    write(new File(dir, "state.json"), "garbage-a");
    write(new File(dir, "state.bak.json"), "garbage-b");
    PayloadStore.LoadResult result = store.load(GOOD);
    check(result.payload == null, "no data is invented when both payloads are corrupt");
    eq(result.source, PayloadStore.Source.FRESH_AFTER_QUARANTINE, "caller may start fresh");
    check(result.quarantined, "caller is told (never a silent wipe)");
    File quarantine = new File(dir, "state.quarantine");
    check(quarantine.exists(), "first corrupt payload preserved");
    check(read(quarantine).equals("garbage-a") || read(quarantine).equals("garbage-b"),
        "quarantine holds the original bytes");
  }

  static void quarantinePayloadKeepsBytes() throws Exception {
    File dir = tempDir();
    PayloadStore store = new PayloadStore(dir, "state");
    store.quarantinePayload("legacy-payload-bytes");
    File quarantine = new File(dir, "state.quarantine");
    check(quarantine.exists(), "quarantine file created");
    eq(read(quarantine), "legacy-payload-bytes", "quarantined payload preserved verbatim");
    store.quarantinePayload("second");
    check(new File(dir, "state.quarantine.2").exists(), "second quarantine gets its own file");
  }

  static void atomicSaveReplacesWholeFile() throws Exception {
    File dir = tempDir();
    PayloadStore store = new PayloadStore(dir, "state");
    store.save("ok:one");
    store.save("ok:two");
    store.save("ok:three");
    PayloadStore.LoadResult result = store.load(GOOD);
    eq(result.payload, "ok:three", "latest save wins");
    eq(read(new File(dir, "state.bak.json")), "ok:two", "backup holds the previous save");
    check(!new File(dir, "state.tmp").exists(), "no temp file is left behind");
  }

  public static void main(String[] args) throws Exception {
    saveAndLoadRoundTrip();
    rollingBackupRecoversCorruptPrimary();
    bothCorruptQuarantinesAndReports();
    quarantinePayloadKeepsBytes();
    atomicSaveReplacesWholeFile();
    System.out.println("PayloadStore: " + checks + " checks, " + fails + " failures");
    if (fails > 0) System.exit(1);
    System.out.println("PAYLOAD STORE TESTS PASSED");
  }
}
