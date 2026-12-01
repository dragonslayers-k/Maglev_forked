#!/usr/bin/env bash
set -Eeuo pipefail
mkdir -p maestro-debug
ADB="$ANDROID_HOME/platform-tools/adb"

# Each operation has its own realistic timeout. The previous 12s bound was
# too short for the first adb shell after a TCG emulator boot and for APK
# installation; it caused exit 124 before Maestro ever started.
adb_cmd() {
  local label="$1"
  local limit="$2"
  shift 2
  echo "E2E step: $label (timeout ${limit}s)"
  if timeout "${limit}s" "$ADB" -s "$ANDROID_SERIAL" "$@"; then
    return 0
  else
    local status=$?
    echo "::error::ADB step '$label' failed with exit code $status"
    "$ADB" devices -l > maestro-debug/adb-devices-failed.txt 2>&1 || true
    timeout 20s "$ADB" -s "$ANDROID_SERIAL" logcat -d -t 3000 > "maestro-debug/adb-logcat-${label//[^a-zA-Z0-9_-]/_}.txt" 2>&1 || true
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
if [ -z "$SERIAL" ]; then
  echo "::error::No online emulator after 120 seconds"
  "$ADB" devices -l || true
  exit 1
fi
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
  timeout 20s "$ADB" -s "$ANDROID_SERIAL" logcat -d -t 3000 > maestro-debug/adb-logcat-boot-failed.txt 2>&1 || true
  exit 1
fi

trap 'status=$?; "$ADB" devices -l > maestro-debug/adb-devices-on-exit.txt 2>&1 || true; timeout 20s "$ADB" -s "$ANDROID_SERIAL" logcat -d -t 3000 > maestro-debug/adb-logcat-on-exit.txt 2>&1 || true; exit "$status"' EXIT

adb_cmd "hide-error-dialogs" 45 shell settings put global hide_error_dialogs 1
adb_cmd "install-x86_64-apk" 180 install -r android/app/build/outputs/apk/release/app-x86_64-release.apk
adb_cmd "verify-installed-package" 60 shell dumpsys package com.maglev

echo "E2E step: Maestro flow suite (timeout 600s)"
timeout 600s maestro test .maestro/ --format junit --output maestro-report.xml --debug-output maestro-debug --flatten-debug-output
