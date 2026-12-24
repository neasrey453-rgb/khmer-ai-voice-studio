#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="${BUILD_TOOLS:-35.0.0}"
PLATFORM="${PLATFORM:-android-35}"

BT="$ANDROID_HOME/build-tools/$BUILD_TOOLS"
ANDROID_JAR="$ANDROID_HOME/platforms/$PLATFORM/android.jar"

SRC_DIR="$ROOT_DIR/android/src/main"
OUT_DIR="$ROOT_DIR/dist"
WORK_DIR="$ROOT_DIR/build"

VERSION_CODE="${VERSION_CODE:-1}"
VERSION_NAME="${VERSION_NAME:-1.0.0}"
APK_NAME="${APK_NAME:-khmer-ai-tts-studio.apk}"

KEYSTORE_PATH="${KEYSTORE_PATH:-$ROOT_DIR/android/keystore/release.jks}"
KEYSTORE_PASS="${KEYSTORE_PASS:-khmer123456}"
KEY_ALIAS="${KEY_ALIAS:-khmer_tts}"
KEY_PASS="${KEY_PASS:-khmer123456}"

rm -rf "$WORK_DIR"
mkdir -p "$WORK_DIR/gen" "$WORK_DIR/classes" "$WORK_DIR/dex" "$WORK_DIR/assets/web" "$OUT_DIR"

echo "==> Copying root web bundle (index.html + tailwindcss.min.js) into APK assets..."
cp "$ROOT_DIR/index.html" "$WORK_DIR/assets/web/index.html"
if [ -f "$ROOT_DIR/tailwindcss.min.js" ]; then
  cp "$ROOT_DIR/tailwindcss.min.js" "$WORK_DIR/assets/web/tailwindcss.min.js"
fi

echo "==> Preparing Android resources..."
cp -r "$SRC_DIR/res" "$WORK_DIR/res"
if [ -n "${DEFAULT_UPDATE_URL:-}" ]; then
  ESCAPED_URL="$(python3 -c 'import html, os; print(html.escape(os.environ["DEFAULT_UPDATE_URL"]))')"
  cat > "$WORK_DIR/res/values/config.xml" << EOF
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="default_update_url">$ESCAPED_URL</string>
</resources>
EOF
  echo "==> Baked default_update_url: $DEFAULT_UPDATE_URL"
fi

echo "==> Preparing AndroidManifest.xml with versionCode=$VERSION_CODE versionName=$VERSION_NAME..."
python3 - "$SRC_DIR/AndroidManifest.xml" "$WORK_DIR/AndroidManifest.xml" "$VERSION_CODE" "$VERSION_NAME" << 'PY'
import re, sys
src, dst, vcode, vname = sys.argv[1:5]
txt = open(src, encoding="utf-8").read()
txt, n1 = re.subn(r'android:versionCode="[^"]*"', f'android:versionCode="{vcode}"', txt, count=1)
txt, n2 = re.subn(r'android:versionName="[^"]*"', f'android:versionName="{vname}"', txt, count=1)
assert n1 == 1 and n2 == 1, f"Failed to patch version attributes ({n1}, {n2})"
open(dst, "w", encoding="utf-8").write(txt)
PY

echo "==> Compiling Android resources with aapt2..."
"$BT/aapt2" compile --dir "$WORK_DIR/res" -o "$WORK_DIR/res.zip"

echo "==> Linking resources and generating R.java..."
"$BT/aapt2" link \
  -o "$WORK_DIR/app-unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$WORK_DIR/AndroidManifest.xml" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --java "$WORK_DIR/gen" \
  -A "$WORK_DIR/assets" \
  "$WORK_DIR/res.zip"

echo "==> Compiling Java sources (target Java 11 bytecode)..."
mapfile -t JAVA_FILES < <(find "$SRC_DIR/java" "$WORK_DIR/gen" -name "*.java")
javac --release 11 \
  -classpath "$ANDROID_JAR" \
  -d "$WORK_DIR/classes" \
  "${JAVA_FILES[@]}"

echo "==> Converting bytecode to classes.dex with d8..."
mapfile -t CLASS_FILES < <(find "$WORK_DIR/classes" -name "*.class")
"$BT/d8" \
  --lib "$ANDROID_JAR" \
  --output "$WORK_DIR/dex" \
  --min-api 24 \
  "${CLASS_FILES[@]}"

echo "==> Adding classes.dex to APK..."
(cd "$WORK_DIR/dex" && zip -q "$WORK_DIR/app-unsigned.apk" classes.dex)

echo "==> Aligning APK with zipalign..."
"$BT/zipalign" -f -p 4 "$WORK_DIR/app-unsigned.apk" "$WORK_DIR/app-aligned.apk"

echo "==> Signing APK with apksigner..."
if [ ! -f "$KEYSTORE_PATH" ]; then
  mkdir -p "$(dirname "$KEYSTORE_PATH")"
  keytool -genkeypair -noprompt \
    -keystore "$KEYSTORE_PATH" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=Khmer AI TTS Studio, OU=App, O=KhmerAI, L=Phnom Penh, S=PP, C=KH"
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE_PATH" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEYSTORE_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --out "$OUT_DIR/$APK_NAME" \
  "$WORK_DIR/app-aligned.apk"

echo "==> Verifying APK signature..."
"$BT/apksigner" verify --print-certs "$OUT_DIR/$APK_NAME"

echo "==> Verifying APK version metadata..."
BADGING="$("$BT/aapt2" dump badging "$OUT_DIR/$APK_NAME" | sed -n '1p')"
echo "$BADGING"
if ! echo "$BADGING" | grep -q "versionCode='$VERSION_CODE' versionName='$VERSION_NAME'"; then
  echo "ERROR: Built APK version metadata does not match $VERSION_CODE / $VERSION_NAME" >&2
  exit 1
fi

echo "==> Generating version.json manifest..."
WEB_HASH="$(sha256sum "$ROOT_DIR/index.html" | awk '{print $1}')"
cat > "$OUT_DIR/version.json" << EOF
{
  "versionCode": $VERSION_CODE,
  "versionName": "$VERSION_NAME",
  "webHash": "$WEB_HASH",
  "webUrl": "${WEB_URL:-https://raw.githubusercontent.com/neasrey453-rgb/khmer-ai-voice-studio/main/index.html}",
  "apkUrl": "${APK_URL:-https://github.com/neasrey453-rgb/khmer-ai-voice-studio/releases/latest/download/khmer-ai-tts-studio.apk}",
  "notes": "${RELEASE_NOTES:-Khmer AI TTS Studio v$VERSION_NAME}"
}
EOF

echo "==> DONE: $OUT_DIR/$APK_NAME"
ls -lh "$OUT_DIR/$APK_NAME" "$OUT_DIR/version.json"
