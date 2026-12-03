#!/usr/bin/env bash
# Native verification: one task and one exit status per log, stop at first failure.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd -P)
cd "$ROOT"
MODE=${1:-gate}
LOG_DIR=${JUMLO_BUILD_LOG_DIR:-verification/native}
mkdir -p "$LOG_DIR"
printf 'source_sha=%s\nmode=%s\nextendedMedia=%s\n' "${GITHUB_SHA:-local-uncommitted}" "$MODE" "${JUMLO_NATIVE_EXTENDED_MEDIA:-true}" > "$LOG_DIR/context.txt"
run_task() {
  local label=$1
  shift
  set +e
  bash ./gradlew --no-daemon --console=plain --stacktrace -PextendedMedia="${JUMLO_NATIVE_EXTENDED_MEDIA:-true}" "$@" 2>&1 | tee "$LOG_DIR/$label.log"
  local code=${PIPESTATUS[0]}
  set -e
  printf '%s\t%s\n' "$label" "$code" >> "$LOG_DIR/exit-codes.tsv"
  return "$code"
}
: > "$LOG_DIR/exit-codes.tsv"
case "$MODE" in
  gate)
    run_task configuration help
    run_task debug :app:assembleDirectDebug
    run_task unit :app:testDirectDebugUnitTest
    run_task lint :app:lintDirectDebug
    run_task release :app:assembleDirectRelease
    run_task release-bundle :app:bundlePlayRelease
    if [[ "${JUMLO_NATIVE_EXTENDED_MEDIA:-true}" == "true" ]]; then
      python3 scripts/inspect-media-artifact.py \
        app/build/outputs/apk/direct/debug/*.apk app/build/outputs/apk/direct/release/*.apk \
        > "$LOG_DIR/media-content.jsonl"
    else
      python3 scripts/inspect-standard-artifact.py \
        app/build/outputs/apk/direct/debug/*.apk app/build/outputs/apk/direct/release/*.apk \
        app/build/outputs/bundle/playRelease/*.aab --output "$LOG_DIR/standard-content.json"
    fi
    sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    zipalign_bin="$sdk/build-tools/36.0.0/zipalign"
    if [[ -z "$sdk" || ! -x "$zipalign_bin" ]]; then
      echo "ERROR: zipalign not found at $zipalign_bin; set ANDROID_HOME" >&2
      exit 1
    fi
    : > "$LOG_DIR/apk-zip-alignment.log"
    for apk in app/build/outputs/apk/direct/debug/*.apk app/build/outputs/apk/direct/release/*.apk; do
      [[ -f "$apk" ]] || { echo "ERROR: expected built APK missing: $apk" >&2; exit 1; }
      printf 'Checking %s\n' "$apk" | tee -a "$LOG_DIR/apk-zip-alignment.log"
      "$zipalign_bin" -c -P 16 4 "$apk" 2>&1 | tee -a "$LOG_DIR/apk-zip-alignment.log"
      printf 'PASS\n' | tee -a "$LOG_DIR/apk-zip-alignment.log"
    done
    run_task benchmark-compile :app:assembleBenchmark :benchmark:assembleBenchmark
    run_task media-dependencies :app:dependencies --configuration directReleaseRuntimeClasspath
    if [[ "${JUMLO_NATIVE_EXTENDED_MEDIA:-true}" == "true" ]]; then
      if ! grep -q 'youtubedl-android:library' "$LOG_DIR/media-dependencies.log"; then
        echo 'ERROR: full-media release is missing its media runtime' >&2
        exit 1
      fi
    elif grep -q 'youtubedl-android:library' "$LOG_DIR/media-dependencies.log"; then
      echo 'ERROR: explicitly requested lite release includes the media runtime' >&2
      exit 1
    fi
    ;;
  instrumentation) run_task instrumentation :app:connectedDirectDebugAndroidTest ;;
  baseline)
    run_task baseline :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.jumlo.benchmark.BaselineProfileGenerator
    ;;
  benchmark)
    run_task benchmark :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.jumlo.benchmark.StartupBenchmark
    ;;
  *) echo 'Usage: scripts/verify-native.sh gate|instrumentation|baseline|benchmark' >&2; exit 2 ;;
esac
