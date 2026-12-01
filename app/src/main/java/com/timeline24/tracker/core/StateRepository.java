package com.timeline24.tracker.core;

import java.io.File;
import java.util.List;

/**
 * Load/save orchestration for the persisted payload. Wraps {@link StateStore} (file mechanics)
 * with decode + migration validation and the quarantine-instead-of-wipe rule:
 *
 * <ol>
 *   <li>Every readable candidate (live, backup.1, backup.2) is tried in order. The first one
 *   that decodes wins; if it was not the live file it is restored as live (self-healing).</li>
 *   <li>Candidates that fail to decode are quarantined with their bytes preserved — never
 *   overwritten, never silently discarded.</li>
 *   <li>Only when every candidate fails does {@link #load()} report no data; the caller then
 *   runs a one-shot legacy migration or a fresh install.</li>
 * </ol>
 */
public final class StateRepository {

  /** Receives human-readable warnings; the app logs these with its own tag. */
  public interface Logger { void warn(String message, Throwable error); }

  public static final class LoadResult {
    /** The decoded payload, or null when nothing decodable (caller starts fresh or migrates). */
    public final RoutineEngine.Data data;
    /** "live", "backup.1", "backup.2", or null when no candidate existed/decoded. */
    public final String source;
    /** True when the winning candidate was not the live file (a backup healed the state). */
    public final boolean healed;
    /** True when at least one undecodable payload was quarantined during the load. */
    public final boolean quarantined;

    LoadResult(RoutineEngine.Data data, String source, boolean healed, boolean quarantined) {
      this.data = data; this.source = source; this.healed = healed; this.quarantined = quarantined;
    }
  }

  private final StateStore store;
  private final Logger logger;

  public StateRepository(File directory, Logger logger) {
    this.store = new StateStore(directory);
    this.logger = logger == null ? new Logger() {
      @Override public void warn(String message, Throwable error) {}
    } : logger;
  }

  public File directory() { return store.liveFile().getParentFile(); }

  /** Reads and validates the payload; corrupt bytes are quarantined as a side effect. */
  public synchronized LoadResult load() {
    List<StateStore.Candidate> candidates = store.readCandidates();
    boolean sawAny = false;
    boolean quarantined = false;
    for (StateStore.Candidate candidate : candidates) {
      sawAny = true;
      RoutineEngine.Data data = PayloadCodec.decode(candidate.payload);
      if (data != null) {
        boolean healed = !"live".equals(candidate.source);
        if (healed) {
          // Persist the recovered payload as live; backups stay untouched for forensics.
          store.write(PayloadCodec.encode(data));
          logger.warn("Tracker state healed from " + candidate.source
              + " after the live payload failed to decode", null);
        }
        return new LoadResult(data, candidate.source, healed, quarantined);
      }
      File moved = store.quarantine(candidate.payload, candidate.source);
      quarantined = true;
      logger.warn("Quarantined undecodable tracker payload from " + candidate.source
          + (moved == null ? " (quarantine failed; bytes remain on disk)" : " at " + moved.getPath()), null);
    }
    return new LoadResult(null, sawAny ? null : null, false, quarantined);
  }

  /** Encodes and atomically replaces the live payload (with backup rotation). */
  public synchronized boolean save(RoutineEngine.Data data) {
    if (data == null) return false;
    try {
      return store.write(PayloadCodec.encode(data));
    } catch (RuntimeException e) {
      logger.warn("Could not encode tracker state for persistence", e);
      return false;
    }
  }

  /** Raw live payload, for tests and diagnostics; null when absent. */
  public synchronized String rawLive() {
    List<StateStore.Candidate> candidates = store.readCandidates();
    for (StateStore.Candidate candidate : candidates) {
      if ("live".equals(candidate.source)) return candidate.payload;
    }
    return null;
  }

  /** Test hook: wipes everything this repository manages. */
  public synchronized void deleteAllForTests() {
    store.deleteAllForTests();
  }
}
