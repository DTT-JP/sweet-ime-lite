#!/bin/bash
# Host-JVM test of AssetCatalog.java (v3 辞書・モデル切替 profile manifest,
# SHA-256, magic checks, import file names). AssetCatalog is pure Java (no
# Android imports), so it compiles and runs on the desktop JVM.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/android/app/src/io/github/sweetime"
WORK="${WORK:-${TMPDIR:-/tmp}/sweet-ime-asset-catalog-test}"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"

rm -rf "$WORK"
mkdir -p "$WORK/src/io/github/sweetime" "$WORK/classes"
cp "$SRC/AssetCatalog.java" "$WORK/src/io/github/sweetime/AssetCatalog.java"
cp "$ROOT/tools/AssetCatalogTest.java" "$WORK/src/io/github/sweetime/AssetCatalogTest.java"
"$JAVAC" --release 17 -encoding UTF-8 \
    -d "$WORK/classes" "$WORK/src/io/github/sweetime/AssetCatalog.java" "$WORK/src/io/github/sweetime/AssetCatalogTest.java"
"$JAVA" -cp "$WORK/classes" io.github.sweetime.AssetCatalogTest
