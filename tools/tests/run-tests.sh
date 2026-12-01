#!/usr/bin/env bash
# Runs every JVM-side test suite for the tracking engine and its pure-Java boundary code.
# Phase 0 baseline: 1,102,640 spec checks + 200 strict-mode assertions, 0 failures.
set -euo pipefail
cd "$(dirname "$0")/../.."
mkdir -p build-tests
javac -encoding UTF-8 -d build-tests \
  app/src/main/java/com/timeline24/tracker/core/TrackerEngine.java \
  app/src/main/java/com/timeline24/tracker/core/RoutineEngine.java \
  app/src/main/java/com/timeline24/tracker/core/Fmt.java \
  app/src/main/java/com/timeline24/tracker/core/Json.java \
  app/src/main/java/com/timeline24/tracker/core/PayloadStore.java \
  app/src/main/java/com/timeline24/tracker/core/WidgetHeaderModel.java \
  app/src/main/java/com/timeline24/tracker/RoutineCodec.java
javac -encoding UTF-8 -cp build-tests -d build-tests tools/tests/*.java
java -cp build-tests EngineTest
java -cp build-tests RoutineEngineTest
java -cp build-tests com.timeline24.tracker.core.WidgetHeaderModelTest
java -cp build-tests com.timeline24.tracker.core.SegmentLogTest
java -cp build-tests com.timeline24.tracker.core.DstTest
java -cp build-tests com.timeline24.tracker.core.CodecMigrationTest
java -cp build-tests com.timeline24.tracker.core.PayloadStoreTest
echo "ALL TEST SUITES PASSED"
