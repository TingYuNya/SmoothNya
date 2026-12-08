#!/usr/bin/env bash
set -euo pipefail

PROJ_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"

if [[ -z "$SDK_DIR" || ! -d "$SDK_DIR" ]]; then
  echo "Error: ANDROID_HOME or ANDROID_SDK_ROOT is not set." >&2
  exit 1
fi

BUILD_TOOLS="$SDK_DIR/build-tools/35.0.0"
PLATFORM_JAR="$SDK_DIR/platforms/android-35/android.jar"

if [[ ! -d "$BUILD_TOOLS" ]]; then
  echo "Error: Android Build-Tools 35.0.0 not found at $BUILD_TOOLS" >&2
  exit 1
fi

if [[ ! -f "$PLATFORM_JAR" ]]; then
  echo "Error: Android Platform API 35 not found at $PLATFORM_JAR" >&2
  exit 1
fi

BUILD_DIR="$PROJ_DIR/build"
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/obj" "$BUILD_DIR/dex"

echo "[1/5] Compiling resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$PROJ_DIR/res" -o "$BUILD_DIR/res.zip"

echo "[2/5] Linking resources & generating R.java..."
"$BUILD_TOOLS/aapt2" link \
  -I "$PLATFORM_JAR" \
  --manifest "$PROJ_DIR/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 30 \
  --target-sdk-version 35 \
  -o "$BUILD_DIR/unsigned.apk" \
  "$BUILD_DIR/res.zip"

echo "[3/5] Compiling Java sources..."
mapfile -t JAVA_FILES < <(find "$PROJ_DIR/src" "$BUILD_DIR/gen" -type f -name '*.java' | sort)
javac -encoding UTF-8 -source 11 -target 11 -classpath "$PLATFORM_JAR" -d "$BUILD_DIR/obj" "${JAVA_FILES[@]}"

echo "[4/5] Converting bytecode to DEX with d8..."
mapfile -t CLASS_FILES < <(find "$BUILD_DIR/obj" -type f -name '*.class' | sort)
"$BUILD_TOOLS/d8" --min-api 30 --lib "$PLATFORM_JAR" --output "$BUILD_DIR/dex" "${CLASS_FILES[@]}"

echo "[5/5] Packaging, aligning, and signing APK..."
cp "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/unaligned.apk"
(cd "$BUILD_DIR/dex" && zip -q -u "$BUILD_DIR/unaligned.apk" classes.dex)

"$BUILD_TOOLS/zipalign" -f -p 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

KEYSTORE="${KEYSTORE_PATH:-$BUILD_DIR/debug.keystore}"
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

OUT_APK="$PROJ_DIR/SmoothNya-Universal.apk"
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEYSTORE_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

"$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK"
echo "BUILD SUCCESS: $OUT_APK ($(wc -c < "$OUT_APK") bytes)"
