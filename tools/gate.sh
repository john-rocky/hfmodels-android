#!/bin/bash
# A3 catalog gate on ONE named device: every bundled chat entry (or the ones given), one at a time,
# through inspect -> download (Hub) -> prepare per profile -> generate, evicting between entries.
#   export ANDROID_SERIAL=<serial>
#   tools/gate.sh [model-id ...]           # default: every chat entry of the catalog, smallest default-variant file first
#   tools/gate_to_verification.py litertlm/results/<log> --date <date> > verification/<date>-<device>.json
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"; ROOT="$(cd "$HERE/.." && pwd)"
: "${ANDROID_SERIAL:?export ANDROID_SERIAL=<serial> first}"
export JAVA_HOME="${JAVA_HOME:-/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home}"
ENTRIES=("$@")
[ ${#ENTRIES[@]} -eq 0 ] && ENTRIES=($(python3 "$HERE/catalog_order.py" "$ROOT/core/src/main/assets/hfmodels/catalog.json" --task chat))
OUT="$ROOT/litertlm/results"; mkdir -p "$OUT"
DEV=$(adb shell getprop ro.product.model | tr -d '\r')
case "$DEV" in SM-S942*) PHONE=galaxy-s26 ;; *) PHONE=$(printf '%s' "$DEV" | tr '[:upper:]' '[:lower:]' | sed -e 's/[^a-z0-9][^a-z0-9]*/-/g' -e 's/^-//' -e 's/-$//') ;; esac; PHONE=${PHONE:-unknown-phone}   # the record is named after the phone, never its serial
LOG="$OUT/$(date +%Y-%m-%d-%H%M)-$PHONE-$(grep '^litertlmVersion=' "$ROOT/gradle.properties" | cut -d= -f2)-a3-gate.log"
{
  echo "# hfmodels A3 catalog gate  date=$(date -u +%FT%TZ) serial=<serial> device=$DEV build=$(adb shell getprop ro.build.display.id | tr -d '\r') android=$(adb shell getprop ro.build.version.release | tr -d '\r')"
  echo "# git=$(git -C "$ROOT" rev-parse --short HEAD) catalog=$(shasum -a 256 "$ROOT/core/src/main/assets/hfmodels/catalog.json" | cut -c1-12) free_before=$(adb shell df /data | tail -1 | awk '{print $4}')K thermal=$(adb shell dumpsys thermalservice | grep -m1 'Thermal Status' | tr -d '\r')"
} | tee "$LOG"
cd "$ROOT"
for e in "${ENTRIES[@]}"; do
  echo "# entry=$e start=$(date -u +%FT%TZ) free=$(adb shell df /data | tail -1 | awk '{print $4}')K thermal=$(adb shell dumpsys thermalservice | grep -m1 'Thermal Status' | tr -d '\r')" | tee -a "$LOG"
  adb logcat -c
  GOUT="$OUT/_gate_gradle_$(echo "$e" | tr '/' '_').out"
  ./gradlew --no-daemon -q :litertlm:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
    -Pandroid.testInstrumentationRunnerArguments.class=io.github.johnrocky.hfmodels.litertlm.CatalogGateTest \
    -Pandroid.testInstrumentationRunnerArguments.entries="$e" > "$GOUT" 2>&1
  RC=$?
  echo "# gradle rc=$RC end=$(date -u +%FT%TZ)" | tee -a "$LOG"
  # never list a tag twice in -s (the last priority wins): hfmodels-a3:I already includes E
  adb logcat -d -b main,system,crash -s hfmodels-a3:I hfmodels:I AndroidRuntime:E DEBUG:F lmkd:I > "$OUT/_gate_logcat.tmp"
  cat "$OUT/_gate_logcat.tmp" >> "$LOG"
  if [ $RC -ne 0 ] && ! grep -q "RESULT ok=.* model=$e " "$OUT/_gate_logcat.tmp"; then
    # The test process died before it could print a RESULT (an OOM kill leaves no Java exception and no tombstone):
    # record the death as the harness saw it, one FAIL per profile of the default variant, so the catalog carries it.
    python3 "$HERE/gate_death.py" "$ROOT/core/src/main/assets/hfmodels/catalog.json" "$e" "$DEV" "$(adb shell getprop ro.build.display.id | tr -d '\r')" "$(grep '^litertlmVersion=' "$ROOT/gradle.properties" | cut -d= -f2)" | tee -a "$LOG"
    echo "# NOTE the entry's cached file was not evicted (the test died); it is kept for a re-run, delete it by hand if space is short" | tee -a "$LOG"
  fi
  grep -E 'RESULT|EVICT|PLAN' "$LOG" | grep -F "model=$e" | cut -c34-300 | tail -8
done
echo "log: $LOG"
