#!/usr/bin/env bash
set -euo pipefail
mkdir -p maestro-debug
ADB="$ANDROID_HOME/platform-tools/adb"
adb_cmd() { timeout 12s "$ADB" -s "$ANDROID_SERIAL" "$@"; }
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
  BOOT="$(timeout 12s "$ADB" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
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
adb_cmd shell settings put global hide_error_dialogs 1
adb_cmd install -r android/app/build/outputs/apk/release/app-x86_64-release.apk
adb_cmd shell dumpsys package com.maglev | grep -E "versionCode|versionName" || true
maestro test .maestro/ --format junit --output maestro-report.xml --debug-output maestro-debug --flatten-debug-output
