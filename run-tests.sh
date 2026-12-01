#!/usr/bin/env bash
# Runs the pure-JVM engine test suite (no Android needed). Exits non-zero on failure.
#
# Two environments are supported:
#   1. A normal JDK on PATH (CI, developer machines) - used as-is.
#   2. Offline/Java-less environments: a jdk4py JRE (pip install jdk4py) plus the
#      Eclipse ECJ 3.26.0 compiler jar, auto-provisioned under .tools/ecj/ from a
#      GitHub-mirrored, sha1-verified copy of the Maven Central artifact. This path
#      compiles against the JRE's own java.se modules, so tools/stubs/ is not used.
set -euo pipefail
cd "$(dirname "$0")"

OUT=build-tests
rm -rf "$OUT"
mkdir -p "$OUT"

ENGINE_SOURCES=( \
  app/src/main/java/com/timeline24/tracker/core/TrackerEngine.java \
  app/src/main/java/com/timeline24/tracker/core/RoutineEngine.java \
  app/src/main/java/com/timeline24/tracker/core/Fmt.java \
  app/src/main/java/com/timeline24/tracker/core/MiniJson.java \
  app/src/main/java/com/timeline24/tracker/core/Segments.java \
  app/src/main/java/com/timeline24/tracker/core/StateStore.java \
  app/src/main/java/com/timeline24/tracker/core/Migrations.java \
  app/src/main/java/com/timeline24/tracker/core/PayloadCodec.java \
  app/src/main/java/com/timeline24/tracker/core/StateRepository.java \
  app/src/main/java/com/timeline24/tracker/core/WidgetHeaderModel.java \
  app/src/main/java/com/timeline24/tracker/ui/Palette.java )
TEST_SOURCES=( \
  tools/tests/EngineTest.java \
  tools/tests/RoutineEngineTest.java \
  tools/tests/WidgetHeaderModelTest.java \
  tools/tests/MigrationsTest.java \
  tools/tests/SegmentsTest.java \
  tools/tests/DstTest.java \
  tools/tests/StateStoreTest.java \
  tools/tests/PaletteTest.java )

SOURCES=()
for f in "${ENGINE_SOURCES[@]}" "${TEST_SOURCES[@]}"; do
  [ -f "$f" ] && SOURCES+=("$f")
done
TEST_MAINS=()
for f in "${TEST_SOURCES[@]}"; do
  [ -f "$f" ] && TEST_MAINS+=("$(basename "$f" .java)")
done

if command -v javac >/dev/null 2>&1 && command -v java >/dev/null 2>&1; then
  echo "Using system JDK: $(command -v javac)"
  javac -encoding UTF-8 -d "$OUT" "${SOURCES[@]}"
  for t in "${TEST_MAINS[@]}"; do java -cp "$OUT" "$t"; done
  exit 0
fi

# --- offline fallback: jdk4py JRE + ECJ compiler jar (auto-provisioned under .tools/)
JH="${JAVA_HOME:-}"
if [ -z "$JH" ]; then
  if [ -d .venv-jdk/lib/python3.11/site-packages/jdk4py/java-runtime ]; then
    JH=.venv-jdk/lib/python3.11/site-packages/jdk4py/java-runtime
  elif python3 -c 'import jdk4py' >/dev/null 2>&1; then
    JH="$(python3 -c 'import jdk4py, os; print(os.path.dirname(jdk4py.__file__) + "/java-runtime")')"
  fi
fi
ECJ_JAR="${ECJ_JAR:-.tools/ecj/ecj-3.26.0.jar}"
ECJ_SHA1=4837be609a3368a0f7e7cf0dc1bdbc7fe94993de
if [ ! -f "$ECJ_JAR" ]; then
  echo "ECJ compiler jar missing at $ECJ_JAR; attempting to provision it..."
  mkdir -p "$(dirname "$ECJ_JAR")"
  # sha1-pinned mirror of org/eclipse/jdt/ecj/3.26.0/ecj-3.26.0.jar (Maven Central),
  # fetched via the GitHub contents/git-blobs API as a raw binary blob.
  gh api repos/TanNgo11/identity-svc/git/blobs/8333636f7ca9a86bab21e43e4b68ae1cfa375f3b \
    --jq .content | base64 -d > "$ECJ_JAR"
fi
echo "$ECJ_SHA1  $ECJ_JAR" | sha1sum -c - >/dev/null || { echo "ERROR: ECJ sha1 mismatch for $ECJ_JAR" >&2; exit 1; }
if [ -z "$JH" ]; then
  echo "ERROR: no javac available and no jdk4py JRE found." >&2
  echo "       Install a JDK 8+, or: python3 -m pip install --break-system-packages jdk4py" >&2
  exit 1
fi
echo "Using offline JRE toolchain at $JH with ECJ 3.26.0"
"$JH/bin/java" -cp "$ECJ_JAR" org.eclipse.jdt.internal.compiler.batch.Main \
  -encoding UTF-8 -source 1.8 -target 1.8 -nowarn \
  -d "$OUT" "${SOURCES[@]}"
for t in "${TEST_MAINS[@]}"; do "$JH/bin/java" -cp "$OUT" "$t"; done
