#!/bin/bash
# Host-JVM test of VersionOrder.java (SweetIME Lite version ordering / channels)
# plus guards for the "3.0.2 から上がらない" fix:
#   - Updater delegates to VersionOrder
#   - scripts/build-aquos.sh passes aapt2 --replace-version and verifies the
#     built APK's versionName / versionCode
#   - _android.yml re-checks the APK version after the build
#   - an aapt2 probe reproducing the original bug (manifest hardcodes version
#     attributes, so --version-code alone is ignored without --replace-version)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/android/app/src/io/github/sweetime"
WORK="${WORK:-${TMPDIR:-/tmp}/sweet-ime-version-order-test}"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"

rm -rf "$WORK"
mkdir -p "$WORK/src/io/github/sweetime" "$WORK/classes"
cp "$SRC/VersionOrder.java" "$WORK/src/io/github/sweetime/VersionOrder.java"
cp "$ROOT/tools/VersionOrderTest.java" "$WORK/src/io/github/sweetime/VersionOrderTest.java"
"$JAVAC" --release 17 -encoding UTF-8 \
    -d "$WORK/classes" "$WORK/src/io/github/sweetime/VersionOrder.java" \
    "$WORK/src/io/github/sweetime/VersionOrderTest.java"
"$JAVA" -cp "$WORK/classes" io.github.sweetime.VersionOrderTest

python3 - "$ROOT" <<'EOF'
import sys, os
root = sys.argv[1]
def read(p):
    return open(os.path.join(root, p), encoding='utf-8').read()

updater = read('android/app/src/io/github/sweetime/Updater.java')
for needle in ['VersionOrder.compare(a, b)', 'VersionOrder.channelOf(version)',
               'VersionOrder.isNewer(latest, current)', 'VersionOrder.isDevBuild(current)',
               'VersionOrder.CHANNEL_STABLE']:
    assert needle in updater, f'Updater must delegate version rules to VersionOrder: {needle}'
assert 'private static long[] parse(' not in updater, 'Updater must not keep its own version parser'

build = read('scripts/build-aquos.sh')
assert '--replace-version' in build, \
    'build-aquos.sh must pass aapt2 --replace-version so VERSION/VERSION_CODE override the manifest'
assert 'AndroidManifest.xml' in build
assert "versionCode='$VERSION_CODE'" in build or 'versionCode=\'$VERSION_CODE\'' in build, \
    'build-aquos.sh must verify the built APK versionCode'
assert 'versionName=' in build and "\"$BADGING\"" in build, \
    'build-aquos.sh must verify the built APK versionName'

wf = read('.github/workflows/_android.yml')
assert 'Verify APK version (versionName / versionCode)' in wf, \
    '_android.yml must verify the APK version against the requested inputs'
assert "versionCode='$EXPECTED_CODE'" in wf and "versionName='$EXPECTED_VERSION'" in wf

manifest = read('android/app/AndroidManifest.xml')
has_version_attrs = 'android:versionCode=' in manifest and 'android:versionName=' in manifest
assert has_version_attrs or '--replace-version' in build, \
    'manifest version attributes require --replace-version in the build'
print('Version/update source guards OK')
EOF

# aapt2 probe: the manifest hardcodes versionCode/versionName, so the original
# build (no --replace-version) produced an APK that still said 3.0.2-sw2.4.0.
pick_aapt2() {
  local home="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  [ -n "$home" ] || return 1
  local bt
  bt="$(ls -d "$home"/build-tools/* 2>/dev/null | sort -V | tail -n1 || true)"
  [ -n "$bt" ] && [ -x "$bt/aapt2" ] || return 1
  printf '%s\n' "$bt/aapt2"
}
AAPT2="$(pick_aapt2 || true)"
if [ -n "$AAPT2" ] && [ -n "${ANDROID_HOME:-}" ]; then
  AJ="$(ls "$ANDROID_HOME"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -n1 || true)"
  if [ -n "$AJ" ]; then
    P="$WORK/aapt"
    mkdir -p "$P"
    cat > "$P/AndroidManifest.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.example.probe"
    android:versionCode="30002"
    android:versionName="3.0.2-sw2.4.0">
    <application android:label="probe" />
</manifest>
XML
    "$AAPT2" link -o "$P/plain.apk" -I "$AJ" --manifest "$P/AndroidManifest.xml" \
      --min-sdk-version 27 --target-sdk-version 36 \
      --version-code 30003 --version-name 3.0.3-sw2.4.0
    "$AAPT2" link -o "$P/replaced.apk" -I "$AJ" --manifest "$P/AndroidManifest.xml" \
      --min-sdk-version 27 --target-sdk-version 36 \
      --version-code 30003 --version-name 3.0.3-sw2.4.0 --replace-version
    PLAIN="$("$AAPT2" dump badging "$P/plain.apk" | head -n1)"
    REPLACED="$("$AAPT2" dump badging "$P/replaced.apk" | head -n1)"
    case "$PLAIN" in
      *"versionName='3.0.2-sw2.4.0'"*) ;;
      *) echo "aapt2 probe changed unexpectedly: $PLAIN" >&2; exit 1 ;;
    esac
    case "$REPLACED" in
      *"versionCode='30003'"*"versionName='3.0.3-sw2.4.0'"*) ;;
      *) echo "aapt2 --replace-version probe failed: $REPLACED" >&2; exit 1 ;;
    esac
    echo "aapt2 probe OK: without --replace-version the manifest value wins (the 3.0.2 bug), with it the argument wins"
  fi
fi

echo "version_order_test OK"
