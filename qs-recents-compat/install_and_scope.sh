#!/usr/bin/env bash
set -euo pipefail

MODULE_PKG="${MODULE_PKG:-dev.codex.qsrecentscompat}"
TARGET_PKG="${TARGET_PKG:-app.lawnchair.play}"
USER_ID="${USER_ID:-0}"
SYSTEMUI_PKG="${SYSTEMUI_PKG:-com.android.systemui}"
STOCK_LAUNCHER_PKG="${STOCK_LAUNCHER_PKG:-com.zte.mifavor.launcher}"
APK="${APK:-app/build/outputs/apk/debug/app-debug.apk}"
CLI="${CLI:-/data/adb/lspd/cli}"
MIN_VECTOR_VERSION_CODE="${MIN_VECTOR_VERSION_CODE:-3043}"

if [[ "${1:-}" == "-h" || "${1:-}" == "--help" ]]; then
  cat <<EOF
Usage: $0

Environment overrides:
  MODULE_PKG=$MODULE_PKG
  TARGET_PKG=$TARGET_PKG
  STOCK_LAUNCHER_PKG=$STOCK_LAUNCHER_PKG
  USER_ID=$USER_ID
  APK=$APK
  CLI=$CLI
EOF
  exit 0
fi

vector_version_code() {
  local status
  if ! status="$(adb shell su -c "$CLI status --json" 2>/dev/null)"; then
    status="$(adb shell su -c "$CLI status" 2>/dev/null || true)"
  fi

  printf '%s\n' "$status" \
    | sed -nE 's/.*"Version Code"[[:space:]]*:[[:space:]]*([0-9]+).*/\1/p; s/.*Version Code:[[:space:]]*([0-9]+).*/\1/p' \
    | head -n 1
}

adb install -r "$APK"

VERSION_CODE="$(vector_version_code)"
if [[ -z "$VERSION_CODE" ]]; then
  cat >&2 <<EOF
Vector CLI is unavailable or did not report a version.
APK installed, but automatic enable/scope was skipped.
Open Vector/LSPosed Manager manually, enable $MODULE_PKG, and add these scopes:
  android/$USER_ID system/$USER_ID $TARGET_PKG/$USER_ID $SYSTEMUI_PKG/$USER_ID $STOCK_LAUNCHER_PKG/$USER_ID
EOF
  exit 2
fi

if (( VERSION_CODE < MIN_VECTOR_VERSION_CODE )); then
  cat >&2 <<EOF
Vector version code $VERSION_CODE is older than required $MIN_VECTOR_VERSION_CODE.
APK installed, but automatic enable/scope was skipped for safety.
Open Vector/LSPosed Manager manually, enable $MODULE_PKG, and add these scopes:
  android/$USER_ID system/$USER_ID $TARGET_PKG/$USER_ID $SYSTEMUI_PKG/$USER_ID $STOCK_LAUNCHER_PKG/$USER_ID
EOF
  exit 2
fi

adb shell su -c "$CLI modules enable $MODULE_PKG"
adb shell su -c "$CLI scope add $MODULE_PKG android/$USER_ID system/$USER_ID $TARGET_PKG/$USER_ID $SYSTEMUI_PKG/$USER_ID $STOCK_LAUNCHER_PKG/$USER_ID"
adb shell su -c "$CLI scope ls $MODULE_PKG"

echo "Installed and scoped with Vector $VERSION_CODE: $MODULE_PKG"
