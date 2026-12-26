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
               'softkeyBar.setButtonsNativeCenter', 'softkeyBar.setButtons',
               'setFocusableInTouchMode(true)', 'requestRowFocus',
               'onConfigurationChanged']:
    assert needle in settings, f'SettingsActivity missing {needle}'
for old in ['KEYCODE_F2', 'KEYCODE_F4', 'KEYCODE_F9']:
    assert old not in settings, f'SettingsActivity must not hard-map {old}'
assert 'KEYCODE_SOFT_LEFT' not in settings and 'KEYCODE_SOFT_RIGHT' not in settings, \
    'SettingsActivity should use AquosKeys helpers for soft keys'

# SweetIme: measured table, center handler, SoftkeyBar, rotation, no old F4/F9 mappings
for needle in ['handleCenterKey', 'AquosKeys.isLeftSoft',
               'AquosKeys.isRightSoft', 'AquosKeys.isCenter', 'Native.aquosPassThrough',
               'SoftkeyBar.attach', 'softkeyBar.setButtonsNativeCenter',
               'softkeyBar.setButtons', 'onConfigurationChanged',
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
                 r'if \(!isAquosHoldingInput\(\)\) \{\s*'
                 r'if \(keyCode == KeyEvent\.KEYCODE_BACK \|\| keyCode == KeyEvent\.KEYCODE_ESCAPE\) \{\s*'
                 r'if \(event\.getRepeatCount\(\) == 0\) closeIme\(\);\s*'
                 r'return true;\s*'
                 r'\}\s*'
                 r'return false;\s*'
                 r'\}\s*'
                 r'return handleAquosClearKey\(keyCode, event\);', aqbody), \
    'Idle BACK/ESCAPE must close the IME (closeIme); idle DEL passes through (return false)'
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

# SoftkeyBar coexistence + center rule (verified on SG805SH/NP805SH):
# D-pad selection navigation → native round "@SK_AUTO_SELECT";
# non-D-pad (typing / composing / idle text field) → text label; CSK never blank.
sg = method_body(ime, 'private void updateAquosSoftGuide()')
for needle in ['imeReleasing', 'isActiveTextTarget()', 'aquosOverlayOpen()']:
    assert needle in sg, f'updateAquosSoftGuide missing {needle}'
assert sg.index('imeReleasing') < sg.index('setButtons'), 'SoftkeyBar guard must precede setButtons'
assert sg.index('isActiveTextTarget()') < sg.index('setButtons'), 'SoftkeyBar guard must precede setButtons'
assert 'center = ""' not in sg and 'center = null' not in sg, \
    'Softkey center must never be blank ("" makes the whole bar transparent on SG805SH)'
assert sg.count('nativeCenter = true;') >= 3, \
    'emoji/menu/quick/clipboard/candidate grid must use the native round center'
assert 'softkeyBar.setButtonsNativeCenter(left, right, leftEnabled, rightEnabled)' in sg
assert 'softkeyBar.setButtons(left, center, right, leftEnabled, centerEnabled, rightEnabled)' in sg
assert 'aquosGridNavigable()' in sg, 'candidate grid D-pad navigation branch missing'
assert 'center = "確定"' in sg, 'composing/pending center text label missing'
assert 'center = idleEnterLabel()' in sg, 'idle text field center must be a text label'
for lbl in ['"前タブ"', '"次タブ"', '"決定"', '"確定"', '"文字種"', '"変換"', '"記号"', '"閉じる"']:
    assert lbl in sg, f'updateAquosSoftGuide missing label {lbl}'
grid = method_body(ime, 'private boolean aquosGridNavigable()')
for needle in ['aquosLayout != 2', 'aquosPending.isEmpty()', 'aquosSel >= 0', 'n > 1',
               'aquosCellRow', 'aquosFlowRows']:
    assert needle in grid, f'aquosGridNavigable missing {needle}'
idle = method_body(ime, 'private String idleEnterLabel()')
for needle in ['IME_ACTION_SEARCH', 'IME_ACTION_SEND', 'IME_ACTION_DONE', 'IME_ACTION_GO',
               'IME_ACTION_NEXT', 'IME_ACTION_PREVIOUS', 'IME_FLAG_NO_ENTER_ACTION',
               'TYPE_TEXT_FLAG_MULTI_LINE', '"検索"', '"送信"', '"完了"', '"改行"', '"決定"']:
    assert needle in idle, f'idleEnterLabel missing {needle}'

# SettingsActivity center rule: D-pad rows → native round; EditText / empty page → text.
sk = method_body(settings, 'private void updateSoftKeys()')
assert 'setButtonsNativeCenter' in sk and 'softkeyBar.setButtons(' in sk
assert 'center = ""' not in sk and 'center = null' not in sk, \
    'Settings center must never be blank'
assert 'center = editEnterLabel(' in sk, 'EditText focus must show a text center label'
assert 'centerEnabled = false' in sk, 'empty page must disable the text center'
assert sk.count('nativeCenter = true;') >= 2, \
    'Settings main menu and every sub-page list move rows with the D-pad → native center'
edit_lbl = method_body(settings, 'private static String editEnterLabel(EditText e)')
for needle in ['IME_ACTION_SEARCH', 'IME_ACTION_SEND', 'IME_ACTION_DONE',
               'IME_FLAG_NO_ENTER_ACTION', 'TYPE_TEXT_FLAG_MULTI_LINE',
               '"検索"', '"送信"', '"完了"', '"改行"', '"決定"']:
    assert needle in edit_lbl, f'editEnterLabel missing {needle}'

# AndroidManifest: optional NextFP uses-library inside <application> (aapt2 rejects <manifest>).
app_start = manifest.index('<application')
app_end = manifest.index('</application>')
assert re.search(r'<uses-library\s+[^>]*android:name="com\.nextfp\.android\.util"[^>]*'
                 r'android:required="false"[^>]*/>', manifest[app_start:app_end], re.S), \
    'AndroidManifest must declare <uses-library android:name="com.nextfp.android.util" android:required="false" /> inside <application>'
assert 'uses-library' not in manifest[:app_start], \
    'uses-library must be inside <application>, not directly under <manifest>'

# SoftkeyBar exact verified API / constants (SG805SH/NP805SH, Android 8.1).
for needle in ['NEXTFP_GUIDE = "com.nextfp.android.util.NfpSoftkeyGuide"',
               'NEXTFP_CONSTANTS = "com.nextfp.android.app.NfpConstants"',
               'FEATURE_3BUTTON = "com.nextfp.android.util.nfpsoftkeyguide.3button"',
               'static final int INDEX_CSK = 0', 'static final int INDEX_SK1 = 1',
               'static final int INDEX_SK2 = 2', 'static final int INDEX_SK3 = 3',
               'static final int INDEX_SK4 = 4', 'static final int FLAG_KEEP_STATE = 1',
               'static final String AUTO_SELECT = "@SK_AUTO_SELECT"',
               'hasSystemFeature(FEATURE_3BUTTON)', 'setButtonsNativeCenter',
               'setButtons(', 'translucent', 'invokeQuiet(show)', 'invokeQuiet(invalidate)',
               'MODE_NATIVE = "native-csk"', 'MODE_TEXT = "text-csk"',
               '3button=', 'mode=']:
    assert needle in softbar, f'SoftkeyBar missing verified constant/API: {needle}'
softbar_code = re.sub(r'/\*.*?\*/', '', softbar, flags=re.S)
softbar_code = re.sub(r'//[^\n]*', '', softbar_code)
assert 'com.nextfp.android.util.NfpConstants' not in softbar_code, \
    'NfpConstants lives in com.nextfp.android.app, never .util'
assert '"com.nextfp.android.app.NfpConstants"' in softbar_code, \
    'NfpConstants package must be com.nextfp.android.app'
assert 'unsetOperation' not in softbar_code, 'unsetOperation must never be used to restore CSK'
apply_body = method_body(softbar, 'private boolean apply(CharSequence left')
assert apply_body.index('translucent') < apply_body.index('applySlot(1')
assert apply_body.index('applySlot(1') < apply_body.index('invokeQuiet(show)')
assert apply_body.index('invokeQuiet(show)') < apply_body.index('invokeQuiet(invalidate)')
slot_body = method_body(softbar, 'private boolean applySlot(int which')
assert 'if (which == 1)' in slot_body and 'label = AUTO_SELECT' in slot_body, \
    'CSK must never be blank: blank center falls back to @SK_AUTO_SELECT'
assert 'label = " "' in slot_body, 'unused side slot must keep a non-empty token'
assert 'setEnabled.invoke(guide, idx, on)' in slot_body, 'disabled slots must use setEnabled(idx, false)'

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


# --- 実機バグ7件 (fix/aquos-7bugs) ---------------------------------------
# #1 long single-line texts scroll left-right (marquee) while focused / shown.
assert 'marqueeOnFocus(' in settings and 'TruncateAt.MARQUEE' in settings, \
    'SettingsActivity must marquee long single-line text instead of truncating it'
for needle in ['marqueeOnFocus(row.title, rowActive)', 'marqueeOnFocus(row.value, rowActive)']:
    assert needle in method_body(settings, 'private void applyRowFocus(Row row, boolean focused)'), \
        f'applyRowFocus missing {needle}'
assert 'titleBar.setMarqueeRepeatLimit(-1)' in settings, 'header title must marquee when long'
assert 'AQUOS_CANDIDATE_MAX_LINES' in ime and 'setMaxLines(AQUOS_CANDIDATE_MAX_LINES)' in ime, \
    'long candidate chips must not be silently cut at 4 lines'
assert 'scrollAquosSelectedCell(' in ime and 'setMarqueeRepeatLimit(-1)' in ime, \
    'long candidates / status note must be readable (scroll / marquee)'
assert 'scrollAquosSelectedCell(keyCode)' in aqbody, 'D-pad must scroll a tall selected candidate first'

# #2 update / notes bodies are D-pad reading steps (top to bottom) before the buttons.
assert 'boolean textStep;' in settings and 'private void addTextStep(TextView t)' in settings
assert 'addTextStep(t);' in method_body(settings, 'private void addHeading(String title)'), \
    'headings must be registered as D-pad text steps'
assert 'addTextStep(t);' in method_body(settings, 'private TextView addNote(String s)'), \
    'notes must be registered as D-pad text steps'
mf = method_body(settings, 'private void moveFocus(int dir)')
assert 'if (scrollFocusedText(dir)) return;' in mf and 'navDir = dir;' in mf, \
    'moveFocus must scroll long text steps page by page before moving to the next item'
assert 'private boolean scrollFocusedText(int dir)' in settings
assert 'scrollTextStepIntoView(chosen.view, navDir >= 0)' in method_body(settings, 'private void requestRowFocus(int index)')
assert 'if (row.textStep)' in method_body(settings, 'private void activateRow(Row row)'), \
    'Center on a text step must not activate anything'
assert "if (r.textStep) return" in settings
assert 'notes.length() > 8000' in settings and 'notes.substring(0, 800)' not in settings, \
    'release notes must be shown in full (the 800-char cut hid the end of the notes)'

# #3 12-key jump numbers on every sub-page too (1..9, *, 0, # auto-assigned per row).
assert 'private int takeAutoJump()' in settings
nr = method_body(settings, 'private Row newRow(int jump, String titleText, Supplier<String> valueText,')
assert 'if (jump < 0) jump = takeAutoJump();' in nr, 'sub-page rows must get automatic jump numbers'
assert 'int jump = takeAutoJump();' in method_body(settings, 'private Row addFieldRow(String label, EditText edit)')
assert 'nextAutoJump = page.equals(MAIN) ? -1 : 0;' in settings, \
    'auto jump numbering must reset per sub-page (top menu keeps its explicit 0..11 jumps)'

# #4 close the IME on purpose (quick menu 「IMEを閉じる」 / idle 戻る).
assert '"IMEを閉じる"' in ime and 'private void closeIme()' in ime
close_body = method_body(ime, 'private void closeIme()')
assert 'requestHideSelf(0)' in close_body, 'closeIme must call requestHideSelf(0)'
assert 'static final String[] AQUOS_QUICK_LABELS' in ime
ql = ime[ime.index('AQUOS_QUICK_LABELS = {'):ime.index('};', ime.index('AQUOS_QUICK_LABELS = {'))]
assert 'IMEを閉じる' in ql, 'quick menu must offer IMEを閉じる'
assert '6 IMEを閉じる' in ime
assert 'KEYCODE_1 + AQUOS_QUICK_LABELS.length - 1' in ime, 'quick menu keys 1..6 must cover all entries'
qk = method_body(ime, 'private boolean handleAquosQuickKey(int keyCode, KeyEvent event)')
assert 'aquosQuickActivate(keyCode - KeyEvent.KEYCODE_1)' in qk

# #5 ZL稼働 shows from the start of the model run (Native.refine) until it ends.
assert 'private boolean zlRunning;' in ime
jobrun = method_body(ime, 'public void run()')
assert jobrun.index('setZlRunning(this, true)') < jobrun.index('Native.refine(reading, left)') \
       < jobrun.index('setZlRunning(this, false)'), \
    'ZL稼働 must turn on before Native.refine() starts and off when the job ends'
assert 'zlActive && (zlRunning || zlLive)' in ime, 'the badge must show while zlRunning'
assert 'setZlRunning(null, false)' in method_body(ime, 'private void cancelLive()'), \
    'cancel must clear the running indicator'
assert 'private void setZlRunning(LiveJob job, boolean running)' in ime

# #6 toggle / cycle row values are re-evaluated so 自動確認 OFF actually shows OFF.
assert 'row.valueText = valueText;' in nr, 'newRow must keep the value supplier'
ra = method_body(settings, 'private void refreshAll()')
assert 'r.valueText.get()' in ra, 'refreshAll must re-evaluate every row value supplier'
assert 'refreshers.add(this::updateUpdate);' in method_body(settings, 'private void updatePage()'), \
    'update page action row must refresh its value (更新 / 確認 / 取消) with refreshAll'
assert '"アップデートを自動で確認"' in settings and 'Updater.AUTO_CHECK' in settings

print('Source guards OK: consolidated SettingsActivity, Center/soft keys, SoftkeyBar, rotation, measured key table')
EOF
