#!/usr/bin/env bash
# Manual Android build: cmake(native) -> aapt2 -> javac -> d8 -> package -> zipalign -> apksigner.
# No Gradle, no AGP, no AndroidX: the APK is assembled straight from the platform jar.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
M() { cygpath -m "$1"; }          # windows-friendly path for JVM / cmake tools

JAVA="$ROOT/toolchain/jdk/bin"
SDK="$ROOT/toolchain/sdk"
BT="$SDK/build-tools/34.0.0"
NDK="$SDK/ndk/27.0.12077973"
CMAKE_BIN="$SDK/cmake/3.22.1/bin"
PLATFORM="$(M "$SDK/platforms/android-34/android.jar")"
OUT="$ROOT/build"
APP="$ROOT/app"
VERSION="1.0.0"
ABIS="arm64-v8a armeabi-v7a x86_64"

# Clear in place: removing the directory itself trips the desktop trash guard.
rm -rf "$OUT/classes" "$OUT/dex" "$OUT"/*.apk "$OUT"/*.dex 2>/dev/null || true
mkdir -p "$OUT/classes" "$OUT/dex"

if [ -d "$APP/jni" ]; then
  echo "[1/7] native"
  for abi in $ABIS; do
    bdir="$OUT/jni/$abi"
    mkdir -p "$bdir"
    "$CMAKE_BIN/cmake.exe" -S "$(M "$APP/jni")" -B "$(M "$bdir")" \
      -G Ninja -DCMAKE_MAKE_PROGRAM="$(M "$CMAKE_BIN/ninja.exe")" \
      -DCMAKE_TOOLCHAIN_FILE="$(M "$NDK/build/cmake/android.toolchain.cmake")" \
      -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-21 \
      -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release > "$bdir.log" 2>&1 || {
        echo "  configure failed for $abi"; tail -15 "$bdir.log"; exit 1; }
    "$CMAKE_BIN/cmake.exe" --build "$(M "$bdir")" >> "$bdir.log" 2>&1 || {
      echo "  build failed for $abi"; tail -20 "$bdir.log"; exit 1; }
    echo "  $abi built"
  done
else
  echo "[1/7] native (skipped: no app/jni)"
fi

PY_DIR="$APP/py"
if [ -f "$PY_DIR/arm64-v8a/libpython3.13.so" ]; then
  echo "[1b/7] pybridge (cpython, arm64)"
  CLANG="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android21-clang.cmd"
  mkdir -p "$OUT/jni/arm64-v8a"
  "$CLANG" -shared -fPIC -O2 -Wall \
    -I "$(M "$PY_DIR/include")" \
    -o "$OUT/jni/arm64-v8a/libpybridge.so" \
    "$(M "$APP/jni/pybridge.c")" \
    "$(M "$PY_DIR/arm64-v8a/libpython3.13.so")" \
    -llog 2>&1 | head -20
  # the interpreter and its extension modules ride in lib/, where the system extracts
  # them at install: dlopen from writable storage is not allowed on modern Android
  for f in "$PY_DIR/arm64-v8a"/*.so; do
    cp -f "$f" "$OUT/jni/arm64-v8a/"
  done
  echo "  $(ls "$PY_DIR/arm64-v8a"/*.so | wc -l) libs staged"
fi

echo "[2/7] aapt2 compile"
"$BT/aapt2.exe" compile --dir "$APP/res" -o "$OUT/resources.zip"

echo "[3/7] aapt2 link"
"$BT/aapt2.exe" link \
  -o "$OUT/unaligned.apk" \
  -I "$PLATFORM" \
  --manifest "$APP/AndroidManifest.xml" \
  -A "$(M "$APP/assets")" \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  "$OUT/resources.zip"

echo "[4/7] javac"
: > "$OUT/sources.txt"
while IFS= read -r f; do cygpath -m "$f" >> "$OUT/sources.txt"; done < <(find "$APP/src" -name '*.java')
"$JAVA/javac.exe" -encoding UTF-8 -source 11 -target 11 -nowarn \
  -classpath "$PLATFORM" -d "$(M "$OUT/classes")" "@$(M "$OUT/sources.txt")"

echo "[5/7] d8"
: > "$OUT/classes.txt"
while IFS= read -r f; do cygpath -m "$f" >> "$OUT/classes.txt"; done < <(find "$OUT/classes" -name '*.class')
"$JAVA/java.exe" -cp "$(M "$BT/lib/d8.jar")" com.android.tools.r8.D8 \
  --release --min-api 21 --lib "$PLATFORM" \
  --output "$(M "$OUT/dex")" "@$(M "$OUT/classes.txt")"

echo "[6/7] package"
python - "$OUT/unaligned.apk" "$OUT/dex/classes.dex" "$OUT" "$(echo $ABIS)" <<'PY'
import sys, os, zipfile
apk, dex, out, abis = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4].split()
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
    print('  + classes.dex')
    for abi in abis:
        d = os.path.join(out, 'jni', abi)
        if not os.path.isdir(d):
            continue
        for name in sorted(os.listdir(d)):
            if name.endswith('.so'):
                z.write(os.path.join(d, name), 'lib/%s/%s' % (abi, name))
                print('  + lib/%s/%s' % (abi, name))
PY

echo "[7/7] align + sign"
"$BT/zipalign.exe" -p -f 4 "$OUT/unaligned.apk" "$OUT/aligned.apk"

KS="$ROOT/toolchain/still.keystore"
: "${STILL_KS_PASS:?set STILL_KS_PASS to the keystore password before signing}"
if [ ! -f "$KS" ]; then
  "$JAVA/keytool.exe" -genkeypair \
    -keystore "$KS" -alias still -keyalg RSA -keysize 2048 -validity 10950 \
    -storepass "$STILL_KS_PASS" -keypass "$STILL_KS_PASS" \
    -dname "CN=Still, OU=Studio, O=Still, L=Shanghai, S=Shanghai, C=CN" >/dev/null 2>&1
  echo "  keystore created"
fi

APK="$OUT/Rotate-$VERSION.apk"
"$JAVA/java.exe" -jar "$(M "$BT/lib/apksigner.jar")" sign \
  --ks "$KS" --ks-key-alias still \
  --ks-pass pass:"$STILL_KS_PASS" --key-pass pass:"$STILL_KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$APK" "$OUT/aligned.apk"

"$JAVA/java.exe" -jar "$(M "$BT/lib/apksigner.jar")" verify --print-certs "$APK" >/dev/null
echo "  signed ok"
ls -lh "$APK"
