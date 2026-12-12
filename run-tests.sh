#!/usr/bin/env bash
# Runs the pure-JVM engine test suite (no Android needed). Exits non-zero on failure.
set -euo pipefail
cd "$(dirname "$0")"

OUT=build-tests
rm -rf "$OUT"
mkdir -p "$OUT"

javac -encoding UTF-8 -d "$OUT" \
  app/src/main/java/com/timeline24/tracker/core/TrackerEngine.java \
  app/src/main/java/com/timeline24/tracker/core/RoutineEngine.java \
  app/src/main/java/com/timeline24/tracker/core/Palette.java \
  app/src/main/java/com/timeline24/tracker/core/BackupCodec.java \
  app/src/main/java/com/timeline24/tracker/core/Reports.java \
  app/src/main/java/com/timeline24/tracker/core/Fmt.java \
  tools/tests/EngineTest.java \
  tools/tests/RoutineEngineTest.java

java -cp "$OUT" EngineTest
java -cp "$OUT" RoutineEngineTest
