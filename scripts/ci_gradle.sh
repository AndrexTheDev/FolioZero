#!/bin/bash
# Führt einen Gradle-Befehl aus; bei Fehler werden die wichtigsten
# Fehlerzeilen als GitHub-Annotations ( ::error:: ) ausgegeben,
# damit sie über die Check-Runs-API lesbar sind (Log-Download ist
# in manchen Umgebungen nicht möglich).
set -o pipefail
GRADLE_BIN="${GRADLE_BIN:-gradle}"
if [ -x ./gradlew ]; then GRADLE_BIN=./gradlew; fi
echo "=== CI: $GRADLE_BIN $*"
"$GRADLE_BIN" "$@" 2>&1 | tee /tmp/gradle-out.log
code=${PIPESTATUS[0]}
if [ "$code" -ne 0 ]; then
  echo "--- Fehler-Auszug (Annotations) ---"
  grep -E "^e: |error:|FAILURE|What went wrong|Could not|Unresolved|Caused by|Execution failed|Compilation error|FAILED|AssertionError|expected:|but was:|tests completed|org.junit|Exception" /tmp/gradle-out.log | grep -v "^> Task" | head -60 | while IFS= read -r line; do
    clean=$(echo "$line" | tr -d '\r' | cut -c1-500)
    echo "::error::$clean"
  done
  echo "::error::--- Log-Ende ---"
  tail -25 /tmp/gradle-out.log | while IFS= read -r line; do
    clean=$(echo "$line" | tr -d '\r' | cut -c1-500)
    echo "::error::$clean"
  done
  echo "--- Ende Auszug, Exit-Code $code ---"
  exit "$code"
fi
