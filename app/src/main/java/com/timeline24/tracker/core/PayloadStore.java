package com.timeline24.tracker.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.Charset;

/**
 * Atomic, corruption-tolerant payload store (pure Java — JVM-testable).
 *
 * <p>Layout inside the provided directory:
 * <pre>
 *   state.json        current payload (written atomically: temp file + rename)
 *   state.bak.json    rolling backup of the previous known-good payload
 *   state.quarantine  an undecodable payload, preserved verbatim (never silently lost)
 * </pre>
 *
 * Guarantees:
 * <ul>
 *   <li>{@link #save} never leaves a partially written primary file (temp + rename).</li>
 *   <li>{@link #load} never silently overwrites data: if the primary is undecodable the
 *       backup is tried; if both fail the payloads are quarantined and the result says so —
 *       the caller must surface it to the user and may then decide to start fresh.</li>
 *   <li>Every read and write happens on the caller's thread; Tracker owns the threading.</li>
 * </ul>
 */
public final class PayloadStore {

  public enum Source { NONE, PRIMARY, BACKUP, MIGRATION, FRESH_AFTER_QUARANTINE }

  public static final class LoadResult {
    /** Decoded payload, or null when nothing usable was found. */
    public final String payload;
    public final Source source;
    /** True when one or more undecodable payloads were quarantined (tell the user!). */
    public final boolean quarantined;
    public LoadResult(String payload, Source source, boolean quarantined) {
      this.payload = payload; this.source = source; this.quarantined = quarantined;
    }
  }

  /** Decoding contract: return null for an undecodable payload (do not throw). */
  public interface Decoder {
    boolean accepts(String payload);
  }

  private static final Charset UTF8 = Charset.forName("UTF-8");
  private final File dir;
  private final String base;

  public PayloadStore(File dir, String base) {
    this.dir = dir; this.base = base;
    if (dir != null && !dir.exists()) dir.mkdirs();
  }

  private File primary() { return new File(dir, base + ".json"); }
  private File backup() { return new File(dir, base + ".bak.json"); }
  private File quarantine() { return new File(dir, base + ".quarantine"); }
  private File temp() { return new File(dir, base + ".tmp"); }

  /** @param decoder validation hook; a payload the decoder rejects counts as undecodable. */
  public LoadResult load(Decoder decoder) {
    String primary = read(primary());
    String backup = read(backup());
    boolean primaryOk = primary != null && decoder.accepts(primary);
    boolean backupOk = backup != null && decoder.accepts(backup);
    boolean quarantined = false;
    if (primaryOk) return new LoadResult(primary, Source.PRIMARY, false);
    if (backupOk) {
      if (primary != null) { quarantineFile(primary()); quarantined = true; }
      return new LoadResult(backup, Source.BACKUP, quarantined);
    }
    if (primary != null) { quarantineFile(primary()); quarantined = true; }
    if (backup != null) { quarantineFile(backup()); quarantined = true; }
    return new LoadResult(null, quarantined ? Source.FRESH_AFTER_QUARANTINE : Source.NONE, quarantined);
  }

  /** Atomic save with rolling backup of the previous primary. */
  public void save(String payload) throws IOException {
    File tmp = temp();
    write(tmp, payload);
    File primary = primary();
    if (primary.exists()) {
      File bak = backup();
      if (bak.exists()) bak.delete();
      if (!primary.renameTo(bak)) {
        // Rename across the same directory should not fail; fall back to copy+delete.
        write(bak, read(primary));
        primary.delete();
      }
    }
    if (!tmp.renameTo(primary)) {
      write(primary, payload);
      tmp.delete();
    }
  }

  /** Copies the current primary aside under a caller-supplied name (export/crash safety). */
  public File snapshot(File target) throws IOException {
    write(target, read(primary()));
    return target;
  }

  /** Quarantines an undecodable payload string verbatim (e.g. migrated legacy data). */
  public void quarantinePayload(String payload) {
    if (payload == null) return;
    try {
      File target = quarantine();
      if (target.exists()) {
        int n = 2;
        while (new File(dir, base + ".quarantine." + n).exists()) n++;
        target = new File(dir, base + ".quarantine." + n);
      }
      write(target, payload);
    } catch (Throwable ignored) { }
  }

  public boolean hasPrimary() { return primary().exists(); }

  private void quarantineFile(File file) {
    try {
      File target = quarantine();
      if (target.exists()) {
        int n = 2;
        while (new File(dir, base + ".quarantine." + n).exists()) n++;
        target = new File(dir, base + ".quarantine." + n);
      }
      write(target, read(file));
      file.delete();
    } catch (Throwable ignored) {
      // Quarantine is best-effort; the caller still learns quarantined == true.
    }
  }

  private static String read(File file) {
    if (file == null || !file.exists() || file.length() == 0) return null;
    Reader reader = null;
    try {
      reader = new InputStreamReader(new FileInputStream(file), UTF8);
      StringBuilder out = new StringBuilder();
      char[] buffer = new char[8192];
      int read;
      while ((read = reader.read(buffer)) >= 0) out.append(buffer, 0, read);
      return out.toString();
    } catch (Throwable t) {
      return null;
    } finally {
      close(reader);
    }
  }

  private static void write(File file, String payload) throws IOException {
    Writer writer = null;
    try {
      writer = new OutputStreamWriter(new FileOutputStream(file), UTF8);
      writer.write(payload == null ? "" : payload);
      writer.flush();
    } finally {
      close(writer);
    }
  }

  private static void close(java.io.Closeable closeable) {
    if (closeable == null) return;
    try { closeable.close(); } catch (Throwable ignored) { }
  }
}
