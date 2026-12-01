#!/usr/bin/env bash
set -Eeuo pipefail
mkdir -p maestro-debug
ADB="$ANDROID_HOME/platform-tools/adb"

adb_cmd() {
  local label="$1" limit="$2"; shift 2
  echo "E2E step: $label (timeout ${limit}s)"
  if timeout "${limit}s" "$ADB" -s "$ANDROID_SERIAL" "$@"; then return 0; else
    local status=$?
    echo "::error::ADB step '$label' failed with exit code $status"
    "$ADB" devices -l > maestro-debug/adb-devices-failed.txt 2>&1 || true
    timeout 25s "$ADB" -s "$ANDROID_SERIAL" shell df -h /data > maestro-debug/device-disk-failed.txt 2>&1 || true
    timeout 25s "$ADB" -s "$ANDROID_SERIAL" shell dumpsys meminfo > maestro-debug/device-memory-failed.txt 2>&1 || true
    timeout 30s "$ADB" -s "$ANDROID_SERIAL" logcat -d -t 6000 > "maestro-debug/adb-logcat-${label//[^a-zA-Z0-9_-]/_}.txt" 2>&1 || true
    return "$status"
  fi
}

SERIAL=""
for attempt in $(seq 1 24); do
  SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-[0-9]+$/ && $2 == "device" {print $1; exit}')"
  if [ -n "$SERIAL" ]; then break; fi
  "$ADB" reconnect offline >/dev/null 2>&1 || true
  "$ADB" start-server >/dev/null 2>&1 || true
  sleep 5
done
if [ -z "$SERIAL" ]; then echo "::error::No online emulator after 120 seconds"; "$ADB" devices -l || true; exit 1; fi
export ANDROID_SERIAL="$SERIAL"
echo "Selected emulator: $ANDROID_SERIAL"

BOOT=""
for attempt in $(seq 1 36); do
  BOOT="$(timeout 20s "$ADB" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  if [ "$BOOT" = "1" ]; then break; fi
  echo "Android boot not complete (poll $attempt/36); ADB returned: ${BOOT:-<empty>}"
  sleep 5
done
if [ "$BOOT" != "1" ]; then
  echo "::error::Android sys.boot_completed did not become 1 within bounded 3-minute polling"
  "$ADB" devices -l || true
  timeout 30s "$ADB" -s "$ANDROID_SERIAL" logcat -d -t 6000 > maestro-debug/adb-logcat-boot-failed.txt 2>&1 || true
  exit 1
fi

trap 'status=$?; "$ADB" devices -l > maestro-debug/adb-devices-on-exit.txt 2>&1 || true; timeout 30s "$ADB" -s "$ANDROID_SERIAL" logcat -d -t 6000 > maestro-debug/adb-logcat-on-exit.txt 2>&1 || true; exit "$status"' EXIT

adb_cmd "hide-error-dialogs" 60 shell settings put global hide_error_dialogs 1

# Set a deterministic Android system locale. App copy remains Korean; tests use actual accessible labels.
echo "E2E step: set and verify Android locale en-US"
timeout 30s "$ADB" -s "$ANDROID_SERIAL" shell settings put system system_locales en-US
LOCALE="$(timeout 20s "$ADB" -s "$ANDROID_SERIAL" shell settings get system system_locales | tr -d '\r')"
test "$LOCALE" = "en-US" || { echo "::error::Android system locale setting is '$LOCALE', expected en-US"; exit 1; }
echo "Android system locale verified: $LOCALE"

APK="android/app/build/outputs/apk/release/app-x86_64-release.apk"
test -s "$APK" || { echo "::error::Expected x86_64 APK missing: $APK"; exit 1; }
echo "x86_64 APK size: $(du -h "$APK" | cut -f1)"
# The app bundle is large and TCG emulators are slow. Avoid adb's streaming install
# path: push the APK first, then invoke PackageManager directly so each phase is
# separately bounded and diagnosable.
adb_cmd "push-x86_64-apk" 240 push "$APK" /data/local/tmp/maglev-x86_64.apk
adb_cmd "install-x86_64-apk" 360 shell pm install -r -g /data/local/tmp/maglev-x86_64.apk
adb_cmd "verify-installed-package" 90 shell pm path com.maglev.plus

export MAESTRO_DRIVER_STARTUP_TIMEOUT="${MAESTRO_DRIVER_STARTUP_TIMEOUT:-240000}"
echo "Maestro version: $(maestro --version)"
echo "Maestro Android driver startup timeout: ${MAESTRO_DRIVER_STARTUP_TIMEOUT}ms"
echo "E2E step: Maestro full flow suite (timeout 2100s)"
timeout 2100s maestro test .maestro/ --format junit --output maestro-report.xml --debug-output maestro-debug --flatten-debug-output
