#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK_DIR="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="$SDK_DIR/build-tools/35.0.0"
ANDROID_JAR="$SDK_DIR/platforms/android-35/android.jar"
OUT_DIR="$PROJECT_DIR/build"
GEN_DIR="$OUT_DIR/gen"
RES_ZIP="$OUT_DIR/compiled_res.zip"
CLASSES_DIR="$OUT_DIR/classes"
TEST_CLASSES_DIR="$OUT_DIR/test-classes"
DEX_DIR="$OUT_DIR/dex"
KEYSTORE="$OUT_DIR/zepala-debug.jks"
UNALIGNED_APK="$OUT_DIR/zepala-unaligned.apk"
ALIGNED_APK="$OUT_DIR/zepala-aligned.apk"
FINAL_APK="$OUT_DIR/Zepala-2.0.0.apk"

echo "==> [1/7] Cleaning build directory..."
rm -rf "$GEN_DIR" "$CLASSES_DIR" "$TEST_CLASSES_DIR" "$DEX_DIR" "$RES_ZIP" "$UNALIGNED_APK" "$ALIGNED_APK" "$FINAL_APK"
mkdir -p "$GEN_DIR" "$CLASSES_DIR" "$TEST_CLASSES_DIR" "$DEX_DIR"

echo "==> [2/7] Running core JVM unit tests..."
javac --release 11 -d "$TEST_CLASSES_DIR" \
    "$PROJECT_DIR"/src/com/zepala/app/core/*.java \
    "$PROJECT_DIR"/tests/ZepalaCoreTest.java
java -cp "$TEST_CLASSES_DIR" ZepalaCoreTest

echo "==> [3/7] Compiling Android resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/res" -o "$RES_ZIP"
"$BUILD_TOOLS/aapt2" link \
    -o "$UNALIGNED_APK" \
    -I "$ANDROID_JAR" \
    --manifest "$PROJECT_DIR/AndroidManifest.xml" \
    --java "$GEN_DIR" \
    --auto-add-overlay \
    "$RES_ZIP"

echo "==> [4/7] Compiling Java sources against android-35..."
find "$PROJECT_DIR/src" "$GEN_DIR" -name "*.java" > "$OUT_DIR/sources.txt"
javac --release 11 \
    -Xlint:-deprecation \
    -cp "$ANDROID_JAR" \
    -d "$CLASSES_DIR" \
    @"$OUT_DIR/sources.txt"

echo "==> [5/7] Dexing bytecode with d8..."
find "$CLASSES_DIR" -name "*.class" > "$OUT_DIR/classes.txt"
"$BUILD_TOOLS/d8" \
    --release \
    --min-api 26 \
    --lib "$ANDROID_JAR" \
    --output "$DEX_DIR" \
    $(cat "$OUT_DIR/classes.txt")

echo "==> [6/7] Packaging & zip-aligning APK..."
python3 - <<PY
import zipfile, shutil
shutil.copyfile("$UNALIGNED_APK", "$OUT_DIR/zepala-with-dex.apk")
with zipfile.ZipFile("$OUT_DIR/zepala-with-dex.apk", "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write("$DEX_DIR/classes.dex", "classes.dex")
PY
"$BUILD_TOOLS/zipalign" -f -p 4 "$OUT_DIR/zepala-with-dex.apk" "$ALIGNED_APK"

echo "==> [7/7] Signing & verifying APK..."
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v \
        -keystore "$KEYSTORE" \
        -storepass android \
        -keypass android \
        -alias zepala \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000 \
        -dname "CN=Zepala Offline, OU=Mobile, O=Zepala, L=Islamabad, C=PK" >/dev/null 2>&1
fi

"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-pass pass:android \
    --key-pass pass:android \
    --ks-key-alias zepala \
    --out "$FINAL_APK" \
    "$ALIGNED_APK"

"$BUILD_TOOLS/apksigner" verify --print-certs "$FINAL_APK"
"$BUILD_TOOLS/aapt2" dump badging "$FINAL_APK" | sed -n '1,12p'
ls -lh "$FINAL_APK"
echo "SUCCESS: Built $FINAL_APK"
