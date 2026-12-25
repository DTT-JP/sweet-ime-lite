#!/bin/bash
# Host-JVM test of AquosKeys.java (measured AQUOSケータイ3 keycode table)
# plus source guards for SettingsActivity / SweetIme / SoftkeyBar / Manifest.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/android/app/src/io/github/sweetime"
WORK="${WORK:-${TMPDIR:-/tmp}/sweet-ime-aquos-keys-test}"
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
cp "$SRC/AquosKeys.java" "$WORK/src/io/github/sweetime/AquosKeys.java"
cp "$ROOT/tools/AquosKeysTest.java" "$WORK/src/io/github/sweetime/AquosKeysTest.java"
"$JAVAC" --release 17 -encoding UTF-8 -classpath "$ANDROID_JAR" \
    -d "$WORK/classes" "$WORK/src/io/github/sweetime/AquosKeys.java" "$WORK/src/io/github/sweetime/AquosKeysTest.java"
"$JAVA" -cp "$WORK/classes" io.github.sweetime.AquosKeysTest

python3 - "$ROOT" <<'EOF'
import sys, os, re
root = sys.argv[1]
src = os.path.join(root, 'android/app/src/io/github/sweetime')
def read(name):
    return open(os.path.join(src, name), encoding='utf-8').read()
def method_body(text, sig):
    i = text.index(sig)
    j = text.index('{', i)
    depth = 0
    k = j
    while k < len(text):
        c = text[k]
        if c == '{':
            depth += 1
        elif c == '}':
            depth -= 1
            if depth == 0:
                return text[j:k + 1]
        k += 1
    raise AssertionError('unbalanced method: ' + sig)

settings = read('SettingsActivity.java')
ime = read('SweetIme.java')
keys = read('AquosKeys.java')
softbar = read('SoftkeyBar.java')
emoji = read('EmojiPanel.java')
manifest = open(os.path.join(root, 'android/app/AndroidManifest.xml'), encoding='utf-8').read()

# Consolidated single ケータイ設定 menu (12 rows, 1..9 * 0 #)
for label in ['ケータイ設定', '入力方式', '辞書・モデル切替', 'ZenzLite v2', '候補の行数', '学習機能',
              'クリア長押し', '文字キー（Shift）の割当', '試し打ち',
              'キーボード管理・有効化', 'キーボードを切り替え', 'ユーザー辞書',
              'アップデート確認', 'このアプリについて・診断']:
    assert label in settings, f'SettingsActivity missing consolidated row/page: {label}'

# v3 「辞書・モデル切替」 sub-page (dictionary & model switching)
store = read('AssetStore.java')
catalog = read('AssetCatalog.java')
for needle in ['辞書・モデル切替', 'AssetStore.applySelection', 'ACTION_OPEN_DOCUMENT',
               '未取得', '使用中', 'AssetStore.downloadProfile', 'AssetStore.importUri',
               'AssetStore.deleteOptional']:
    assert needle in settings, f'SettingsActivity missing asset switch code: {needle}'
for needle in ['Native.switchAssets', 'sw02_d7000_k1024r.dict', 'v3_xsmall-iq4wte-p192.swz',
               'SHA-256', 'bundled-assets.stamp']:
    assert needle in store or needle in catalog, f'AssetStore/AssetCatalog missing {needle}'
assert 'static native String switchAssets(' in read('Native.java')
assert 'static native String assetsInfo(' in read('Native.java')
assert 'zenzliteActive' in read('SweetIme.java')
assert 'AssetStore.ensureBundled' in ime and 'Native.switchAssets' in ime, \
    'SweetIme.loadEngine must copy the bundled v3 assets and apply the saved profile'
assert 'sw02_d7000_k1024r.dict' in catalog and 'v3_sweetzenz-iq4wte-p384.swz' in catalog

# Old bloated pages / dead links removed
for old in ['openPage(HOME)', 'aiPage(', 'themePage(', 'conversionPage(', 'keyboardPage(',
            'learningPage(', 'reportsSection(', 'alphaFeedbackSection(', 'startDownload(']:
    assert old not in settings, f'SettingsActivity still has removed old page/code: {old}'

# Center/決定 and soft keys unified in SettingsActivity
for needle in ['dispatchKeyEvent', 'AquosKeys.isCenter', 'AquosKeys.isLeftSoft',
               'AquosKeys.isRightSoft', 'AquosKeys.isPassThrough', 'SoftkeyBar.attach',
               'softkeyBar.setKeys', 'setFocusableInTouchMode(true)', 'requestRowFocus',
               'onConfigurationChanged']:
    assert needle in settings, f'SettingsActivity missing {needle}'
for old in ['KEYCODE_F2', 'KEYCODE_F4', 'KEYCODE_F9']:
    assert old not in settings, f'SettingsActivity must not hard-map {old}'
assert 'KEYCODE_SOFT_LEFT' not in settings and 'KEYCODE_SOFT_RIGHT' not in settings, \
    'SettingsActivity should use AquosKeys helpers for soft keys'

# SweetIme: measured table, center handler, SoftkeyBar, rotation, no old F4/F9 mappings
for needle in ['handleCenterKey', 'AquosKeys.isLeftSoft',
               'AquosKeys.isRightSoft', 'AquosKeys.isCenter', 'Native.aquosPassThrough',
               'SoftkeyBar.attach', 'softkeyBar.setKeys', 'onConfigurationChanged',
               'aquosVisibleRows', 'aquosRowHeight', 'onEvaluateFullscreenMode']:
    assert needle in ime, f'SweetIme missing {needle}'
for old in ['KEYCODE_F2', 'KEYCODE_F4', 'KEYCODE_F9']:
    assert old not in ime, f'SweetIme must not hard-map {old}'
assert 'KEYCODE_SOFT_RIGHT' not in ime, 'SweetIme must route right soft (F2) through AquosKeys'
assert 'KEYCODE_SOFT_LEFT' not in ime, 'SweetIme must route left soft (F1) through AquosKeys'
assert 'toggleZenzlite();' in ime and 'KEYCODE_F3' not in ime, \
    'Shift is F3 via AquosKeys/Native; ZenzLite never bound to F3 directly'
toggle_zenzlite = method_body(ime, 'private void toggleZenzlite()')
assert toggle_zenzlite.index('assetWorker.execute') < toggle_zenzlite.index('AssetStore.applySelection') \
       < toggle_zenzlite.index('main.post'), 'ZenzLite model switching must run off the IME thread'
assert 'if (destroyed) return;' in toggle_zenzlite, \
    'asset switch completion must ignore a destroyed IME service'
assert 'assetWorker.shutdownNow()' in method_body(ime, 'public void onDestroy()'), \
    'asset worker must stop when the IME service is destroyed'

# --- S-Shoin coexistence golden gate (#1143 / #1157) ----------------------
# isActiveTextTarget(): EditorInfo != null, not TYPE_NULL, input view shown.
att = method_body(ime, 'private boolean isActiveTextTarget()')
for needle in ['ei == null', 'InputType.TYPE_MASK_CLASS', 'InputType.TYPE_NULL',
               'isInputViewShown()']:
    assert needle in att, f'isActiveTextTarget() must check {needle}'
assert att.count('return false;') >= 3, 'isActiveTextTarget() must reject null/TYPE_NULL/hidden'

# onKeyDown: VERY TOP golden gate returns super.onKeyDown before any key handling
# (0-9, *, #, F1-F3, DPAD_*, BACK all reach SettingsActivity / foreground app).
onkeydown = method_body(ime, 'public boolean onKeyDown(int keyCode, KeyEvent event)')
gate = re.search(r'if \(!isActiveTextTarget\(\) && !aquosOverlayOpen\(\)\) \{\s*'
                 r'return super\.onKeyDown\(keyCode, event\);\s*\}', onkeydown)
assert gate is not None, 'onKeyDown missing early golden gate (!isActiveTextTarget && !overlay)'
for later in ['handleAquosSpecialKey', 'handleAquosKey', 'consumedKeys.add', 'logAquosKey']:
    assert gate.start() < onkeydown.index(later), \
        f'onKeyDown golden gate must run before {later}'

# onKeyUp: same gate + ACTION_DOWN symmetry (only consume UP when DOWN was consumed)
onkeyup = method_body(ime, 'public boolean onKeyUp(int keyCode, KeyEvent event)')
gate_up = re.search(r'if \(!isActiveTextTarget\(\) && !aquosOverlayOpen\(\)\) \{\s*'
                    r'consumedKeys\.remove\(keyCode\);\s*'
                    r'return super\.onKeyUp\(keyCode, event\);\s*\}', onkeyup)
assert gate_up is not None, 'onKeyUp missing golden gate symmetry'
assert 'if (consumedKeys.remove(keyCode)) return true;' in onkeyup
assert 'consumedKeys.remove(keyCode)' in onkeyup

# onKeyLongPress: only consume when the matching ACTION_DOWN was consumed (idle
# DPAD_CENTER long press passes to the app/OS)
kl = method_body(ime, 'public boolean onKeyLongPress(int keyCode, KeyEvent event)')
assert 'consumedKeys.contains(keyCode)' in kl and 'super.onKeyLongPress' in kl, \
    'onKeyLongPress must pass through keys SweetIME did not consume'

# onEvaluateInputViewShown: never show / claim isInputViewShown on non-text screens
ev = method_body(ime, 'public boolean onEvaluateInputViewShown()')
assert 'ei == null' in ev and 'InputType.TYPE_NULL' in ev and 'return false;' in ev, \
    'onEvaluateInputViewShown must return false for null / TYPE_NULL editor info'

# handleAquosKey: Center / Back / D-pad pass through when idle (no overlay/pending/
# preview/composing/candidates)
aqbody = method_body(ime, 'private boolean handleAquosKey(int keyCode, KeyEvent event)')
assert re.search(r'if \(AquosKeys\.isClearOrBack\(keyCode\)\) \{\s*'
                 r'if \(!isAquosHoldingInput\(\)\) return false;\s*'
                 r'return handleAquosClearKey\(keyCode, event\);', aqbody), \
    'Idle BACK/DEL must pass through (return false)'
assert re.search(r'if \(AquosKeys\.isCenter\(keyCode\)\) \{\s*'
                 r'if \(!isAquosHoldingInput\(\)\) return false;\s*'
                 r'if \(event\.getRepeatCount\(\) > 0\) return true;\s*'
                 r'return handleCenterKey\(\);', aqbody), \
    'DPAD_CENTER/ENTER must only call handleCenterKey while holding input; idle returns false'
assert re.search(r'if \(dpadKey && !isAquosHoldingInput\(\)\) return false;', aqbody), \
    'Idle D-pad must pass through (return false)'
assert 'private boolean isAquosHoldingInput()' in ime and 'candidateItems.length > 0' in ime

# handleCenterKey never confirms to the editor while idle (no sendConfirmToEditor /
# performEditorAction / sendDownUpKeyEvents(KEYCODE_ENTER)) and returns false at end
hc = method_body(ime, 'private boolean handleCenterKey()')
for bad in ['sendConfirmToEditor', 'performEditorAction', 'sendDownUpKeyEvents', 'KEYCODE_ENTER']:
    assert bad not in hc, f'handleCenterKey must not confirm idle via {bad}'
assert hc.rstrip().endswith('return false;\n    }'), 'handleCenterKey must return false when idle'
assert 'sendConfirmToEditor' not in ime, 'sendConfirmToEditor must be removed (idle confirm)'

# SoftkeyBar coexistence: only the active text target / overlay writes the OS bar;
# idle center label is empty (決定 only for overlay / 確定 only while composing)
sg = method_body(ime, 'private void updateAquosSoftGuide()')
for needle in ['imeReleasing', 'isActiveTextTarget()', 'aquosOverlayOpen()']:
    assert needle in sg, f'updateAquosSoftGuide missing {needle}'
assert sg.index('imeReleasing') < sg.index('setKeys'), 'SoftkeyBar guard must precede setKeys'
assert sg.index('isActiveTextTarget()') < sg.index('setKeys'), 'SoftkeyBar guard must precede setKeys'
assert 'center = "";' in sg, 'Idle soft key center label must be empty (Center passes through)'
for lbl in ['"前タブ"', '"次タブ"', '"決定"', '"確定"']:
    assert lbl in sg, f'updateAquosSoftGuide missing label {lbl}'

# Emoji picker: D-pad cursor, Center insert, Left/Right soft short = prev/next tab,
# long press = close, BACK = close immediately.
assert 'void prevCategory()' in emoji and 'stepSection(-1)' in emoji, \
    'EmojiPanel prevCategory() missing'
assert 'void nextCategory()' in emoji and 'stepSection(1)' in emoji, \
    'EmojiPanel nextCategory() missing'
he = method_body(ime, 'private boolean handleAquosEmojiKey(int keyCode, KeyEvent event)')
for needle in ['emojiPanel.moveCursor(0, -1)', 'emojiPanel.moveCursor(0, 1)',
               'emojiPanel.moveCursor(-1, 0)', 'emojiPanel.moveCursor(1, 0)',
               'emojiPanel.activate()', 'closeEmojiPanel()',
               'softLeftLong', 'softRightLong']:
    assert needle in he, f'handleAquosEmojiKey missing {needle}'
assert 'emojiPanel.prevCategory()' in onkeyup, 'Left soft short press must go to previous emoji tab'
assert 'emojiPanel.nextCategory()' in onkeyup, 'Right soft short press must go to next emoji tab'
for fn in ['private void onSoftLeftLong()', 'private void onSoftRightLong()']:
    assert 'closeEmojiPanel()' in method_body(ime, fn), f'{fn} long press must close the emoji panel'
assert 'private void closeEmojiPanel()' in ime

# --- ZL logo / live indicator / variable-width wrapping candidates (#1185) ---
assert '"ZL2"' not in ime, 'status UI must use ZL (not ZL2)'
assert '"ZL"' in ime and 'ZL稼働' in ime, 'ZL logo pill and separate live indicator missing'
assert 'aquosZlLiveBadge' in ime and 'zenzliteActive()' in ime
assert 'private boolean zlLive;' in ime and 'private String zlSurface = "";' in ime
# Honest Rust flag: only apply_live (reranker actually produced the surface) sets it
lib_rs = open(os.path.join(root, 'crates/android/src/lib.rs'), encoding='utf-8').read()
assert 'zl_reading' in lib_rs and 'zl_surface' in lib_rs
assert 'zenzlite_active()' in lib_rs and 'u8::from(zl_live)' in lib_rs
native_java = read('Native.java')
assert 'boolean zlLive;' in native_java and 'String zlSurface' in native_java
assert 'st.zlLive = f.length >= 9' in native_java and 'f[9]' in native_java
# v3.0.2: ZL live-refinement diagnostics (adaptive Enter wait + counters)
zld = read('ZlDiagnostics.java')
for needle in ['LIVE_DELAY_MS = 250', 'ENTER_WAIT_MS = 900', 'ENTER_WAIT_MIN_MS = 500',
               'ENTER_WAIT_MAX_MS = 1500', 'clampEnterWaitMs', 'last_ms=', 'changed=',
               'unchanged=', 'cancel=', 'timeout=', 'low_load_skip=']:
    assert needle in zld, f'ZlDiagnostics missing {needle}'
assert 'ZlDiagnostics.summary()' in settings, 'Settings 診断 must show the ZL summary'
assert 'ZlDiagnostics.enterWaitMs()' in ime and 'ZlDiagnostics.LIVE_DELAY_MS' in ime
assert 'ZlDiagnostics.recordDone(' in ime and 'ZlDiagnostics.record("low_load_skip")' in ime
assert 'Log.i(TAG, ZlDiagnostics.summary())' in ime
assert 'static native boolean liveLowLoadBlocked(' in native_java
assert 'Native.liveLowLoadBlocked(ctx)' in ime
assert 'live_blocked_by_low_load' in lib_rs
engine_live = open(os.path.join(root, 'crates/engine/src/session/live.rs'), encoding='utf-8').read()
assert 'live_low_load_skips' in engine_live and 'live_request_skipped' in engine_live
assert 'pub use live::live_low_load_skips;' in open(os.path.join(root, 'crates/engine/src/session.rs'), encoding='utf-8').read()
# v3.0.2: AQUOS prefix predictions (12 slots, learning > user dictionary > system)
assert 'AQUOS_SUGGESTION_LIMIT: usize = 12' in lib_rs
assert 'session.suggestion_limit = AQUOS_SUGGESTION_LIMIT' in lib_rs
assert 'pub suggestion_limit: usize' in open(os.path.join(root, 'crates/engine/src/session.rs'), encoding='utf-8').read()
assert 'let suggest = !restricted' in engine_live, 'private fields must not surface predictions'
converter_rs = open(os.path.join(root, 'crates/engine/src/converter.rs'), encoding='utf-8').read()
assert 'COMPLETION_CACHE_LIMIT: usize = 12' in converter_rs
assert 'Native_liveLowLoadBlocked' in open(os.path.join(root, 'crates/android/src/ffi.rs'), encoding='utf-8').read()
# apply_live now reports the honest ZL-active snapshot even when text is unchanged
assert 'Some(self.snapshot())' in lib_rs
# Variable-width flow rows + ScrollView + auto-scroll + per-candidate ZL chip
assert 'private ScrollView aquosScroll;' in ime
assert 'aquosFlowRows' in ime and 'aquosCellRow' in ime and 'aquosCellCol' in ime
assert 'private View buildAquosCandidateCell(' in ime
assert 'chip.setText("ZL")' in ime, 'candidate ZL chip missing'
assert 'smoothScrollTo' in ime, 'candidate auto-scroll missing'
assert 'label.setSingleLine(false)' in ime and 'label.setEllipsize(null)' in ime, \
    'long candidates must wrap instead of truncating with ...'
assert 'resetAquosScrollForFixedGrid()' in ime
# Provisional display of the selected candidate above the keyboard (#1197)
assert 'private void showProvisionalCandidate()' in ime
assert 'ic.setComposingText(styled, 1)' in ime
assert 'moveAquosSelection(' in ime
assert 'showProvisionalCandidate();' in method_body(ime, 'private boolean handleAquosGridKey(int keyCode)')
assert 'showProvisionalCandidate();' in method_body(ime, 'private void moveAquosSelection(int delta)')
assert 'shown.addLast(((long) len << 32) | len);' in ime, \
    'provisional preedit must be recorded in shown so onUpdateSelection keeps it'

# SoftkeyBar reflection wrapper for the REAL OS bar
for needle in ['com.nextfp.android.util.NfpSoftkeyGuide', 'jp.co.sharp.android.util.SharpSoftkeyGuide',
               'jp.kyocera.kcfp.util.KCfpSoftkeyGuide', 'getSoftkeyGuide', 'setText',
               'setEnabled', 'invalidate', 'isNativeSupported', 'diagnostic']:
    assert needle in softbar, f'SoftkeyBar missing {needle}'
assert 'getWindow' not in softbar, 'SoftkeyBar should only take a Window via reflection'

# AquosKeys exact table + no old SH-06G mapping
for needle in ['KEYCODE_F1', 'KEYCODE_F2', 'KEYCODE_F3', 'KEYCODE_F4', 'KEYCODE_F9',
               'KEYCODE_CALL', 'KEYCODE_DPAD_CENTER', 'KEYCODE_BACK', 'KEYCODE_0', 'KEYCODE_POUND']:
    assert needle in keys, f'AquosKeys missing {needle}'
assert 'F2=Camera' not in (keys + ime + settings) and 'F4=Browser' not in (keys + ime + settings)

# Rotation support: SettingsActivity handles config changes (no portrait lock)
assert 'android:configChanges="orientation|screenSize|keyboardHidden|keyboard|screenLayout|smallestScreenSize"' in manifest
assert 'screenOrientation' not in manifest

print('Source guards OK: consolidated SettingsActivity, Center/soft keys, SoftkeyBar, rotation, measured key table')
EOF
