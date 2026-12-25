#!/bin/bash
# Host-JVM test of Native.Aquos.parse / Native.State.parse (delimiter, emoji,
# malformed-snapshot robustness). Native.java is copied with the
# System.loadLibrary call removed so the parser classes load on the desktop JVM.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/android/app/src/io/github/sweetime"
WORK="${WORK:-${TMPDIR:-/tmp}/sweet-ime-java-parser-test}"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"

pick_android_jar() {
  if [ -n "${ANDROID_JAR:-}" ] && [ -f "$ANDROID_JAR" ]; then printf '%s\n' "$ANDROID_JAR"; return; fi
  local home="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  local p
  for p in "$home/platforms/android-27/android.jar" "$home/platforms/android-36/android.jar"; do
    if [ -f "$p" ]; then printf '%s\n' "$p"; return; fi
  done
  p="$(ls "$home"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -n1 || true)"
  if [ -n "$p" ]; then printf '%s\n' "$p"; return; fi
  echo "ERROR: android.jar が見つかりません。ANDROID_HOME を設定するか ANDROID_JAR を指定してください。" >&2
  return 1
}

ANDROID_JAR="$(pick_android_jar)"
rm -rf "$WORK"
mkdir -p "$WORK/src/io/github/sweetime" "$WORK/classes"
python3 - "$SRC/Native.java" \
          "$WORK/src/io/github/sweetime/Native.java" <<'EOF'
import sys
s = open(sys.argv[1], encoding='utf-8').read()
s = s.replace('System.loadLibrary("sweet_android");', '// loadLibrary removed for host parser test')
open(sys.argv[2], 'w', encoding='utf-8').write(s)
EOF
cp "$ROOT/tools/ParserTest.java" "$WORK/src/io/github/sweetime/ParserTest.java"
cp "$SRC/ZlDiagnostics.java" "$WORK/src/io/github/sweetime/ZlDiagnostics.java"
"$JAVAC" --release 17 -encoding UTF-8 -classpath "$ANDROID_JAR" \
    -d "$WORK/classes" "$WORK/src/io/github/sweetime/Native.java" \
    "$WORK/src/io/github/sweetime/ZlDiagnostics.java" "$WORK/src/io/github/sweetime/ParserTest.java"
"$JAVA" -cp "$WORK/classes" io.github.sweetime.ParserTest
