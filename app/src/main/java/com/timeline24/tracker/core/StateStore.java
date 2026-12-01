package com.timeline24.tracker.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * File-backed store with atomic replacement and rolling backups.
 *
 * <p>Layout inside the given directory:
 * <ul>
 *   <li>{@code current.json} — the live payload</li>
 *   <li>{@code current.json.backup.1} / {@code .backup.2} — previous two payloads</li>
 *   <li>{@code quarantine/*.json} — payloads that failed to decode, preserved for forensics
 *   and manual recovery (never silently overwritten or deleted)</li>
 * </ul>
 *
 * <p>Writes go to a temporary file which is fsync'd and then renamed over the live file, so a
 * crash mid-write can never leave a half-written payload behind. Backups are rotated just
 * before the live file is replaced. A rename does not fsync the directory entry on every
 * filesystem; that residual risk is documented and accepted for a local-only store.
 *
 * <p>This class is deliberately ignorant of JSON: callers validate payloads themselves via
 * {@link #readCandidates()}.
 */
public final class StateStore {

  public static final String LIVE_NAME = "current.json";
  public static final String BACKUP_SUFFIX = ".backup.";
  public static final int BACKUP_COUNT = 2;
  public static final String QUARANTINE_DIR = "quarantine";

  /** One readable candidate from disk; {@link #source} is for logging ("live", "backup.1", ...). */
  public static final class Candidate {
    public final String source;
    public final String payload;
    Candidate(String source, String payload) { this.source = source; this.payload = payload; }
  }

  private final File dir;

  public StateStore(File dir) {
    if (dir == null) throw new IllegalArgumentException("State directory is required");
    this.dir = dir;
  }

  public File liveFile() { return new File(dir, LIVE_NAME); }

  /** Candidates in priority order: live, backup.1, backup.2. Missing files are skipped. */
  public List<Candidate> readCandidates() {
    List<Candidate> out = new ArrayList<Candidate>();
    String live = readIfExists(liveFile());
    if (live != null) out.add(new Candidate("live", live));
    for (int i = 1; i <= BACKUP_COUNT; i++) {
      File backup = new File(dir, LIVE_NAME + BACKUP_SUFFIX + i);
      String payload = readIfExists(backup);
      if (payload != null) out.add(new Candidate("backup." + i, payload));
    }
    return out;
  }

  /**
   * Atomically replaces the live payload, rotating the previous live file into backup.1 and
   * backup.1 into backup.2. Returns true when the new payload is durably on disk.
   */
  public boolean write(String payload) {
    if (payload == null) return false;
    File tmp = null;
    try {
      if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return false;
      tmp = new File(dir, LIVE_NAME + ".tmp");
      FileOutputStream out = new FileOutputStream(tmp);
      try {
        out.write(payload.getBytes("UTF-8"));
        out.flush();
        out.getFD().sync();
      } finally {
        out.close();
      }
      rotateBackups();
      if (!tmp.renameTo(liveFile())) {
        // Fall back to copy+delete for filesystems without rename support.
        if (!copy(tmp, liveFile())) return false;
        // Best effort cleanup; the tmp file never carries user data beyond the payload itself.
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
      }
      tmp = null;
      return true;
    } catch (IOException e) {
      return false;
    } finally {
      if (tmp != null) {
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
      }
    }
  }

  /**
   * Moves an undecodable payload aside into quarantine/ preserving its exact bytes and the
   * time it was found. The live file is left absent so a fresh payload can be written.
   * @return the quarantine file, or null when quarantining failed
   */
  public File quarantine(String payload, String source) {
    try {
      File quarantine = new File(dir, QUARANTINE_DIR);
      if (!quarantine.isDirectory() && !quarantine.mkdirs() && !quarantine.isDirectory()) return null;
      String stamp = String.valueOf(System.nanoTime());
      String safeSource = source == null ? "unknown" : source.replace(".", "-");
      File target = new File(quarantine, "payload-" + stamp + "-" + safeSource + ".json");
      int attempt = 0;
      while (target.exists() && attempt++ < 100) {
        target = new File(quarantine, "payload-" + stamp + "-" + attempt + "-" + safeSource + ".json");
      }
      FileOutputStream out = new FileOutputStream(target);
      try {
        out.write(payload.getBytes("UTF-8"));
        out.flush();
        out.getFD().sync();
      } finally {
        out.close();
      }
      File live = liveFile();
      if (live.isFile()) {
        String liveBytes = readIfExists(live);
        if (liveBytes != null && liveBytes.equals(payload)) {
          //noinspection ResultOfMethodCallIgnored
          live.delete();
        }
      }
      return target;
    } catch (IOException e) {
      return null;
    }
  }

  /** Drops every byte this class manages; used only by tests and explicit user resets. */
  public void deleteAllForTests() {
    deleteRecursively(liveFile());
    for (int i = 1; i <= BACKUP_COUNT; i++) {
      //noinspection ResultOfMethodCallIgnored
      new File(dir, LIVE_NAME + BACKUP_SUFFIX + i).delete();
    }
    deleteRecursively(new File(dir, QUARANTINE_DIR));
  }

  private void rotateBackups() {
    File live = liveFile();
    if (!live.isFile()) return;
    File backup2 = new File(dir, LIVE_NAME + BACKUP_SUFFIX + 2);
    File backup1 = new File(dir, LIVE_NAME + BACKUP_SUFFIX + 1);
    //noinspection ResultOfMethodCallIgnored
    backup2.delete();
    if (backup1.isFile()) {
      if (!backup1.renameTo(backup2)) copy(backup1, backup2);
    }
    //noinspection ResultOfMethodCallIgnored
    if (live.renameTo(backup1)) return;
    copy(live, backup1);
  }

  private static String readIfExists(File file) {
    if (file == null || !file.isFile()) return null;
    try {
      FileInputStream in = new FileInputStream(file);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      try {
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
      } finally {
        in.close();
      }
      return new String(out.toByteArray(), "UTF-8");
    } catch (IOException e) {
      return null;
    }
  }

  private static boolean copy(File from, File to) {
    try {
      FileInputStream in = new FileInputStream(from);
      FileOutputStream out = new FileOutputStream(to);
      byte[] buffer = new byte[8192];
      try {
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        out.flush();
        out.getFD().sync();
      } finally {
        in.close();
        out.close();
      }
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  private static void deleteRecursively(File file) {
    if (file == null || !file.exists()) return;
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children != null) for (File child : children) deleteRecursively(child);
    }
    //noinspection ResultOfMethodCallIgnored
    file.delete();
  }
}
