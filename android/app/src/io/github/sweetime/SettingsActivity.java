package io.github.sweetime;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * SweetIME Lite — the single consolidated AQUOSケータイ3 settings screen.
 *
 * <p>One clean 12-key menu (1..9, *, 0, #) in the classic Sharp feature-phone
 * style: white background, thin #D6DBE0 dividers, deep-slate header (#1F2937),
 * blue #1565C0 selection bar with white text. Everything is operated with the
 * physical keypad:</p>
 * <ul>
 *   <li>Left soft key (メール / F1=131, fallback SOFT_LEFT / MENU): 戻る on
 *       subpages, disabled on the top screen</li>
 *   <li>Center / 決定 (DPAD_CENTER=23, ENTER): 選択 / 決定 / 切替</li>
 *   <li>Right soft key (インターネット / F2=132, fallback SOFT_RIGHT): 閉じる</li>
 *   <li>D-pad up/down: move, left/right: change value</li>
 *   <li>1..9, *, 0, #: jump to and activate the matching row</li>
 *   <li>BACK (4) / DEL: parent page / close</li>
 *   <li>F3 (文字): opens [6] 文字キー（Shift）割当 on the top screen</li>
 *   <li>F4 (カメラ・テレビ), F9 (外画面点灯), CALL (5): OS pass-through</li>
 * </ul>
 *
 * <p>The REAL OS bottom softkey bar (NfpSoftkeyGuide) is populated through
 * {@link SoftkeyBar}; the old in-app fake bottom bar is hidden whenever the
 * native guide is available and only shows as a minimal fallback elsewhere.</p>
 */
public final class SettingsActivity extends Activity {
    private static final String TAG = "SweetIME";
    private static final String MAIN = "main";
    private static final String SHIFT_KEY = "shift";
    private static final String TEST = "test";
    private static final String USER_DICT = "user_dict";
    private static final String WORD_EDIT = "word_edit";
    private static final String UPDATE = "update";
    private static final String ABOUT = "about";
    private static final String LICENSE = "license";
    private static final String ASSETS = "assets";
    private static final int REQ_IMPORT_DICT = 4101;
    private static final int REQ_IMPORT_MODEL = 4102;

    private static final String PREF_DIAG_LAST = "diag_last_key_settings";
    private static final String PREF_DIAG_SOFTKEY = "diag_softkey_settings";
    private static final String PREF_DIAG_SOFTKEY_IME = "diag_softkey_ime";
    private static final String PREF_DIAG_LAST_IME = "diag_last_key_ime";

    // ---- AQUOSケータイ3 authentic look ----
    private static final int C_BG = 0xFFFFFFFF;
    private static final int C_HEADER = 0xFF1F2937;
    private static final int C_HEADER_TEXT = 0xFFFFFFFF;
    private static final int C_SYSTEM_BAR = 0xFF111827;
    private static final int C_ROW_TEXT = 0xFF111827;
    private static final int C_ROW_VALUE = 0xFF1565C0;
    private static final int C_ROW_VALUE_OFF = 0xFF6B7280;
    private static final int C_DIVIDER = 0xFFD6DBE0;
    private static final int C_FOCUS = 0xFF1565C0;
    private static final int C_FOCUS_TEXT = 0xFFFFFFFF;
    private static final int C_NOTE = 0xFF374151;
    private static final int C_BADGE_BG = 0xFFEDF1F7;
    private static final int C_BADGE_LINE = 0xFFCBD5E1;
    private static final int C_FALLBACK_BAR = 0xFFEEF2F7;
    private static final int C_FALLBACK_TEXT = 0xFF1F2937;
    /** Highlight of a focused heading / note text block (D-pad reading steps). */
    private static final int C_STEP_FOCUS = 0xFFE3ECF7;

    /** Shortcut badges of the 12-key menu: 1 2 3 4 5 6 7 8 9 * 0 # (aquos.rs JUMP_LABELS). */
    private static final String[] JUMP_BADGES = {
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"
    };

    private String page = MAIN;
    private final ArrayDeque<String> stack = new ArrayDeque<>();
    private final ArrayList<Row> rows = new ArrayList<>();
    private final ArrayList<Runnable> refreshers = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());

    private LinearLayout root;
    private TextView titleBar;
    private ScrollView scroll;
    private LinearLayout box;
    private View softRule;
    private LinearLayout softBar;
    private TextView softLeftView;
    private TextView softCenterView;
    private TextView softRightView;
    private SoftkeyBar softkeyBar;
    private Prefs.Engine engine;

    private int focusIndex = 0;
    private int pendingFocus = -1;
    /** Next automatic 12-key jump index of a sub-page row (-1 on the top menu / once 12 are used). */
    private int nextAutoJump = -1;
    /** Direction of the last D-pad move (+1 down, -1 up) for text-block scroll alignment. */
    private int navDir = 1;
    private int aquosLastKeyCode;
    private int lastRecordedKey;

    private TextView aquosKeyInfo;
    private EditText testField;
    private EditText editReadingField;
    private EditText editSurfaceField;
    private String editOldReading = "";
    private String editOldSurface = "";
    private String editReadingInit = "";
    private String editSurfaceInit = "";

    private TextView updateText;
    private TextView updateNotes;
    private Row updateActionRow;
    private Row updateSkipRow;
    private TextView aboutDiag;
    /** 辞書・モデル切替 page: status/note line, last message and in-flight guard. */
    private TextView assetStatus;
    private String assetMessage = "";
    private volatile boolean assetBusy;

    private static final UpdateController updates = new UpdateController();
    private final Runnable updateListener = () -> {
        if (!isFinishing() && !isDestroyed()) updateUpdate();
    };

    // ---- Row model ----

    private static final class Row {
        final View view;
        final TextView title;
        final TextView value;
        final TextView badge;
        EditText field;
        Runnable click;
        IntConsumer adjust;
        int jump = -1;
        String baseTitle = "";
        boolean confirmArmed;
        Runnable confirmAction;
        /** True for a heading / note block: navigated by the D-pad to read, never activated. */
        boolean textStep;
        /** Re-evaluated by refreshAll() so toggles / cycles show their current value. */
        Supplier<String> valueText;

        Row(View view, TextView title, TextView value, TextView badge) {
            this.view = view;
            this.title = title;
            this.value = value;
            this.badge = badge;
        }
    }

    // ---- Lifecycle ----

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (getActionBar() != null) getActionBar().hide();
        engine = new Prefs.Engine(this);
        lastRecordedKey = Prefs.number(this, PREF_DIAG_LAST, 0);
        aquosLastKeyCode = lastRecordedKey;
        applySystemBars();

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);
        root.setFitsSystemWindows(true);

        titleBar = new TextView(this);
        titleBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleBar.setTextColor(C_HEADER_TEXT);
        titleBar.setTypeface(Typeface.DEFAULT_BOLD);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setSingleLine(true);
        // Long page titles marquee (left-right scroll) instead of stopping at "…".
        titleBar.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        titleBar.setMarqueeRepeatLimit(-1);
        titleBar.setSelected(true);
        titleBar.setIncludeFontPadding(false);
        titleBar.setPadding(dp(10), 0, dp(10), 0);
        titleBar.setBackgroundColor(C_HEADER);
        root.addView(titleBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(32)));

        scroll = new ScrollView(this);
        scroll.setBackgroundColor(C_BG);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(2), 0, dp(10));
        scroll.addView(box, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Minimal fallback softkey hint — hidden whenever the real OS
        // NfpSoftkeyGuide bar is available (which is the case on AQUOSケータイ3).
        softRule = rule(C_DIVIDER);
        root.addView(softRule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        softBar = new LinearLayout(this);
        softBar.setOrientation(LinearLayout.HORIZONTAL);
        softBar.setBackgroundColor(C_FALLBACK_BAR);
        softBar.setGravity(Gravity.CENTER_VERTICAL);
        softLeftView = softKey(Gravity.START);
        softCenterView = softKey(Gravity.CENTER);
        softRightView = softKey(Gravity.END);
        softBar.addView(softLeftView, new LinearLayout.LayoutParams(0, dp(22), 1));
        softBar.addView(softCenterView, new LinearLayout.LayoutParams(0, dp(22), 1));
        softBar.addView(softRightView, new LinearLayout.LayoutParams(0, dp(22), 1));
        root.addView(softBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(22)));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
                v.setPadding(0, bars.top, 0, Math.max(bars.bottom, ime.bottom));
            } else {
                v.setPadding(0, insets.getSystemWindowInsetTop(), 0,
                        insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(root);
        attachSoftkeyBar();

        if (saved != null) {
            pendingFocus = saved.getInt("focus", -1);
            ArrayList<String> savedStack = saved.getStringArrayList("stack");
            if (savedStack != null) {
                for (int i = savedStack.size() - 1; i >= 0; i--) stack.push(savedStack.get(i));
            }
        }
        String start;
        if (saved != null) {
            start = normalizePage(saved.getString("page", MAIN));
        } else {
            String extra = getIntent() != null ? getIntent().getStringExtra("page") : null;
            // The update notification opens "about": land on the update screen.
            start = "about".equals(extra) ? UPDATE : normalizePage(extra);
        }
        show(start);
        Updater.schedule(this);
        handleInstallStatus(getIntent());
        if (saved == null) {
            askNotificationsOnce();
            if (Updater.autoCheck(this) && Updater.due(this)) updates.check(this, true);
        }
    }

    private void applySystemBars() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        w.setStatusBarColor(C_SYSTEM_BAR);
        w.setNavigationBarColor(C_SYSTEM_BAR);
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.setSystemBarsAppearance(0,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } else {
            View decor = w.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    private void attachSoftkeyBar() {
        softkeyBar = SoftkeyBar.attach(getWindow());
        String d = softkeyBar.diagnostic();
        Log.i(TAG, "SoftkeyBar(settings): " + d);
        Prefs.keyboard(this).edit().putString(PREF_DIAG_SOFTKEY, d).apply();
        updateSoftKeys();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updates.attach(this, updateListener);
        refreshAll();
        updateSoftKeys();
    }

    @Override
    protected void onPause() {
        updates.detach(updateListener);
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleInstallStatus(intent)) return;
        String p = intent != null ? intent.getStringExtra("page") : null;
        if (p != null) show("about".equals(p) ? UPDATE : normalizePage(p));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("page", page);
        out.putInt("focus", focusIndex);
        out.putStringArrayList("stack", new ArrayList<>(stack));
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applySystemBars();
        attachSoftkeyBar();
        if (root != null) root.requestApplyInsets();
        refreshAll();
        requestRowFocus(focusIndex);
        updateSoftKeys();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            refreshAll();
            if (!(getCurrentFocus() instanceof EditText)) requestRowFocus(focusIndex);
            updateSoftKeys();
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        goBack();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private View rule(int color) {
        View v = new View(this);
        v.setBackgroundColor(color);
        return v;
    }

    private TextView softKey(int gravity) {
        TextView v = new TextView(this);
        v.setGravity(gravity | Gravity.CENTER_VERTICAL);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setIncludeFontPadding(false);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        v.setTextColor(C_FALLBACK_TEXT);
        v.setPadding(dp(6), 0, dp(6), 0);
        return v;
    }

    // ---- Physical keypad dispatch (AQUOSケータイ3 measured table) ----

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        final int code = event.getKeyCode();
        final int action = event.getAction();
        final int repeat = event.getRepeatCount();

        if (action == KeyEvent.ACTION_DOWN && repeat == 0) recordKey(code, event);

        // Camera/TV (F4=134), external display light (F9=139), CALL (5) ...
        // belong to the device OS: never consume them.
        if (AquosKeys.isPassThrough(code)) return super.dispatchKeyEvent(event);

        final View focused = getCurrentFocus();
        final boolean inEdit = focused instanceof EditText;

        if (inEdit) {
            if (AquosKeys.isLeftSoft(code) || code == KeyEvent.KEYCODE_BACK
                    || code == KeyEvent.KEYCODE_ESCAPE) {
                if (action == KeyEvent.ACTION_DOWN && repeat == 0) exitEditFocus();
                return true;
            }
            if (AquosKeys.isRightSoft(code)) {
                if (action == KeyEvent.ACTION_DOWN && repeat == 0) finish();
                return true;
            }
            // Text input, digits, cursor movement, Center/Enter stay in the field.
            return super.dispatchKeyEvent(event);
        }

        final boolean handled = AquosKeys.isCenter(code) || AquosKeys.isLeftSoft(code)
                || AquosKeys.isRightSoft(code) || AquosKeys.isClearOrBack(code)
                || code == AquosKeys.KEY_MOJI_SHIFT
                || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || AquosKeys.isJumpKeyCode(code);

        if (action == KeyEvent.ACTION_UP) {
            if (handled) return true;
            return super.dispatchKeyEvent(event);
        }
        if (action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);

        if (repeat > 0) {
            if (handled) return true;
            return super.dispatchKeyEvent(event);
        }

        // D-pad focus / value adjustment (our own focusIndex; works in touch mode too).
        if (code == KeyEvent.KEYCODE_DPAD_UP) { moveFocus(-1); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) { moveFocus(1); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) { adjustFocus(-1); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { adjustFocus(1); return true; }

        // Center / 決定: activate the highlighted row.
        if (AquosKeys.isCenter(code)) {
            Row r = currentRow();
            if (r != null) activateRow(r);
            else updateSoftKeys();
            return true;
        }

        // Left soft (メール / F1): 戻る on subpages, disabled on the top screen.
        if (AquosKeys.isLeftSoft(code)) {
            if (!stack.isEmpty()) goBack();
            return true;
        }

        // Right soft (インターネット / F2): 閉じる.
        if (AquosKeys.isRightSoft(code)) {
            finish();
            return true;
        }

        // 戻る / クリア (BACK=4, DEL, ESCAPE).
        if (AquosKeys.isClearOrBack(code)) {
            goBack();
            return true;
        }

        // 文字 (F3=133): on the top screen, open [6] 文字キー（Shift）割当.
        if (code == AquosKeys.KEY_MOJI_SHIFT) {
            if (page.equals(MAIN)) {
                Row target = findJumpRow(5);
                if (target != null) {
                    requestRowFocus(rows.indexOf(target));
                    activateRow(target);
                }
            }
            return true;
        }

        // 12-key jump: 1..9, *, 0, # (KEYCODE_0 is 7; unicode fallback included).
        int jump = AquosKeys.jumpIndex(code, event.getUnicodeChar());
        if (jump >= 0 && !event.isCtrlPressed() && !event.isAltPressed() && !event.isMetaPressed()) {
            Row target = findJumpRow(jump);
            if (target != null) {
                requestRowFocus(rows.indexOf(target));
                activateRow(target);
                return true;
            }
            if (page.equals(MAIN)) return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void recordKey(int keyCode, KeyEvent event) {
        int repeat = event.getRepeatCount();
        if (aquosKeyInfo != null) {
            aquosKeyInfo.setText("押したキー: " + keyCodeToString(keyCode) + " (" + keyCode + ")"
                    + (repeat > 0 ? " repeat=" + repeat : "")
                    + (AquosKeys.isPassThrough(keyCode) ? "  ※OSへ渡す" : ""));
        }
        if (repeat == 0 && keyCode != lastRecordedKey) {
            lastRecordedKey = keyCode;
            aquosLastKeyCode = keyCode;
            Prefs.keyboard(this).edit().putInt(PREF_DIAG_LAST, keyCode).apply();
            if (aboutDiag != null) refreshAboutDiag();
        }
        if (Prefs.aquosKeycodeLog(this) && repeat == 0) {
            Log.i(TAG, "AQUOS settings key: " + keyCodeToString(keyCode)
                    + " keyCode=" + keyCode + " scan=" + event.getScanCode());
            Toast.makeText(this, keyCodeToString(keyCode) + " (" + keyCode + ")",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private static String keyCodeToString(int keyCode) {
        String name = KeyEvent.keyCodeToString(keyCode);
        return name == null ? ("KEYCODE_" + keyCode) : name;
    }

    private static String keyCodeShort(int keyCode) {
        String n = keyCodeToString(keyCode);
        return n.startsWith("KEYCODE_") ? n.substring(8) : n;
    }

    // ---- Focus & row activation ----

    private Row findJumpRow(int jump) {
        for (Row r : rows) {
            if (r.jump == jump && r.view.getVisibility() == View.VISIBLE) return r;
        }
        return null;
    }

    private Row currentRow() {
        if (rows.isEmpty()) return null;
        if (focusIndex >= 0 && focusIndex < rows.size()) {
            Row r = rows.get(focusIndex);
            if (r.view.getVisibility() == View.VISIBLE) return r;
        }
        for (Row r : rows) if (r.view.getVisibility() == View.VISIBLE) return r;
        return null;
    }

    private void moveFocus(int dir) {
        // A long heading / note (release notes, diagnostics, licence) scrolls
        // page by page first, so the D-pad can read it from top to bottom
        // before moving on to the next item (and before jumping to a button).
        if (scrollFocusedText(dir)) return;
        int n = rows.size();
        if (n == 0) return;
        int cur = focusIndex;
        for (int k = 1; k <= n; k++) {
            int next = cur < 0 ? (dir > 0 ? k - 1 : n - k) : ((cur + dir * k) % n + n) % n;
            Row r = rows.get(next);
            if (r.view.getVisibility() != View.VISIBLE) continue;
            navDir = dir;
            requestRowFocus(next);
            return;
        }
    }

    /**
     * Scrolls inside the focused text block when it continues above/below the
     * visible part of the ScrollView. Returns true when the D-pad press was
     * used for scrolling (focus stays on the block).
     */
    private boolean scrollFocusedText(int dir) {
        if (scroll == null || rows.isEmpty()) return false;
        Row r = currentRow();
        if (r == null || !r.textStep) return false;
        int vh = scroll.getHeight();
        if (vh <= 0) return false;
        int top = r.view.getTop();
        int bottom = top + r.view.getHeight();
        int sy = scroll.getScrollY();
        int page = Math.max(dp(48), vh * 3 / 4);
        if (dir > 0) {
            if (bottom > sy + vh) {
                int ty = Math.min(sy + page, bottom - vh);
                if (ty > sy) {
                    scroll.smoothScrollTo(0, ty);
                    return true;
                }
            }
            return false;
        }
        if (top < sy) {
            int ty = Math.max(sy - page, top);
            if (ty < sy) {
                scroll.smoothScrollTo(0, ty);
                return true;
            }
        }
        return false;
    }

    private void adjustFocus(int dir) {
        Row r = currentRow();
        if (r != null && r.adjust != null) {
            r.adjust.accept(dir);
            refreshAll();
        }
    }

    /** Highlights and focuses a row even when the window is in touch mode. */
    private void requestRowFocus(int index) {
        if (rows.isEmpty()) { focusIndex = -1; return; }
        int idx = Math.max(0, Math.min(rows.size() - 1, index));
        Row chosen = null;
        for (int k = 0; k < rows.size(); k++) {
            Row r = rows.get((idx + k) % rows.size());
            if (r.view.getVisibility() == View.VISIBLE) { chosen = r; break; }
        }
        if (chosen == null) return;
        focusIndex = rows.indexOf(chosen);
        if (!chosen.view.hasFocus()) chosen.view.requestFocus();
        for (Row r : rows) applyRowFocus(r, r == chosen || r.view.hasFocus());
        if (chosen.textStep) scrollTextStepIntoView(chosen.view, navDir >= 0);
        else ensureVisible(chosen.view);
        updateSoftKeys();
    }

    /**
     * Brings a heading / note block into view. A block taller than the screen is
     * aligned to its top when moving down and to its bottom when moving up, so
     * scrollFocusedText() can then walk through the rest a page at a time.
     */
    private void scrollTextStepIntoView(View v, boolean fromTop) {
        if (v == null || scroll == null) return;
        scroll.post(() -> {
            if (v.getParent() == null || scroll == null) return;
            int vh = scroll.getHeight();
            if (vh <= 0) return;
            int top = Math.max(0, v.getTop() - dp(2));
            int bottom = v.getTop() + v.getHeight();
            int cur = scroll.getScrollY();
            int target;
            if (bottom - top <= vh) {
                if (top >= cur && bottom <= cur + vh) return; // already fully visible
                target = top < cur ? top : bottom - vh;
            } else {
                target = fromTop ? top : bottom - vh;
            }
            scroll.smoothScrollTo(0, Math.max(0, target));
        });
    }

    private void ensureVisible(View v) {
        if (v == null) return;
        scroll.post(() -> {
            if (v.getParent() != null) {
                v.requestRectangleOnScreen(new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight()), true);
            }
        });
    }

    private void activateRow(Row row) {
        if (row.textStep) {
            // Headings / notes are reading steps: Center does nothing.
            updateSoftKeys();
            return;
        }
        if (row.confirmArmed) {
            row.confirmArmed = false;
            Runnable action = row.confirmAction;
            row.confirmAction = null;
            row.title.setText(row.baseTitle);
            if (action != null) action.run();
            refreshAll();
            return;
        }
        if (row.field != null) {
            row.field.requestFocus();
            updateSoftKeys();
            return;
        }
        if (row.click != null) row.click.run();
        if (!isFinishing() && !page.equals(WORD_EDIT) && !page.equals(UPDATE) && !page.equals(ABOUT)) {
            // Row actions that stay on the page (toggle/cycle) refresh and keep focus.
            Row r = currentRow();
            if (r != null) applyRowFocus(r, r.view.hasFocus() || r == row);
        }
        updateSoftKeys();
    }

    private void exitEditFocus() {
        View f = getCurrentFocus();
        if (f instanceof EditText) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
        }
        requestRowFocus(focusIndex);
    }

    private void armConfirm(Row row, String confirmTitle, Runnable action) {
        clearOtherConfirm(row);
        row.confirmArmed = true;
        row.confirmAction = action;
        row.title.setText(confirmTitle);
        Toast.makeText(this, "もう一度押すと実行します", Toast.LENGTH_SHORT).show();
        main.removeCallbacks(resetConfirm);
        main.postDelayed(resetConfirm, 4000);
        refreshAll();
    }

    private final Runnable resetConfirm = () -> clearOtherConfirm(null);

    private void clearOtherConfirm(Row keep) {
        for (Row r : rows) {
            if (r != keep && r.confirmArmed) {
                r.confirmArmed = false;
                r.confirmAction = null;
                r.title.setText(r.baseTitle);
            }
        }
    }

    private void openPage(String target) {
        if (!target.equals(page)) stack.push(page);
        pendingFocus = -1;
        show(target);
    }

    private void goBack() {
        pendingFocus = -1;
        if (!stack.isEmpty()) {
            show(stack.pop());
        } else {
            finish();
        }
    }

    private static String normalizePage(String p) {
        if (p == null || p.isEmpty()) return MAIN;
        switch (p) {
            case SHIFT_KEY:
            case TEST:
            case USER_DICT:
            case WORD_EDIT:
            case UPDATE:
            case ABOUT:
            case LICENSE:
            case ASSETS:
                return p;
            default:
                // Includes legacy "aquos" / removed old pages.
                return MAIN;
        }
    }

    // ---- Page switching ----

    private void show(String p) {
        page = normalizePage(p);
        aquosKeyInfo = null;
        testField = null;
        editReadingField = null;
        editSurfaceField = null;
        updateText = null;
        updateNotes = null;
        updateActionRow = null;
        updateSkipRow = null;
        aboutDiag = null;
        assetStatus = null;
        rows.clear();
        refreshers.clear();
        clearOtherConfirm(null);
        main.removeCallbacks(resetConfirm);
        box.removeAllViews();
        scroll.scrollTo(0, 0);
        // Sub-pages also get 12-key jump numbers on their rows (1..9, *, 0, #).
        nextAutoJump = page.equals(MAIN) ? -1 : 0;
        navDir = 1;
        switch (page) {
            case SHIFT_KEY:
                shiftKeyPage();
                break;
            case TEST:
                testPage();
                break;
            case USER_DICT:
                userDictionaryPage();
                break;
            case WORD_EDIT:
                userWordEditPage();
                break;
            case UPDATE:
                updatePage();
                break;
            case ABOUT:
                aboutPage();
                break;
            case LICENSE:
                licensePage();
                break;
            case ASSETS:
                assetsPage();
                break;
            default:
                page = MAIN;
                mainPage();
                break;
        }
        updateTitle();
        refreshAll();
        updateSoftKeys();
        int target = pendingFocus;
        pendingFocus = -1;
        focusIndex = target >= 0 ? Math.min(target, Math.max(0, rows.size() - 1)) : 0;
        requestRowFocus(focusIndex);
        main.post(() -> {
            if (!rows.isEmpty()) requestRowFocus(focusIndex);
        });
        if (page.equals(TEST) && testField != null) {
            main.post(() -> {
                if (testField != null && page.equals(TEST)) {
                    testField.requestFocus();
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(testField, 0);
                    updateSoftKeys();
                }
            });
        }
    }

    private String pageTitle() {
        switch (page) {
            case SHIFT_KEY: return "文字キー（Shift）の割当";
            case TEST: return "試し打ち";
            case USER_DICT: return "ユーザー辞書";
            case WORD_EDIT: return editOldReading.isEmpty() ? "単語を登録" : "単語を編集";
            case UPDATE: return "アップデート確認";
            case ABOUT: return "このアプリについて・診断";
            case LICENSE: return "SudachiDict ライセンス";
            case ASSETS: return "辞書・モデル切替";
            default: return "ケータイ設定";
        }
    }

    private void updateTitle() {
        titleBar.setText(page.equals(MAIN) ? "ケータイ設定" : "◀ " + pageTitle());
    }

    // ---- Styling helpers ----

    private GradientDrawable rowBackground(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(focused ? C_FOCUS : C_BG);
        g.setCornerRadius(0);
        return g;
    }

    private GradientDrawable editBackground(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(focused ? 0xFFF3F7FF : C_BG);
        g.setStroke(Math.max(1, dp(1) / 2), focused ? C_FOCUS : C_DIVIDER);
        g.setCornerRadius(dp(2));
        return g;
    }

    private GradientDrawable badgeBackground(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(focused ? 0xFFFFFFFF : C_BADGE_BG);
        g.setStroke(Math.max(1, dp(1) / 2), focused ? 0xFFFFFFFF : C_BADGE_LINE);
        g.setCornerRadius(dp(2));
        return g;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    private void addHeading(String title) {
        TextView t = text(title, 11, 0xFF374151);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(10), dp(10), dp(10), dp(4));
        box.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addTextStep(t);
    }

    private TextView addNote(String s) {
        TextView t = text(s, 12, C_NOTE);
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        t.setLineSpacing(0, 1.1f);
        box.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addTextStep(t);
        return t;
    }

    /**
     * Registers a heading / note as a D-pad step. The D-pad walks through the
     * page in visual order (text blocks and buttons), so long bodies such as
     * the update release notes can be read from top to bottom instead of the
     * focus skipping straight to the buttons below them.
     */
    private void addTextStep(TextView t) {
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);
        Row row = new Row(t, null, null, null);
        row.textStep = true;
        t.setOnFocusChangeListener((v, focused) -> {
            if (focused) {
                focusIndex = rows.indexOf(row);
                clearOtherConfirm(row);
            }
            applyRowFocus(row, focused);
            if (focused) ensureVisible(v);
            updateSoftKeys();
        });
        rows.add(row);
    }

    private void addRowDivider() {
        View d = new View(this);
        d.setBackgroundColor(C_DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = dp(10);
        lp.rightMargin = dp(10);
        box.addView(d, lp);
    }

    private int valueColor(String v) {
        if ("OFF".equals(v) || "未設定".equals(v) || "なし".equals(v)) return C_ROW_VALUE_OFF;
        return C_ROW_VALUE;
    }

    private void applyRowFocus(Row row, boolean focused) {
        if (row.textStep) {
            row.view.setBackgroundColor(focused ? C_STEP_FOCUS : C_BG);
            return;
        }
        boolean editActive = row.field != null && row.field.hasFocus();
        boolean rowActive = focused && !editActive;
        if (row.field == null) {
            row.view.setBackground(rowBackground(rowActive));
        } else {
            row.view.setBackground(rowBackground(editActive ? false : rowActive));
            row.field.setBackground(editBackground(editActive || rowActive));
        }
        if (row.title != null) row.title.setTextColor(rowActive ? C_FOCUS_TEXT : C_ROW_TEXT);
        if (row.value != null) {
            String v = row.value.getText().toString();
            row.value.setTextColor(rowActive ? C_FOCUS_TEXT : valueColor(v));
        }
        if (row.badge != null) {
            row.badge.setBackground(badgeBackground(rowActive));
            row.badge.setTextColor(rowActive ? C_FOCUS : C_HEADER);
        }
        // Long item names / values scroll left-right while their row is focused (marquee).
        marqueeOnFocus(row.title, rowActive);
        marqueeOnFocus(row.value, rowActive);
    }

    /** Enables the horizontal marquee scroll on a focused single-line TextView. */
    private static void marqueeOnFocus(TextView t, boolean focused) {
        if (t == null) return;
        if (focused) {
            if (t.getEllipsize() != android.text.TextUtils.TruncateAt.MARQUEE) {
                t.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
                t.setMarqueeRepeatLimit(-1);
            }
            t.setSelected(true);
        } else if (t.isSelected()) {
            t.setSelected(false);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
    }

    /** Next free 12-key jump index for a sub-page row, or -1 when the top menu / all 12 are used. */
    private int takeAutoJump() {
        if (nextAutoJump < 0 || nextAutoJump >= JUMP_BADGES.length) return -1;
        return nextAutoJump++;
    }

    private Row newRow(int jump, String titleText, Supplier<String> valueText,
                       Runnable click, IntConsumer adjust) {
        if (jump < 0) jump = takeAutoJump();
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMinimumHeight(dp(42));
        v.setPadding(dp(8), 0, dp(10), 0);
        v.setBackground(rowBackground(false));
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        v.setClickable(true);

        TextView badge = null;
        if (jump >= 0 && jump < JUMP_BADGES.length) {
            badge = text(JUMP_BADGES[jump], 11, C_HEADER);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(badgeBackground(false));
            v.addView(badge, new LinearLayout.LayoutParams(dp(24), dp(20)));
        }

        TextView title = text(titleText, 14, C_ROW_TEXT);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        tlp.leftMargin = badge != null ? dp(8) : dp(2);
        v.addView(title, tlp);

        TextView value = null;
        if (valueText != null) {
            String initial = valueText.get();
            value = text(initial == null ? "" : initial, 13, valueColor(initial == null ? "" : initial));
            value.setSingleLine(true);
            value.setEllipsize(android.text.TextUtils.TruncateAt.END);
            value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            value.setMaxWidth(dp(170));
            value.setPadding(dp(6), 0, dp(2), 0);
            v.addView(value);
        }

        Row row = new Row(v, title, value, badge);
        row.jump = jump;
        row.valueText = valueText;
        row.baseTitle = titleText;
        row.click = click;
        row.adjust = adjust;

        v.setOnClickListener(view -> activateRow(row));
        v.setOnFocusChangeListener((view, focused) -> {
            if (focused) {
                focusIndex = rows.indexOf(row);
                clearOtherConfirm(row);
            }
            applyRowFocus(row, focused);
            if (focused) ensureVisible(view);
            updateSoftKeys();
        });
        rows.add(row);
        box.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addRowDivider();
        return row;
    }

    private EditText makeEdit(String hint, String initial) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setText(initial);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        e.setTextColor(C_ROW_TEXT);
        e.setHintTextColor(C_ROW_VALUE_OFF);
        e.setIncludeFontPadding(false);
        e.setPadding(dp(8), dp(5), dp(8), dp(5));
        e.setBackground(editBackground(false));
        return e;
    }

    private Row addFieldRow(String label, EditText edit) {
        int jump = takeAutoJump();
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMinimumHeight(dp(42));
        v.setPadding(dp(10), dp(4), dp(10), dp(4));
        v.setBackground(rowBackground(false));
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        v.setClickable(true);
        TextView badge = null;
        if (jump >= 0 && jump < JUMP_BADGES.length) {
            badge = text(JUMP_BADGES[jump], 11, C_HEADER);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(badgeBackground(false));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(24), dp(20));
            blp.rightMargin = dp(6);
            v.addView(badge, blp);
        }
        TextView lab = text(label, 14, C_ROW_TEXT);
        lab.setSingleLine(true);
        v.addView(lab, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));
        edit.setFocusable(true);
        edit.setFocusableInTouchMode(true);
        v.addView(edit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Row row = new Row(v, lab, null, badge);
        row.jump = jump;
        row.field = edit;
        v.setOnClickListener(x -> {
            edit.requestFocus();
            updateSoftKeys();
        });
        v.setOnFocusChangeListener((view, focused) -> {
            if (focused) {
                focusIndex = rows.indexOf(row);
                clearOtherConfirm(row);
            }
            applyRowFocus(row, focused);
            if (focused) ensureVisible(view);
            updateSoftKeys();
        });
        edit.setOnFocusChangeListener((x, has) -> {
            edit.setBackground(editBackground(has));
            if (has) {
                for (Row r : rows) applyRowFocus(r, false);
            } else {
                applyRowFocus(row, row.view.hasFocus());
            }
            updateSoftKeys();
        });
        rows.add(row);
        box.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addRowDivider();
        return row;
    }

    private Row actionRow(int jump, String title, String value, Runnable action) {
        Supplier<String> v = () -> value == null ? "" : value;
        return newRow(jump, title, v, action, null);
    }

    private Row twoStepRow(int jump, String title, String confirmTitle, Runnable action) {
        Row row = actionRow(jump, title, "選択", null);
        row.click = () -> {
            if (row.confirmArmed) activateRow(row);
            else armConfirm(row, confirmTitle, action);
        };
        refreshers.add(() -> row.value.setText(row.confirmArmed ? "実行待ち" : "選択"));
        return row;
    }

    private Row booleanChoiceRow(int jump, String title, Supplier<Boolean> get,
                                 Consumer<Boolean> set, String trueText, String falseText) {
        Row row = newRow(jump, title, () -> get.get() ? trueText : falseText, null, null);
        Runnable toggle = () -> {
            set.accept(!get.get());
            refreshAll();
        };
        row.click = toggle;
        row.adjust = d -> toggle.run();
        return row;
    }

    private Row prefToggleRow(int jump, String title, String key, boolean def) {
        return booleanChoiceRow(jump, title,
                () -> Prefs.flag(this, key, def),
                on -> Prefs.keyboard(this).edit().putBoolean(key, on).apply(),
                "ON", "OFF");
    }

    private Row engineToggleRow(int jump, String title, String key) {
        Row row = newRow(jump, title, () -> engine.get(key) ? "ON" : "OFF", null, null);
        Runnable toggle = () -> {
            try {
                engine.save(key, !engine.get(key));
            } catch (IOException e) {
                Toast.makeText(this, "保存できませんでした: " + e.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            refreshAll();
        };
        row.click = toggle;
        row.adjust = d -> toggle.run();
        return row;
    }

    private Row cycleRow(int jump, String title, String[] labels,
                         Supplier<Integer> get, IntConsumer set) {
        Row row = newRow(jump, title, () -> {
            int i = get.get();
            return i >= 0 && i < labels.length ? labels[i] : "";
        }, null, null);
        IntConsumer step = d -> {
            int n = labels.length;
            int cur = Math.max(0, Math.min(n - 1, get.get()));
            int next = ((cur + d) % n + n) % n;
            set.accept(next);
            refreshAll();
        };
        row.click = () -> step.accept(1);
        row.adjust = step;
        return row;
    }

    private void refreshAll() {
        // Re-evaluate every row's value supplier first so toggles / cycles / choices
        // show their current state (e.g. アップデートを自動で確認 ON→OFF), then the
        // explicit per-page refreshers.
        for (Row r : rows) {
            if (r.valueText != null && r.value != null) {
                String v = r.valueText.get();
                r.value.setText(v == null ? "" : v);
            }
        }
        for (Runnable r : refreshers) r.run();
        boolean inEdit = getCurrentFocus() instanceof EditText;
        for (Row r : rows) {
            boolean showFocus = inEdit
                    ? (r.field != null && r.field.hasFocus())
                    : (r.view.hasFocus() || rows.indexOf(r) == focusIndex);
            applyRowFocus(r, showFocus);
        }
        updateSoftKeys();
    }

    // ---- OS softkey bar wiring ----

    private String centerLabel(Row r) {
        if (r == null) return "決定";
        if (r.textStep) return "決定";
        if (r.confirmArmed) return "決定";
        if (r.adjust != null) return "切替";
        if (r.field != null) return "入力";
        return "選択";
    }

    /** Center label while typing in a Settings EditText: what Enter does in the field. */
    private static String editEnterLabel(EditText e) {
        int opts = e.getImeOptions();
        int action = opts & EditorInfo.IME_MASK_ACTION;
        boolean noEnterAction = (opts & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        switch (action) {
            case EditorInfo.IME_ACTION_SEARCH: return "検索";
            case EditorInfo.IME_ACTION_SEND: return "送信";
            case EditorInfo.IME_ACTION_DONE: return "完了";
            case EditorInfo.IME_ACTION_GO: return "移動";
            case EditorInfo.IME_ACTION_NEXT: return "次へ";
            case EditorInfo.IME_ACTION_PREVIOUS: return "前へ";
            default: break;
        }
        boolean multiLine = (e.getInputType() & EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        if (noEnterAction || multiLine) return "改行";
        return "決定";
    }

    /**
     * OS softkey bar. Center rule (user-verified on SG805SH):
     * D-pad selection navigation → native round 決定 ("@SK_AUTO_SELECT");
     * everything else (text editing, no selectable row) → a text label.
     * The center label is never left blank: "" makes the whole bar transparent.
     */
    private void updateSoftKeys() {
        boolean nativeBar = softkeyBar != null && softkeyBar.isNativeSupported();
        if (softBar != null) softBar.setVisibility(nativeBar ? View.GONE : View.VISIBLE);
        if (softRule != null) softRule.setVisibility(nativeBar ? View.GONE : View.VISIBLE);

        View focused = getCurrentFocus();
        boolean inEdit = focused instanceof EditText;
        Row r = inEdit ? null : currentRow();
        String left;
        String center;
        String right = "閉じる";
        boolean leftEnabled = true;
        boolean centerEnabled = true;
        boolean rightEnabled = true;
        boolean nativeCenter = false;
        if (inEdit) {
            // Editing text: the D-pad moves the caret inside the field, not a
            // row highlight, so Center stays a clear text label (改行 / 決定).
            left = "戻る";
            center = editEnterLabel((EditText) focused);
        } else if (rows.isEmpty() || r == null) {
            // No selectable row (e.g. the license text): nothing for the D-pad to move.
            left = "戻る";
            center = "決定";
            centerEnabled = false;
        } else if (page.equals(MAIN)) {
            // 12-key menu: D-pad ↑/↓ moves the row highlight → native round 決定.
            left = "戻る";
            leftEnabled = false; // top screen: left soft is disabled
            center = centerLabel(r);
            nativeCenter = true;
        } else {
            // Sub-page list: D-pad ↑/↓ moves the row highlight → native round 決定.
            left = "戻る";
            center = centerLabel(r);
            nativeCenter = true;
        }
        if (softkeyBar != null) {
            if (nativeCenter) {
                softkeyBar.setButtonsNativeCenter(left, right, leftEnabled, rightEnabled);
            } else {
                softkeyBar.setButtons(left, center, right, leftEnabled, centerEnabled, rightEnabled);
            }
        }
        if (softLeftView != null) {
            softLeftView.setText("左:" + left + (leftEnabled ? "" : "(無効)"));
            softCenterView.setText("中:" + center);
            softRightView.setText("右:" + right);
        }
    }

    // ---- Pages ----

    /** The single top-level ケータイ設定 page: 12-key menu 1..9 * 0 #. */
    private void mainPage() {
        // [1] 入力方式: ケータイ / ポケベル / 通常
        cycleRow(0, "入力方式",
                new String[] {"ケータイ", "ポケベル", "通常"},
                () -> Prefs.aquosKeypad(this),
                i -> Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_KEYPAD, i).apply());

        // [2] 辞書・モデル切替（ZenzLite v2 の標準／高精度／なし）
        Row assets = actionRow(1, "辞書・モデル切替", null, () -> openPage(ASSETS));
        refreshers.add(() -> assets.value.setText(assetSummary()));

        // [3] 候補の行数: 2 / 3 / 4 行
        cycleRow(2, "候補の行数",
                new String[] {"2 行", "3 行", "4 行"},
                () -> Math.max(0, Math.min(2, Prefs.aquosCandidateRows(this) - 2)),
                i -> Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_ROWS, i + 2).apply());

        // [4] 学習機能 ON / OFF
        engineToggleRow(3, "学習機能", "learning");

        // [5] クリア長押し: 連続削除 / 全消去
        booleanChoiceRow(4, "クリア長押し",
                () -> Prefs.aquosClearLongAll(this),
                on -> Prefs.keyboard(this).edit().putBoolean(Prefs.AQUOS_CLEAR_LONG_ALL, on).apply(),
                "全消去", "連続削除");

        // [6] 文字キー（Shift）割当（＋キーコード確認）
        Row shift = actionRow(5, "文字キー（Shift）の割当", null, () -> openPage(SHIFT_KEY));
        refreshers.add(() -> {
            int custom = Prefs.number(this, Prefs.AQUOS_LANG_KEY, 0);
            shift.value.setText(custom == 0 ? "自動" : keyCodeShort(custom));
        });

        // [7] 試し打ち
        actionRow(6, "試し打ち", "入力", () -> openPage(TEST));

        // [8] キーボード管理・有効化 (ACTION_INPUT_METHOD_SETTINGS)
        Row manage = actionRow(7, "キーボード管理・有効化", null, this::openInputMethodSettings);
        refreshers.add(() -> manage.value.setText(keyboardStatusText()));

        // [9] キーボードを切り替え
        actionRow(8, "キーボードを切り替え", "切替", this::showKeyboardPicker);

        // [*] ユーザー辞書
        Row dict = actionRow(9, "ユーザー辞書", null, () -> openPage(USER_DICT));
        refreshers.add(() -> dict.value.setText(userWordCount() + " 語"));

        // [0] アップデート確認
        Row upd = actionRow(10, "アップデート確認", null, () -> openPage(UPDATE));
        refreshers.add(() -> {
            UpdateController.ViewState st = updates.viewState(this);
            upd.value.setText(st.restoredInstall() ? "保留中"
                    : updates.newer(this) ? "新着" : "確認");
        });

        // [#] このアプリについて・診断
        actionRow(11, "このアプリについて・診断", version(), () -> openPage(ABOUT));
    }

    private void openInputMethodSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        } catch (RuntimeException e) {
            Toast.makeText(this, "入力方法の設定画面を開けませんでした", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- [2] 辞書・モデル切替 (v3: SWDICT02 dictionaries + ZenzLite v2 models) ----

    private String assetLabel(String id) {
        AssetCatalog.Profile p = AssetCatalog.byId(id);
        if (p != null) return p.shortLabel();
        String n = AssetCatalog.importedName(id);
        return n != null ? n : id;
    }

    /** Value of the main-page [2] row: dictionary / model short labels. */
    private String assetSummary() {
        return assetLabel(AssetStore.activeDictId(this)) + " / "
                + assetLabel(AssetStore.activeModelId(this));
    }

    private String assetSummaryLine() {
        return "現在: 辞書 " + assetLabel(AssetStore.activeDictId(this))
                + " ／ モデル " + assetLabel(AssetStore.activeModelId(this))
                + "（選択はすぐ反映・次回起動にも引継ぎ）";
    }

    private boolean assetFileReady(String id) {
        if (AssetCatalog.MODEL_NONE_ID.equals(id)) return true;
        AssetCatalog.Profile p = AssetCatalog.byId(id);
        if (p != null) return AssetStore.isAvailable(this, p);
        return AssetStore.resolveDict(this, id) != null
                || AssetStore.resolveModel(this, id) != null;
    }

    private String assetRowValue(String kind, String id) {
        String active = AssetCatalog.KIND_DICT.equals(kind)
                ? AssetStore.activeDictId(this) : AssetStore.activeModelId(this);
        if (id.equals(active)) return "使用中";
        if (AssetCatalog.MODEL_NONE_ID.equals(id)) return "なし";
        return assetFileReady(id) ? "取得済" : "未取得";
    }

    private void setAssetStatus(String s) {
        assetMessage = s == null ? "" : s;
        if (assetStatus != null) assetStatus.setText(assetMessage);
    }

    private void reloadAssetsPage() {
        if (!page.equals(ASSETS)) return;
        pendingFocus = focusIndex;
        show(ASSETS);
    }

    /** 「辞書・モデル切替」 PAGE: same look as the 12-key menu pages. */
    private void assetsPage() {
        String initial = (assetMessage == null || assetMessage.isEmpty())
                ? assetSummaryLine() : assetMessage;
        assetStatus = addNote(initial);
        assetStatus.setTextColor(C_ROW_VALUE);

        addHeading("辞書（SWDICT02）");
        for (AssetCatalog.Profile p : AssetCatalog.ofKind(AssetCatalog.KIND_DICT)) {
            addAssetRow(AssetCatalog.KIND_DICT, p.id, p.labelWithDetail(),
                    () -> onAssetRowClick(p));
        }
        for (java.io.File f : AssetStore.listImported(this, AssetCatalog.KIND_DICT)) {
            final String id = AssetCatalog.importedId(f.getName());
            addAssetRow(AssetCatalog.KIND_DICT, id, f.getName(),
                    () -> onImportedRowClick(AssetCatalog.KIND_DICT, id));
        }
        actionRow(-1, "辞書を端末から読み込み", "選択", () -> pickAssetFile(REQ_IMPORT_DICT));

        addHeading("モデル（ZenzLite v2 文脈補正）");
        for (AssetCatalog.Profile p : AssetCatalog.ofKind(AssetCatalog.KIND_MODEL)) {
            addAssetRow(AssetCatalog.KIND_MODEL, p.id, p.labelWithDetail(),
                    () -> onAssetRowClick(p));
        }
        for (java.io.File f : AssetStore.listImported(this, AssetCatalog.KIND_MODEL)) {
            final String id = AssetCatalog.importedId(f.getName());
            addAssetRow(AssetCatalog.KIND_MODEL, id, f.getName(),
                    () -> onImportedRowClick(AssetCatalog.KIND_MODEL, id));
        }
        actionRow(-1, "モデルを端末から読み込み", "選択", () -> pickAssetFile(REQ_IMPORT_MODEL));

        addNote("「未取得」の行を押すと Hugging Face（辞書: DTT-JP/sweet-ime-lite-assets、モデル: 専用モデルリポジトリ）から取得して SHA-256 を確かめます。オフラインのときは理由を表示します。");

        ArrayList<String[]> deletable = new ArrayList<>();
        for (AssetCatalog.Profile p : AssetCatalog.PROFILES) {
            if (p.isNone() || p.bundled) continue;
            if (assetFileReady(p.id)) deletable.add(new String[] {p.kind, p.id, p.title});
        }
        for (String kind : new String[] {AssetCatalog.KIND_DICT, AssetCatalog.KIND_MODEL}) {
            for (java.io.File f : AssetStore.listImported(this, kind)) {
                deletable.add(new String[] {kind, AssetCatalog.importedId(f.getName()), f.getName()});
            }
        }
        if (!deletable.isEmpty()) {
            addHeading("取得したファイルの削除");
            for (String[] d : deletable) {
                final String kind = d[0];
                final String id = d[1];
                final String title = d[2];
                twoStepRow(-1, "削除: " + title, "削除する", () -> deleteAssetFile(kind, id));
            }
        }
    }

    private void addAssetRow(String kind, String id, String title, Runnable click) {
        Row row = newRow(-1, title, () -> assetRowValue(kind, id), click, null);
        refreshers.add(() -> row.value.setText(assetRowValue(kind, id)));
    }

    private void onAssetRowClick(AssetCatalog.Profile p) {
        if (assetBusy) {
            Toast.makeText(this, "処理中です…しばらくお待ちください", Toast.LENGTH_SHORT).show();
            return;
        }
        if (p.isNone()) {
            applyAssetSelection(AssetStore.activeDictId(this), AssetCatalog.MODEL_NONE_ID);
            return;
        }
        if (!AssetStore.isAvailable(this, p)) {
            downloadAssetProfile(p);
            return;
        }
        String dictId = p.isDict() ? p.id : AssetStore.activeDictId(this);
        String modelId = p.isDict() ? AssetStore.activeModelId(this) : p.id;
        applyAssetSelection(dictId, modelId);
    }

    private void onImportedRowClick(String kind, String id) {
        if (assetBusy) {
            Toast.makeText(this, "処理中です…しばらくお待ちください", Toast.LENGTH_SHORT).show();
            return;
        }
        String dictId = AssetCatalog.KIND_DICT.equals(kind) ? id : AssetStore.activeDictId(this);
        String modelId = AssetCatalog.KIND_DICT.equals(kind) ? AssetStore.activeModelId(this) : id;
        applyAssetSelection(dictId, modelId);
    }

    private void applyAssetSelection(String dictId, String modelId) {
        if (assetBusy) return;
        assetBusy = true;
        setAssetStatus("切替中…しばらくお待ちください");
        new Thread(() -> {
            final String err = AssetStore.applySelection(getApplicationContext(), dictId, modelId);
            main.post(() -> {
                assetBusy = false;
                if (err == null || err.isEmpty()) {
                    assetMessage = "切替ました: 辞書 " + assetLabel(AssetStore.activeDictId(this))
                            + " ／ モデル " + assetLabel(AssetStore.activeModelId(this));
                    Toast.makeText(this, "辞書・モデルを切り替えました", Toast.LENGTH_SHORT).show();
                } else {
                    assetMessage = "切替できませんでした: " + err;
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                }
                if (page.equals(ASSETS)) {
                    reloadAssetsPage();
                } else {
                    refreshAll();
                }
            });
        }, "sweet-assets-switch").start();
    }

    private void downloadAssetProfile(AssetCatalog.Profile p) {
        if (assetBusy) return;
        assetBusy = true;
        setAssetStatus(p.title + " を準備中…");
        new Thread(() -> {
            final android.content.Context app = getApplicationContext();
            String err = AssetStore.ensureBundled(app);
            if (err == null && !AssetStore.isAvailable(app, p)) {
                err = AssetStore.downloadProfile(app, p,
                        (percent, line) -> main.post(() -> setAssetStatus(p.title + ": " + line)));
            }
            final String result = err;
            main.post(() -> {
                assetBusy = false;
                if (result != null) {
                    setAssetStatus("準備できませんでした: " + result);
                    Toast.makeText(this, result, Toast.LENGTH_LONG).show();
                    reloadAssetsPage();
                    return;
                }
                setAssetStatus(p.title + " を準備しました。切り替えます…");
                String dictId = p.isDict() ? p.id : AssetStore.activeDictId(this);
                String modelId = p.isDict() ? AssetStore.activeModelId(this) : p.id;
                applyAssetSelection(dictId, modelId);
            });
        }, "sweet-assets-download").start();
    }

    private void deleteAssetFile(String kind, String id) {
        if (assetBusy) return;
        assetBusy = true;
        setAssetStatus("削除中…");
        new Thread(() -> {
            final String err = AssetStore.deleteOptional(getApplicationContext(), kind, id);
            main.post(() -> {
                assetBusy = false;
                if (err != null && !err.isEmpty()) {
                    setAssetStatus("削除できませんでした: " + err);
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                } else {
                    setAssetStatus("削除しました");
                    Toast.makeText(this, "削除しました", Toast.LENGTH_SHORT).show();
                }
                reloadAssetsPage();
            });
        }, "sweet-assets-delete").start();
    }

    @SuppressWarnings("deprecation")
    private void pickAssetFile(int req) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, req);
        } catch (RuntimeException e) {
            Toast.makeText(this, "ファイル選択画面を開けませんでした", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT_DICT && requestCode != REQ_IMPORT_MODEL) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final String kind = requestCode == REQ_IMPORT_DICT
                ? AssetCatalog.KIND_DICT : AssetCatalog.KIND_MODEL;
        final android.net.Uri uri = data.getData();
        final String display = assetDisplayName(uri);
        if (assetBusy) return;
        assetBusy = true;
        setAssetStatus("読み込み中… " + display);
        new Thread(() -> {
            final AssetStore.ImportResult r = AssetStore.importUri(
                    getApplicationContext(), kind, getContentResolver(), uri, display);
            main.post(() -> {
                assetBusy = false;
                if (r.error != null) {
                    setAssetStatus("読み込めませんでした: " + r.error);
                    Toast.makeText(this, r.error, Toast.LENGTH_LONG).show();
                    reloadAssetsPage();
                    return;
                }
                setAssetStatus("端末から読み込みました。切り替えます…");
                String dictId = AssetCatalog.KIND_DICT.equals(kind)
                        ? r.id : AssetStore.activeDictId(this);
                String modelId = AssetCatalog.KIND_DICT.equals(kind)
                        ? AssetStore.activeModelId(this) : r.id;
                applyAssetSelection(dictId, modelId);
            });
        }, "sweet-assets-import").start();
    }

    private String assetDisplayName(android.net.Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && !n.isEmpty()) return n;
                }
            }
        } catch (RuntimeException ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "imported" : last;
    }

    private void showKeyboardPicker() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (RuntimeException e) {
            Toast.makeText(this, "キーボードの切り替え画面を開けませんでした", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean keyboardEnabled() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            java.util.List<InputMethodInfo> list = imm.getEnabledInputMethodList();
            if (list != null) {
                for (InputMethodInfo info : list) {
                    if (info.getPackageName().equals(getPackageName())) return true;
                }
            }
        }
        return false;
    }

    private boolean keyboardSelected() {
        String current = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return current != null && current.startsWith(getPackageName() + "/");
    }

    private String keyboardStatusText() {
        return keyboardSelected() ? "使用中" : keyboardEnabled() ? "有効" : "未設定";
    }

    private String userDictPath() {
        return new java.io.File(new java.io.File(getFilesDir(), "sweet-ime"), "user_dict.tsv").getAbsolutePath();
    }

    private int userWordCount() {
        String words = Native.userWords(userDictPath());
        if (words == null || words.isEmpty()) return 0;
        int n = 0;
        for (String line : words.split("\n")) {
            if (line.indexOf('\t') > 0) n++;
        }
        return n;
    }

    // [6] 文字キー（Shift）割当＋キーコード確認
    private void shiftKeyPage() {
        aquosKeyInfo = addNote("押したキー: —");
        aquosKeyInfo.setTextColor(C_ROW_VALUE);
        aquosKeyInfo.setTypeface(Typeface.DEFAULT_BOLD);
        if (aquosLastKeyCode != 0) {
            aquosKeyInfo.setText("押したキー: " + keyCodeToString(aquosLastKeyCode)
                    + " (" + aquosLastKeyCode + ")");
        }
        addNote("「文字」キーは Shift（文字の大文字・小文字切替）です。"
                + "F3 (133) / LANGUAGE_SWITCH (204) / SWITCH_CHARSET (95) を自動で文字キーとして扱います。"
                + "機種独自のキーのときは、押したキーのコードを見てから下の行で登録してください。");
        prefToggleRow(-1, "キー確認ログ（押したキーを表示）", Prefs.AQUOS_KEYCODE_LOG, false);
        actionRow(-1, "最後に押したキーを文字キーに登録", null, () -> {
            if (aquosLastKeyCode == 0) {
                Toast.makeText(this, "先に登録したいキーを押してください", Toast.LENGTH_SHORT).show();
                return;
            }
            Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_LANG_KEY, aquosLastKeyCode).apply();
            Toast.makeText(this, keyCodeToString(aquosLastKeyCode) + " を文字キーに登録しました",
                    Toast.LENGTH_SHORT).show();
            refreshAll();
        });
        Row assign = rows.get(rows.size() - 1);
        refreshers.add(() -> {
            int custom = Prefs.number(this, Prefs.AQUOS_LANG_KEY, 0);
            assign.value.setText(custom != 0 && custom == aquosLastKeyCode ? "登録済み" : "登録");
        });
        actionRow(-1, "標準（自動）に戻す", "戻す", () -> {
            Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_LANG_KEY, 0).apply();
            Toast.makeText(this, "文字キーを自動に戻しました", Toast.LENGTH_SHORT).show();
            refreshAll();
        });
        TextView current = addNote("");
        refreshers.add(() -> {
            int custom = Prefs.number(this, Prefs.AQUOS_LANG_KEY, 0);
            current.setText("現在: " + (custom == 0
                    ? "自動（F3 / SWITCH_CHARSET / LANGUAGE_SWITCH）"
                    : keyCodeToString(custom) + " (" + custom + ")"));
        });
        addNote("AQUOSケータイ3の実測キー: メール（左ソフト）=F1(131) / インターネット（右ソフト）=F2(132) / "
                + "文字=F3(133) / カメラ・テレビ=F4(134・OSへ) / 戻る=BACK(4) / 決定=23 / "
                + "外画面点灯=F9(139・OSへ) / 通話=5(OSへ) / 0〜9=7〜16 / *=17 / #=18");
        addNote("カメラ・テレビ（F4）・外画面点灯（F9）・通話（CALL）キーは、このアプリでは受け取らず端末（OS）にそのまま渡します。");
    }

    // [7] 試し打ち
    private void testPage() {
        addNote("下の欄を選んで、キーボードで入力してみてください。"
                + "中央キー（決定）で確定・改行、左ソフト（メール）で欄を出る、右ソフト（インターネット）で閉じます。");
        testField = new EditText(this);
        testField.setHint("ここを選んで入力してください");
        testField.setSingleLine(false);
        testField.setMinLines(3);
        testField.setMaxLines(6);
        testField.setGravity(Gravity.TOP | Gravity.START);
        testField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        testField.setTextColor(C_ROW_TEXT);
        testField.setHintTextColor(C_ROW_VALUE_OFF);
        testField.setPadding(dp(8), dp(6), dp(8), dp(6));
        testField.setBackground(editBackground(false));
        testField.setFocusable(true);
        testField.setFocusableInTouchMode(true);
        testField.setOnFocusChangeListener((v, has) -> {
            testField.setBackground(editBackground(has));
            if (has) {
                for (Row r : rows) applyRowFocus(r, false);
            }
            updateSoftKeys();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96));
        lp.setMargins(dp(10), dp(8), dp(10), dp(8));
        box.addView(testField, lp);
        actionRow(-1, "入力をすべて消す", "実行", () -> {
            if (testField != null) testField.setText("");
        });
        addNote("画面を回転しても入力内容はそのまま残ります。");
    }

    // [*] ユーザー辞書
    private void userDictionaryPage() {
        actionRow(-1, "単語を登録", "追加", () -> openWordEdit("", ""));
        addHeading("登録した単語");
        String words = Native.userWords(userDictPath());
        if (words == null || words.isEmpty()) {
            addNote("登録した単語はありません");
            return;
        }
        int n = 0;
        for (String line : words.split("\n")) {
            String[] f = line.split("\t", 2);
            if (f.length != 2 || f[0].isEmpty()) continue;
            final String reading = f[0];
            final String surface = f[1];
            newRow(-1, surface, () -> reading, () -> openWordEdit(reading, surface), null);
            n++;
        }
        if (n == 0) addNote("登録した単語はありません");
    }

    private void openWordEdit(String reading, String surface) {
        editOldReading = reading;
        editOldSurface = surface;
        editReadingInit = reading;
        editSurfaceInit = surface;
        openPage(WORD_EDIT);
    }

    private void userWordEditPage() {
        String path = userDictPath();
        editReadingField = makeEdit("読み", editReadingInit);
        editSurfaceField = makeEdit("単語", editSurfaceInit);
        addHeading("単語");
        addFieldRow("読み", editReadingField);
        addFieldRow("単語", editSurfaceField);
        addNote("中央キーで入力欄に入り、左ソフト（メール）／戻るキーで欄から出ます。");
        actionRow(-1, "保存", "実行", () -> {
            String r = editReadingField.getText().toString().trim();
            String s = editSurfaceField.getText().toString().trim();
            String error = Native.updateUserWord(path, editOldReading, editOldSurface, r, s, false);
            if (error != null) {
                Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show();
            goBack();
        });
        if (!editOldReading.isEmpty()) {
            twoStepRow(-1, "この単語を削除", "削除する（もう一度）", () -> {
                String error = Native.updateUserWord(path, editOldReading, editOldSurface, "", "", true);
                if (error != null) Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
                goBack();
            });
        }
        actionRow(-1, "キャンセル", "戻る", this::goBack);
    }

    // [0] アップデート確認
    private void updatePage() {
        addHeading("アップデート");
        updateText = addNote("");
        updateText.setTextColor(C_ROW_TEXT);
        updateText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        updateNotes = addNote("");
        updateNotes.setVisibility(View.GONE);
        updateActionRow = actionRow(-1, "アップデートを確認", "実行", null);
        updateSkipRow = actionRow(-1, "このバージョンをスキップ", "実行",
                () -> updates.skipRelease(this));
        Row auto = prefToggleRow(-1, "アップデートを自動で確認", Updater.AUTO_CHECK, true);
        Runnable toggleAuto = () -> {
            boolean on = !Prefs.flag(this, Updater.AUTO_CHECK, true);
            Prefs.keyboard(this).edit().putBoolean(Updater.AUTO_CHECK, on).apply();
            Updater.schedule(this);
            if (on) askNotifications();
            refreshAll();
        };
        auto.click = toggleAuto;
        auto.adjust = d -> toggleAuto.run();
        addNote("今のバージョン: " + Updater.current(this));
        addNote("更新先は SweetIME Lite の GitHub Releases です。"
                + "オフラインや固定版で使うときは自動確認をOFFにできます。");
        // Keep the action row's title/value (更新 / 確認 / 取消) in sync on every refreshAll().
        refreshers.add(this::updateUpdate);
        updateUpdate();
    }

    private void updateUpdate() {
        if (updateText == null && updateActionRow == null && updateSkipRow == null) return;
        String current = Updater.current(this);
        UpdateController.ViewState state = updates.viewState(this);
        boolean newer = updates.newer(this);
        Updater.Release rel = state.release();
        if (updateText != null) {
            updateText.setText(state.updating() ? state.progress()
                    : state.checking() ? "確認しています…"
                    : state.error() != null ? state.error()
                    : newer ? "新しいバージョン " + rel.version + " があります（今は " + current + "）"
                    : rel != null ? "最新版です（" + current + "）"
                    : "今のバージョン: " + current);
            String notes = newer && !state.updating() ? rel.notes : "";
            if (notes == null) notes = "";
            // Release notes are read top to bottom with the D-pad now, so show them in
            // full (the old 800-character cut hid the end of every release note).
            if (notes.length() > 8000) notes = notes.substring(0, 8000) + "…";
            updateNotes.setText(notes);
            updateNotes.setVisibility(notes.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (updateActionRow != null) {
            updateActionRow.baseTitle = state.restoredInstall() ? "保留中の更新を取り消す"
                    : newer ? "ダウンロードして更新" : "アップデートを確認";
            if (!updateActionRow.confirmArmed) updateActionRow.title.setText(updateActionRow.baseTitle);
            boolean canAct = state.restoredInstall() || (!state.checking() && !state.updating());
            updateActionRow.view.setEnabled(canAct);
            updateActionRow.view.setAlpha(canAct ? 1f : 0.5f);
            updateActionRow.click = () -> {
                UpdateController.ViewState st = updates.viewState(this);
                if (st.restoredInstall()) {
                    if (!updates.cancelRestoredInstall(this)) {
                        Toast.makeText(this, "保留中の更新を取り消せませんでした", Toast.LENGTH_SHORT).show();
                    }
                } else if (updates.newer(this)) {
                    startUpdate();
                } else {
                    updates.check(this, false);
                }
            };
            if (updateActionRow.value != null) {
                updateActionRow.value.setText(
                        state.restoredInstall() ? "取消" : updates.newer(this) ? "更新" : "確認");
                applyRowFocus(updateActionRow, updateActionRow.view.hasFocus());
            }
        }
        if (updateSkipRow != null) {
            boolean show = newer && !state.updating() && rel != null
                    && !rel.version.equals(Updater.skipped(this));
            updateSkipRow.view.setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    private void startUpdate() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "更新のインストールには「不明なアプリのインストール」の許可が必要です。"
                    + "設定画面で許可してから、もう一度押してください。", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException ignored) {
                // No such settings screen on this ROM.
            }
            return;
        }
        updates.start(this);
    }

    private boolean handleInstallStatus(Intent intent) {
        UpdateController.InstallResult result = updates.handleInstallStatus(this, intent, this::startActivity);
        if (result == UpdateController.InstallResult.IGNORED) return false;
        setIntent(new Intent(this, SettingsActivity.class));
        if (result == UpdateController.InstallResult.SUCCEEDED) {
            Toast.makeText(this, "更新しました", Toast.LENGTH_SHORT).show();
        }
        if (result != UpdateController.InstallResult.PENDING && !page.equals(UPDATE)) show(UPDATE);
        else updateUpdate();
        return true;
    }

    private void askNotificationsOnce() {
        if (!Updater.autoCheck(this) || Prefs.flag(this, "asked_notifications", false)) return;
        askNotifications();
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Prefs.keyboard(this).edit().putBoolean("asked_notifications", true).apply();
        requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    // [#] このアプリについて・診断
    private void aboutPage() {
        addHeading("このアプリ");
        TextView name = addNote("SweetIME Lite " + version());
        name.setTextColor(C_ROW_TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        addNote("AQUOSケータイ3（805SH/806SH）向けのケータイ入力・変換キーボードです。");
        addHeading("診断");
        aboutDiag = addNote("");
        aboutDiag.setTextColor(C_ROW_TEXT);
        aboutDiag.setTypeface(Typeface.MONOSPACE);
        aboutDiag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        aboutDiag.setLineSpacing(0, 1.05f);
        refreshAboutDiag();
        refreshers.add(this::refreshAboutDiag);
        addHeading("ライセンス");
        addNote("・プログラム: MIT License");
        addNote("・変換辞書: Mozc OSS 辞書（Apache-2.0）と SudachiDict（Apache-2.0）から作成。");
        addNote("・英単語リスト: SCOWL / ESDB（Kevin Atkinson）。");
        addNote("・絵文字の名前: gemoji（GitHub, Inc.）と emoji-data（Cal Henderson）。MIT License。");
        addNote("・AI モデル（同梱 ZenzLite v2）: zenz-v3.1-xsmall（Miwa Keita）CC BY-SA 4.0 を IQ4_XS 量子化・改変。");
        addNote("・本アプリは Sweet IME（MIT License）の AQUOSケータイ3 向け fork です。");
        actionRow(-1, "SudachiDict のライセンス文書", "開く", () -> openPage(LICENSE));
        addHeading("リンク");
        actionRow(-1, "ソースコード（GitHub）", "開く", () -> open("https://github.com/DTT-JP/sweet-ime-lite"));
        actionRow(-1, "最新のリリース", "開く", () -> open("https://github.com/DTT-JP/sweet-ime-lite/releases/latest"));
        actionRow(-1, "不具合報告・機能要望（Issues）", "開く", () -> open("https://github.com/DTT-JP/sweet-ime-lite/issues/new/choose"));
    }

    private void refreshAboutDiag() {
        if (aboutDiag == null) return;
        android.content.SharedPreferences sp = Prefs.keyboard(this);
        String sDiag = softkeyBar != null ? softkeyBar.diagnostic() : "未接続";
        String iDiag = sp.getString(PREF_DIAG_SOFTKEY_IME, "未記録");
        int lastS = lastRecordedKey != 0 ? lastRecordedKey : sp.getInt(PREF_DIAG_LAST, 0);
        int lastI = sp.getInt(PREF_DIAG_LAST_IME, 0);
        Configuration cfg = getResources().getConfiguration();
        StringBuilder sb = new StringBuilder();
        sb.append("バージョン: ").append(version()).append('\n');
        sb.append("パッケージ: ").append(getPackageName()).append('\n');
        sb.append("SoftkeyBar(設定): ").append(sDiag).append('\n');
        sb.append("SoftkeyBar(IME): ").append(iDiag).append('\n');
        sb.append("最終キー(設定): ").append(lastS == 0 ? "未入力"
                : keyCodeToString(lastS) + " (" + lastS + ")").append('\n');
        sb.append("最終キー(IME): ").append(lastI == 0 ? "未入力"
                : keyCodeToString(lastI) + " (" + lastI + ")").append('\n');
        sb.append(ZlDiagnostics.summary()).append('\n');
        sb.append("画面: ").append(cfg.screenWidthDp).append('×').append(cfg.screenHeightDp)
                .append("dp / ").append(cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
                        ? "横向き" : "縦向き");
        aboutDiag.setText(sb.toString());
    }

    private void licensePage() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getAssets().open("licenses/sudachidict.txt"), StandardCharsets.UTF_8))) {
            StringBuilder notice = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) notice.append(line).append('\n');
            TextView body = addNote(notice.toString());
            body.setTextIsSelectable(false);
        } catch (IOException e) {
            addNote("ライセンス文書を開けませんでした");
        }
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private String version() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v != null ? v : "";
        } catch (Exception e) {
            return "";
        }
    }
}
