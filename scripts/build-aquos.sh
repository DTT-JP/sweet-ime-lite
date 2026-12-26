#!/usr/bin/env bash
# Builds the SweetIME Lite (AQUOSケータイ3 fork) APK — armeabi-v7a, Android 8.1 (API 27) —
# without Gradle: cargo (armv7, NDK clang/lld linker), aapt2, javac, d8, zipalign and apksigner.
#
# Usage (from anywhere — paths are resolved from this script's location):
#   bash scripts/build-aquos.sh
#
# Environment:
#   ANDROID_HOME       (required) Android SDK root (platforms;android-36 & android-27, build-tools)
#   ANDROID_NDK_HOME   (optional) NDK r27+ root; falls back to ANDROID_NDK_ROOT, then $ANDROID_HOME/ndk/*
#   JAVA_HOME          (optional) JDK 17+; falls back to javac / keytool on PATH
#   KEYSTORE_PATH      (optional) release keystore (PKCS12/JKS). When unset, a debug keystore is
#                      generated under the work dir (PR / dev checks only — never for releases).
#   KEYSTORE_PASSWORD  password of KEYSTORE_PATH
#   KEY_ALIAS          key alias in KEYSTORE_PATH (default: sweetaquos3)
#   KEY_PASSWORD       key password (default: KEYSTORE_PASSWORD)
#   VERSION            versionName (default: 3.0.2-sw2.4.0)
#   VERSION_CODE       versionCode (default: 30002)
#   APK_NAME           output file name (default: SweetIME-Lite-v3.0.2-sw2.4.0-armv7a.apk)
#   WORK, OUT          work / output dirs (default: build/aquos/work, build/aquos/out)
#   ASSETS_VERIFY      set to 0 to skip the SHA-256 check of the dictionary / ZenzLite model
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="${WORK:-$ROOT/build/aquos/work}"
OUT="${OUT:-$ROOT/build/aquos/out}"
VERSION="${VERSION:-3.0.2-sw2.4.0}"
VERSION_CODE="${VERSION_CODE:-30002}"
APK_NAME="${APK_NAME:-SweetIME-Lite-v3.0.2-sw2.4.0-armv7a.apk}"

die() { echo "ERROR: $*" >&2; exit 1; }

# ---- Toolchain discovery ---------------------------------------------------
[ -n "${ANDROID_HOME:-}" ] || die "ANDROID_HOME を設定してください（Android SDK のルート）"
[ -d "$ANDROID_HOME" ] || die "ANDROID_HOME が見つかりません: $ANDROID_HOME"

BT="$(ls -d "$ANDROID_HOME"/build-tools/* 2>/dev/null | sort -V | tail -n1 || true)"
if [ -z "$BT" ] || [ ! -x "$BT/aapt2" ]; then
  die "build-tools が見つかりません（$ANDROID_HOME/build-tools/<ver> に aapt2/d8/zipalign/apksigner が必要）"
fi

if [ -f "$ANDROID_HOME/platforms/android-36/android.jar" ]; then
  PLATFORM="$ANDROID_HOME/platforms/android-36/android.jar"
else
  PLATFORM="$(ls "$ANDROID_HOME"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -n1 || true)"
fi
[ -n "$PLATFORM" ] && [ -f "$PLATFORM" ] || die "android.jar が見つかりません（sdkmanager で 'platforms;android-36' を入れてください）"

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  JAVAC="$JAVA_HOME/bin/javac"
  KEYTOOL="$JAVA_HOME/bin/keytool"
else
  JAVAC="$(command -v javac || true)"
  KEYTOOL="$(command -v keytool || true)"
fi
[ -n "$JAVAC" ] || die "javac が見つかりません（JDK 17 以上を入れて JAVA_HOME を設定してください）"
[ -n "$KEYTOOL" ] || die "keytool が見つかりません（JDK 17 以上）"

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ] && [ -d "$ANDROID_HOME/ndk" ]; then
  NDK="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -n1 || true)"
fi
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  die "Android NDK が見つかりません。ANDROID_NDK_HOME を設定するか、sdkmanager で 'ndk;27.2.12479018' を入れてください"
fi
NDK_BIN=""
for host in linux-x86_64 darwin-x86_64 linux-aarch64; do
  if [ -d "$NDK/toolchains/llvm/prebuilt/$host/bin" ]; then
    NDK_BIN="$NDK/toolchains/llvm/prebuilt/$host/bin"
    break
  fi
done
[ -n "$NDK_BIN" ] || die "NDK の toolchain が見つかりません: $NDK/toolchains/llvm/prebuilt/*"
CLANG="$NDK_BIN/armv7a-linux-androideabi27-clang"
if [ ! -x "$CLANG" ]; then
  CLANG="$(ls "$NDK_BIN"/armv7a-linux-androideabi*-clang 2>/dev/null | sort -V | head -n1 || true)"
fi
[ -n "$CLANG" ] && [ -x "$CLANG" ] || die "armv7a-linux-androideabi*-clang が見つかりません: $NDK_BIN"

command -v cargo >/dev/null 2>&1 || die "cargo が見つかりません（Rust stable と armv7-linux-androideabi target を入れてください）"
if command -v rustup >/dev/null 2>&1; then
  if ! rustup target list --installed 2>/dev/null | grep -qx armv7-linux-androideabi; then
    echo "== rustup target add armv7-linux-androideabi"
    rustup target add armv7-linux-androideabi
  fi
fi

export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$CLANG"
export CC_armv7_linux_androideabi="$CLANG"
export CC_armv7a_linux_androideabi="$CLANG"
export AR_armv7_linux_androideabi="$NDK_BIN/llvm-ar"
# Small release .so on purpose (debug info is not shipped; JNI dynsym is kept).
export CARGO_PROFILE_RELEASE_DEBUG="${CARGO_PROFILE_RELEASE_DEBUG:-0}"
export CARGO_PROFILE_RELEASE_STRIP="${CARGO_PROFILE_RELEASE_STRIP:-symbols}"

echo "== toolchain"
echo "  ANDROID_HOME=$ANDROID_HOME"
echo "  build-tools=$BT"
echo "  platform=$PLATFORM"
echo "  ndk=$NDK"
echo "  clang=$CLANG"
echo "  javac=$JAVAC"
echo "  cargo=$(command -v cargo)"

# ---- Assets (fetch with scripts/fetch-assets.sh; see data/assets.json) -----
DICT="$ROOT/data/system-aquos.dict"
MODEL="$ROOT/data/zenzlite.swz"
[ -f "$DICT" ] || die "data/system-aquos.dict がありません。先に 'bash scripts/fetch-assets.sh' を実行してください（data/assets.json 参照）"
[ -f "$MODEL" ] || die "data/zenzlite.swz がありません。先に 'bash scripts/fetch-assets.sh' を実行してください（data/assets.json 参照）"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    python3 -c 'import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$1"
  fi
}

WANT_DICT_SHA256="63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff"
WANT_MODEL_SHA256="735dbca22ef4f599c6c352a70c41e6aff7462b657847a83b7b40dec572ec201f"
if [ "${ASSETS_VERIFY:-1}" != "0" ]; then
  got="$(sha256_of "$DICT")"
  [ "$got" = "$WANT_DICT_SHA256" ] || die "data/system-aquos.dict の SHA-256 が一致しません: $got (expected $WANT_DICT_SHA256)"
  got="$(sha256_of "$MODEL")"
  [ "$got" = "$WANT_MODEL_SHA256" ] || die "data/zenzlite.swz の SHA-256 が一致しません: $got (expected $WANT_MODEL_SHA256)"
fi

# ---- Signing key -----------------------------------------------------------
if [ -n "${KEYSTORE_PATH:-}" ]; then
  [ -f "$KEYSTORE_PATH" ] || die "KEYSTORE_PATH が見つかりません: $KEYSTORE_PATH"
  KS="$KEYSTORE_PATH"
  KS_PASS="${KEYSTORE_PASSWORD:-}"
  [ -n "$KS_PASS" ] || die "KEYSTORE_PATH を指定したときは KEYSTORE_PASSWORD も必要です"
  KS_ALIAS="${KEY_ALIAS:-sweetaquos3}"
  KS_KEY_PASS="${KEY_PASSWORD:-$KS_PASS}"
  echo "== signing key: release keystore ($KS, alias: $KS_ALIAS)"
else
  KS="$WORK/debug.keystore"
  KS_PASS="android"
  KS_ALIAS="androiddebugkey"
  KS_KEY_PASS="android"
  echo "== signing key: debug keystore (generated under $WORK; NOT for release)"
fi

rm -rf "$WORK"
mkdir -p "$WORK"/{res/mipmap-xxxhdpi,gen,classes,dex,lib/armeabi-v7a,assets/licenses}
mkdir -p "$OUT"

if [ "$KS" = "$WORK/debug.keystore" ]; then
  "$KEYTOOL" -genkeypair -keystore "$KS" -storetype PKCS12 \
    -storepass "$KS_PASS" -keypass "$KS_KEY_PASS" -alias "$KS_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi

echo "== assets"
cp "$DICT" "$WORK/assets/system.dict"
cp "$MODEL" "$WORK/assets/zenzlite.swz"
for f in sudachidict.txt mozc.txt zenz.txt gemoji.txt emoji-data.txt; do
  cp "$ROOT/assets/licenses/$f" "$WORK/assets/licenses/"
done
cp "$ROOT/assets/icon/sweet-ime-256.png" "$WORK/res/mipmap-xxxhdpi/ic_launcher.png"
ls -l "$WORK/assets"

echo "== Rust library (armv7-linux-androideabi, Android API 27)"
cd "$ROOT"
cargo build --release --locked -p sweet-android --target armv7-linux-androideabi
cp target/armv7-linux-androideabi/release/libsweet_android.so "$WORK/lib/armeabi-v7a/"

echo "== Resources (aapt2, minSdk 27)"
"$BT/aapt2" compile --dir "$ROOT/android/app/res" -o "$WORK/res-app.zip"
"$BT/aapt2" compile --dir "$WORK/res" -o "$WORK/res-icon.zip"
# Manifest package (= applicationId) is com.dttjp.sweetimelite, while the Java
# classes and JNI symbols stay under io.github.sweetime (and the manifest lists
# component names fully qualified). --custom-package keeps R.java under
# io.github.sweetime so "R.*" references in the existing classes resolve.
# --replace-version is REQUIRED: aapt2 only injects --version-code/--version-name
# when the manifest has no such attributes. AndroidManifest.xml hardcodes the
# source defaults (30002 / 3.0.2-sw2.4.0), so without this flag every release
# APK silently came out as 3.0.2-sw2.4.0 (v3.0.3 could never upgrade past 3.0.2).
"$BT/aapt2" link -o "$WORK/base.apk" -I "$PLATFORM" \
  --manifest "$ROOT/android/app/AndroidManifest.xml" \
  --custom-package io.github.sweetime \
  --min-sdk-version 27 --target-sdk-version 36 \
  --version-code "$VERSION_CODE" --version-name "$VERSION" --replace-version \
  -A "$WORK/assets" -0 dict -0 swz \
  --java "$WORK/gen" "$WORK/res-app.zip" "$WORK/res-icon.zip"

echo "== Java (javac --release 17, d8 --min-api 27)"
find "$ROOT/android/app/src" "$WORK/gen" -name '*.java' | sort > "$WORK/sources.txt"
"$JAVAC" --release 17 -encoding UTF-8 -classpath "$PLATFORM" -d "$WORK/classes" @"$WORK/sources.txt"
find "$WORK/classes" -name '*.class' | sort > "$WORK/classes.txt"
"$BT/d8" --release --min-api 27 --lib "$PLATFORM" --output "$WORK/dex" @"$WORK/classes.txt"

echo "== Package"
python3 - "$WORK" <<'EOF'
import sys, os, zipfile
work = sys.argv[1]
base = os.path.join(work, 'base.apk')
out = os.path.join(work, 'base-packed.apk')
additions = [
    (os.path.join(work, 'dex', 'classes.dex'), 'classes.dex'),
    (os.path.join(work, 'lib', 'armeabi-v7a', 'libsweet_android.so'), 'lib/armeabi-v7a/libsweet_android.so'),
]
with zipfile.ZipFile(base) as zin:
    names = set(zin.namelist())
    with zipfile.ZipFile(out, 'w') as zout:
        for info in zin.infolist():
            data = zin.read(info.filename)
            zout.writestr(info, data)
        for path, arc in additions:
            if arc in names:
                raise SystemExit(f'duplicate entry {arc}')
            # Native library: stored uncompressed so Android can map it directly
            # (extractNativeLibs=true also accepts compressed; stored keeps
            # install fast and mmap-friendly).
            comp = zipfile.ZIP_STORED if arc.endswith('.so') else zipfile.ZIP_DEFLATED
            zi = zipfile.ZipInfo(arc, date_time=(2026, 12, 24, 0, 0, 0))
            zi.compress_type = comp
            with open(path, 'rb') as f:
                zout.writestr(zi, f.read(), compress_type=comp)
bad = [n for n in zipfile.ZipFile(out).namelist() if '\\' in n]
if bad:
    raise SystemExit('entries with backslash: ' + ', '.join(bad))
print('packed entries:', len(zipfile.ZipFile(out).namelist()))
EOF

"$BT/zipalign" -f -p 4 "$WORK/base-packed.apk" "$WORK/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_KEY_PASS" \
  --out "$OUT/$APK_NAME" "$WORK/aligned.apk"

echo "== Verify"
BADGING="$("$BT/aapt2" dump badging "$OUT/$APK_NAME" | head -n1)"
echo "$BADGING"
case "$BADGING" in
  *"versionCode='$VERSION_CODE'"*"versionName='$VERSION'"*) ;;
  *) die "APK の versionCode/versionName が指定値と一致しません (expected $VERSION_CODE / $VERSION): $BADGING" ;;
esac
"$BT/apksigner" verify --verbose --print-certs "$OUT/$APK_NAME" | head -20
"$BT/zipalign" -c -p 4 "$OUT/$APK_NAME" && echo "zipalign -c -p 4: OK"
"$BT/aapt2" dump badging "$OUT/$APK_NAME" | head -6

echo "== SHA-256"
( cd "$OUT" && sha256sum "$APK_NAME" | tee "$APK_NAME.sha256" )
ls -lh "$OUT/$APK_NAME"
