#!/usr/bin/env bash
set -euo pipefail

PROJ_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$PROJ_DIR"

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$SDK_DIR" || ! -d "$SDK_DIR" ]]; then
  echo "Error: ANDROID_HOME or ANDROID_SDK_ROOT is not set." >&2
  exit 1
fi
export ANDROID_HOME="$SDK_DIR"

KEYSTORE="${KEYSTORE_PATH:-$PROJ_DIR/debug.keystore}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-hzlock}"
KEY_PASS="${KEY_PASS:-android}"

if [[ ! -f "$KEYSTORE" ]]; then
  keytool -genkeypair -noprompt \
    -keystore "$KEYSTORE" \
    -storepass "$KEYSTORE_PASS" \
    -alias "$KEY_ALIAS" \
    -keypass "$KEY_PASS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=SmoothNya,O=TingYuNya,C=CN" >/dev/null 2>&1
fi

export KEYSTORE_PATH="$KEYSTORE"
export KEYSTORE_PASS="$KEYSTORE_PASS"
export KEY_ALIAS="$KEY_ALIAS"
export KEY_PASS="$KEY_PASS"

chmod +x ./gradlew
echo "[1/2] Building SmoothNya multi-module project with Gradle..."
./gradlew :app:assembleRelease --no-daemon

BUILT_APK="$PROJ_DIR/app/build/outputs/apk/release/app-release.apk"
OUT_APK="$PROJ_DIR/SmoothNya-Universal.apk"
cp -f "$BUILT_APK" "$OUT_APK"

BUILD_TOOLS="$SDK_DIR/build-tools/35.0.0"
if [[ -x "$BUILD_TOOLS/apksigner" ]]; then
  echo "[2/2] Verifying APK signature..."
  "$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK"
fi

echo "BUILD SUCCESS: $OUT_APK ($(wc -c < "$OUT_APK") bytes)"
