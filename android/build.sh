#!/usr/bin/env bash
# PostPilot Scheduler — manual Android build (no Gradle).
#
# Why no Gradle: this VM's sandbox intercepts Java loopback TCP, so the
# Gradle daemon protocol fails ("Unexpected type tag 109"). Every tool
# used here is a single process and works offline. On a normal machine
# you can also open the project in Android Studio (same sources).
#
# Usage:  ./build.sh            (debug APK -> app/build/outputs/apk/debug/app-debug.apk)
# Needs:  JDK 17, Android SDK (platform android-34, build-tools 34.0.0),
#         Kotlin compiler 2.0.20. Env vars or defaults below:
#   JAVA_HOME, ANDROID_HOME, KOTLINC_HOME
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
JAVA_HOME="${JAVA_HOME:-$HOME/workspace/.jdks/jdk-17.0.21+9}"
ANDROID_HOME="${ANDROID_HOME:-$HOME/workspace/.android-sdk}"
KOTLINC_HOME="${KOTLINC_HOME:-$HOME/workspace/.gradle-dist/kotlinc}"
export PATH="$JAVA_HOME/bin:$PATH"

BT="$ANDROID_HOME/build-tools/34.0.0"
PLATFORM="$ANDROID_HOME/platforms/android-34/android.jar"
APP="$ROOT/app"
SRC="$APP/src/main"
OUT="$APP/build/outputs/apk/debug"
GEN="$APP/build/generated"
mkdir -p "$OUT" "$GEN"

echo "== 1. aapt2 compile resources =="
rm -rf "$GEN/res" && mkdir -p "$GEN/res"
"$BT/aapt2" compile --dir "$SRC/res" -o "$GEN/res.zip"

echo "== 2. aapt2 link (manifest + resources, generates R.java) =="
mkdir -p "$GEN/r"
"$BT/aapt2" link -o "$GEN/app-unaligned.apk" \
  -I "$PLATFORM" \
  --manifest "$SRC/AndroidManifest.xml" \
  --java "$GEN/r" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --auto-add-overlay \
  "$GEN/res.zip"

echo "== 3. kotlinc (app sources + R.java) =="
rm -rf "$GEN/classes" && mkdir -p "$GEN/classes"
find "$SRC/java" -name '*.kt' > "$GEN/sources.txt"
find "$GEN/r" -name '*.java' >> "$GEN/sources.txt"
"$KOTLINC_HOME/bin/kotlinc" -jvm-target 17 \
  -cp "$PLATFORM" \
  -d "$GEN/classes" \
  @"$GEN/sources.txt"

echo "== 4. d8 dex =="
rm -rf "$GEN/dex" && mkdir -p "$GEN/dex"
cd "$GEN/classes" && "$JAVA_HOME/bin/jar" cf "$GEN/classes.jar" . && cd "$ROOT"
"$BT/d8" --lib "$PLATFORM" \
  --output "$GEN/dex" \
  "$GEN/classes.jar" \
  "$KOTLINC_HOME/lib/kotlin-stdlib.jar"

echo "== 5. package dex into APK =="
cp "$GEN/app-unaligned.apk" "$GEN/app-debug.apk"
cd "$GEN/dex" && "$JAVA_HOME/bin/jar" uf "$GEN/app-debug.apk" classes.dex && cd "$ROOT"

echo "== 6. zipalign =="
"$BT/zipalign" -f 4 "$GEN/app-debug.apk" "$OUT/app-debug.apk"

echo "== 7. sign with debug key (created on first run) =="
KEYSTORE="$ROOT/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -v \
    -keystore "$KEYSTORE" -storepass android -alias postpilot-debug \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=PostPilot Debug, OU=PostPilot, O=PostPilot, L=Karachi, C=PK"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android \
  --key-pass pass:android --out "$OUT/app-debug-signed.apk" "$OUT/app-debug.apk"
mv "$OUT/app-debug-signed.apk" "$OUT/app-debug.apk"

echo "== 8. verify =="
"$BT/apksigner" verify --print-certs "$OUT/app-debug.apk"
"$BT/aapt2" dump badging "$OUT/app-debug.apk" | head -n 5 || true
ls -la "$OUT/app-debug.apk"
echo "BUILD OK: $OUT/app-debug.apk"
