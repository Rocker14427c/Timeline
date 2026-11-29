#!/usr/bin/env bash
# Runs the pure-JVM engine test suite (no Android needed). Exits non-zero on failure.
# Uses ECJ (Eclipse Java Compiler) instead of javac — no JDK required.
set -euo pipefail
cd "$(dirname "$0")"

TOOLCHAIN="${TOOLCHAIN:-/home/user/Timeline/toolchain}"
ECJ="$TOOLCHAIN/libs/ecj.jar"
ANDROID_JAR="$TOOLCHAIN/android-34.jar"
OUT=build-tests
JAVA="${JAVA_HOME:-/usr/local/lib/python3.11/dist-packages/jdk4py/java-runtime}/bin/java"

if [ ! -f "$ECJ" ]; then
  echo "ERROR: ecj.jar not found at $ECJ (set TOOLCHAIN)" >&2
  exit 1
fi
if [ ! -f "$ANDROID_JAR" ]; then
  echo "ERROR: android-34.jar not found at $ANDROID_JAR (set TOOLCHAIN)" >&2
  exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT"

"$JAVA" -cp "$ECJ" org.eclipse.jdt.internal.compiler.batch.Main \
  -encoding UTF-8 -source 8 -target 8 -nowarn \
  -bootclasspath "$ANDROID_JAR" \
  -d "$OUT" \
  app/src/main/java/com/timeline24/tracker/core/TrackerEngine.java \
  app/src/main/java/com/timeline24/tracker/core/Plan.java \
  app/src/main/java/com/timeline24/tracker/core/Fmt.java \
  tools/tests/EngineTest.java

"$JAVA" -cp "$OUT" EngineTest
