package io.github.sweetime;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.UnderlineSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** The input method service and its candidate bar. */
public final class SweetIme extends InputMethodService implements KeyboardView.Listener {
    private static final String TAG = "SweetIME";
    private static final int TOOLBAR_BUTTON_DP = 48;
    private static final int SETTINGS_BUTTON_DP = 52;

    private static volatile boolean ready;
    private static volatile boolean loading;

    private final Handler main = new Handler(Looper.getMainLooper());
    private long ctx;
    private Theme theme;
    private LinearLayout inputRoot;
    /** The candidate bar and its buttons, above the keys. */
    private View toolbarRow;
    private KeyboardView keyboard;
    private LinearLayout candidateRow;
    private HorizontalScrollView candidateScroll;
    /** The floating candidate window for a hardware keyboard. */
    private FloatingCandidates hwCandidateRoot;
    private final android.graphics.Rect floatingRect = new android.graphics.Rect();
    private boolean hardwareCandidates;
    /** The IME asked to show its window for the floating list (not the app for the soft keys). */
    private boolean floatingShowRequested;
    private final java.util.HashSet<Integer> consumedKeys = new java.util.HashSet<>();
    // AQUOSケータイ3 physical keypad state (crates/android/src/aquos.rs).
    private long aquos;
    private int aquosLayout = 0;
    private int aquosMode;
    private String aquosPreview = "";
    /** The editor has reported the current direct-mode preview as composing text. */
    private boolean previewSeen;
    private String aquosPending = "";
    private boolean aquosShift;
    private static final long AQUOS_TIMEOUT_MS = 1200;
    private static final int AQ_STAR = 10, AQ_POUND = 11, AQ_RIGHT = 12, AQ_LEFT = 13,
            AQ_CENTER = 14, AQ_CLEAR = 15, AQ_LAYOUT = 16, AQ_MODE = 17,
            AQ_UP = 18, AQ_DOWN = 19, AQ_CLEAR_LONG = 20,
            AQ_SOFT_LEFT = 21, AQ_SOFT_LEFT_LONG = 22, AQ_SOFT_RIGHT = 23;
    private final Runnable aquosTimeout = this::onAquosTimeout;
    // ---- AQUOSケータイ3 compact flip-phone panel (status bar + N-row candidates) ----
    /** Columns of the bottom candidate grid. */
    private static final int AQUOS_COLS = 3;
    /** Max wrapped lines of one candidate chip (long predictions wrap instead of being cut at 4). */
    private static final int AQUOS_CANDIDATE_MAX_LINES = 12;
    /** Left soft key: held at least this long opens the IME quick menu. */
    private static final long AQUOS_SOFT_LONG_MS = 600;
    /** How long the clear key must be held before it starts repeating. */
    private static final long CLEAR_LONG_MS = 650;
    /** Clear long-press repeat interval (continuous delete). */
    private static final long CLEAR_REPEAT_MS = 120;
    /** 12-key character-type menu in physical keypad order (4 rows × 3 columns).
     * Must match aquos.rs MODE_MENU (tested there). */
    private static final String[] AQUOS_MENU_LABELS = {
            "1 あいう", "2 アイウ", "3 ｱｲｳ",
            "4 あ漢", "5 abc", "6 ａｂｃ",
            "7 123", "8 １２３", "9 記号",
            "* ABC", "0 ＡＢＣ", "# 閉じる"
    };
    private static final int[] AQUOS_MENU_KEYS = {
            1, 2, 3, 4, 5, 6, 7, 8, 9, AQ_STAR, 0, AQ_POUND
    };
    /** IME quick menu (left soft key long press). */
    private static final String[] AQUOS_QUICK_LABELS = {
            "入力方式", "ZenzLite v2", "候補の行数", "クリップボード", "設定を開く", "IMEを閉じる"
    };
    private boolean softLeftDown;
    private boolean softLeftLongFired;
    private final Runnable softLeftLong = this::onSoftLeftLong;
    /** Right soft key (インターネット / F2): short = next emoji tab, long = close emoji panel. */
    private boolean softRightDown;
    private boolean softRightLongFired;
    private final Runnable softRightLong = this::onSoftRightLong;
    private boolean clearRepeating;
    private boolean clearAllFired;
    private final Runnable clearRepeatRunner = this::onClearRepeat;
    private LinearLayout aquosStatus;
    private TextView aquosModeBadge;
    private TextView aquosStyleBadge;
    private TextView aquosZlBadge;
    /** Separate ZenzLite live badge: shown only while ZL really refined the current candidates. */
    private TextView aquosZlLiveBadge;
    private TextView aquosShiftBadge;
    private TextView aquosNoteBadge;
    /** Variable-height scroll container for the wrapping candidate rows. */
    private ScrollView aquosScroll;
    /** Flow layout of the candidate list: [startIdx, endIdx) per wrapped row. */
    private final java.util.ArrayList<int[]> aquosFlowRows = new java.util.ArrayList<>();
    private int[] aquosCellRow = new int[0];
    private int[] aquosCellCol = new int[0];
    private final java.util.ArrayList<View> aquosCandidateViews = new java.util.ArrayList<>();
    /** ZenzLite actually refined the current live conversion / candidate list. */
    private boolean zlLive;
    /** True from the moment Native.refine() starts until its result/error arrives (UI thread). */
    private boolean zlRunning;
    private String zlSurface = "";
    /** The preedit text of the last applied snapshot (to tell changed/unchanged). */
    private String lastPreedit = "";
    private LinearLayout aquosGrid;
    /** The compact flip-phone panel (status + candidates + soft-key guide). */
    private LinearLayout aquosPanel;
    /** The 1-line bottom 3-softkey guide bar (fallback only when no OS softkey guide). */
    private LinearLayout aquosSoftBar;
    private View aquosSoftRule;
    private TextView aquosSoftLeft;
    private TextView aquosSoftCenter;
    private TextView aquosSoftRight;
    /** The real system softkey bar controller (Sharp/NextFP NfpSoftkeyGuide). */
    private SoftkeyBar softkeyBar;
    /** Last center-button mode persisted to the IME SoftkeyBar diagnostic. */
    private String lastSoftkeyMode = "";
    private int lastDiagKeyIme;
    /** The board (emoji / clipboard panel) shown as an overlay in the aquos fork. */
    private FrameLayout aquosBoard;
    private int aquosRows = 3;
    private int aquosSel = -1;
    private int aquosPageStart = 0;
    private boolean aquosMenuOpen;
    private int aquosMenuIndex = -1;
    private boolean aquosQuickOpen;
    private int aquosQuickIndex;
    /** True while the input view is finishing/hidden: never touch the OS SoftkeyBar then. */
    private boolean imeReleasing;
    private boolean aquosKeycodeLog;
    private boolean aquosClearLongAll;
    private boolean zlOn = true;
    /** Cached: ZenzLite setting ON and the model is the active reranker. */
    private boolean zlEnabled;
    private boolean clearLongFired;
    private String aquosLastKey = "";
    private ScrollView expandedScroll;
    private CandidateFlow expandedCandidates;
    private ClipboardPanel clipboardPanel;
    private final java.util.ArrayList<String> recentClips = new java.util.ArrayList<>();
    private View expandButton;
    private View clipboardButton;
    private View undoButton;
    private View cloudButton;
    private boolean cloudEnabled;
    private boolean destroyed;
    private final ExecutorService cloudWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService assetWorker = Executors.newSingleThreadExecutor();
    private boolean zenzliteSwitching;
    private Future<?> cloudLookup;
    private long cloudRequestId;
    private UndoTarget undoTarget;
    private TextView panelTitle;
    private View settingsGearButton;
    /** The recent copy beside the settings button. */
    private ClipChip clipChip;
    /** The space after the settings button that centers the clip chip. */
    private FrameLayout clipSlot;
    private boolean optionsReloadedInStartInput;
    private String[] candidateItems = new String[0];
    private Typeface displayFont = Typeface.DEFAULT;
    private boolean candidatesExpanded;
    /** The input view is finishing; candidate UI updates wait for the next start. */
    private boolean hidingInput;
    private boolean clipboardOpen;
    private EmojiPanel emojiPanel;
    private boolean emojiOpen;
    private boolean privateField;
    /** The field is plain text that may contribute Alpha feedback (see feedbackField). */
    private boolean feedbackField;
    /** The current field's input type, shown in the feedback debug menu. */
    private int fieldInputType;
    /** Direct English input (the あ/A key) or a field that wants no conversion. */
    private boolean english;
    /** The globe key's choice for ordinary text fields, kept across fields. */
    private boolean chosenEnglish;
    /** This field wants no conversion (passwords, URLs, numbers). */
    private boolean fieldEnglish;
    private boolean fieldUrl;
    private boolean fieldPassword;
    /** A number, phone, or date field: the keyboard can open on the number pad. */
    private boolean fieldNumeric;
    private boolean composing;
    private int selectedCandidate = -1;
    private int composingLength;
    /** When Space last typed a space (for the double-space period). */
    private long lastSpace;
    /** The editor reported the current composing text (see onUpdateSelection). */
    private boolean compositionSeen;
    /**
     * Recent composing states we showed, as length << 32 | caret: a caret
     * inside the composing text that matches none was moved by the user.
     */
    private final java.util.ArrayDeque<Long> shown = new java.util.ArrayDeque<>();

    @Override
    public void onCreate() {
        super.onCreate();
        theme = Theme.of(this);
        displayFont = ImeFont.selected(this);
        refineThread.start();
        refiner = new Handler(refineThread.getLooper());
        loadEngine();
        loadAquosPrefs();
        aquosLayout = Prefs.aquosKeypad(this);
        aquosMode = Prefs.aquosDefaultMode(this);
        aquos = Native.aquosCreate(aquosLayout, aquosMode);
    }

    /** Re-reads the AQUOS settings; the compact panel is the only input UI on this fork. */
    private void loadAquosPrefs() {
        aquosRows = Prefs.aquosCandidateRows(this);
        aquosKeycodeLog = Prefs.aquosKeycodeLog(this);
        aquosClearLongAll = Prefs.aquosClearLongAll(this);
        try {
            zlOn = !AssetCatalog.MODEL_NONE_ID.equals(AssetStore.activeModelId(this));
        } catch (RuntimeException e) {
            zlOn = true;
        }
        zlEnabled = zlOn && Native.zenzliteActive();
    }

    /** The flip-phone panel (status bar + multi-row candidates) is always used. */
    private boolean aquosUi() {
        return true;
    }

    /**
     * The one golden gate: hardware keys reach InputMethodService BEFORE the
     * foreground Activity. SweetIME may only own keys while an editable text
     * field is the active input target (EditorInfo present, not TYPE_NULL) and
     * its input view is actually shown.
     */
    private boolean isActiveTextTarget() {
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ei == null) return false;
        if ((ei.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_NULL) return false;
        if (!isInputViewShown()) return false;
        return true;
    }

    /** True while one of the IME-owned overlays (menu / quick menu / emoji / clipboard) is open. */
    private boolean aquosOverlayOpen() {
        return aquosMenuOpen || aquosQuickOpen || emojiOpen || clipboardOpen;
    }

    /**
     * True while the IME is actually holding input and must consume Center /
     * D-pad / Back: an overlay is open, or (in an active text target) a
     * pending multi-tap character, a direct-mode preview, engine composing
     * text, or visible candidates exist. Idle keys belong to the app / OS.
     */
    private boolean isAquosHoldingInput() {
        if (aquosOverlayOpen()) return true;
        if (!isActiveTextTarget()) return false;
        if (!aquosPending.isEmpty()) return true;
        if (!aquosPreview.isEmpty()) return true;
        if (composing && ctx != 0) return true;
        if (candidateItems.length > 0 && aquosSel >= 0) return true;
        return false;
    }

    private Theme currentTheme() {
        if (theme == null) theme = Theme.of(this);
        return theme;
    }

    /** Probes the ROM's native OS softkey bar (NfpSoftkeyGuide) for the IME window. */
    private void attachSoftkeyBar() {
        android.app.Dialog dialog = getWindow();
        Window w = dialog != null ? dialog.getWindow() : null;
        softkeyBar = SoftkeyBar.attach(w);
        String diag = softkeyBar.diagnostic();
        lastSoftkeyMode = softkeyBar.mode();
        Log.i(TAG, "SoftkeyBar(IME): " + diag);
        Prefs.keyboard(this).edit().putString(Prefs.DIAG_SOFTKEY_IME, diag).apply();
    }

    /** Runs the zenz model for live conversion off the main thread. */
    private final android.os.HandlerThread refineThread = new android.os.HandlerThread("sweet-ime-zenz");
    private Handler refiner;
    private LiveJob liveJob;
    private LiveJob pendingEnter;
    /** Set by the enter timeout runnable so finishEnter can count a timeout vs a cancel. */
    private boolean enterTimedOut;
    private final Runnable enterTimeout = () -> {
        enterTimedOut = true;
        finishEnter(pendingEnter, null);
    };

    private final class LiveJob implements Runnable {
        final String request;
        final String reading;
        final String left;
        private final java.util.concurrent.atomic.AtomicBoolean started =
                new java.util.concurrent.atomic.AtomicBoolean();
        boolean finished;
        String surface;
        /** Measured Native.refine() latency of this job, in ms. */
        long elapsedMs;

        LiveJob(String request) {
            this.request = request;
            int sep = request.indexOf('\u001f');
            if (sep >= 0) {
                reading = request.substring(0, sep);
                left = request.substring(sep + 1);
            } else {
                reading = request;
                left = "";
            }
        }

        @Override
        public void run() {
            if (!started.compareAndSet(false, true)) return;
            // 稼働表示はモデル実行を始めた時点で出す (以前は完了後の zlLive だけで点灯していた)。
            main.post(() -> setZlRunning(this, true));
            long t0 = android.os.SystemClock.elapsedRealtime();
            String surface = Native.refine(reading, left);
            elapsedMs = android.os.SystemClock.elapsedRealtime() - t0;
            main.post(() -> {
                setZlRunning(this, false);
                onRefined(this, surface);
            });
        }
    }

    /**
     * Turns the ZL稼働 badge on when Native.refine() starts and off when the job ends
     * (done / cancelled / error). Always called on the main thread; a result from a
     * superseded job never clears the indicator of the current one.
     */
    private void setZlRunning(LiveJob job, boolean running) {
        if (job != null && job != liveJob && job != pendingEnter) return;
        if (zlRunning == running) return;
        zlRunning = running;
        if (aquosStatus != null) updateAquosStatus();
    }

    /** Logs the ZL summary under tag SweetIME only when ZlDiagnostics asks (non-spammy). */
    private void logZl(boolean shouldLog) {
        if (shouldLog) Log.i(TAG, ZlDiagnostics.summary());
    }

    private void cancelLive() {
        if (liveJob != null && refiner != null) refiner.removeCallbacks(liveJob);
        // A newer reading replaces the running job: stop the model early.
        if (liveJob != null && liveJob.started.get() && !liveJob.finished) {
            Native.cancelRefine();
            logZl(ZlDiagnostics.record("cancel"));
        }
        liveJob = null;
        pendingEnter = null;
        main.removeCallbacks(enterTimeout);
        setZlRunning(null, false);
    }

    private LiveJob jobFor(String request) {
        if (liveJob == null || !liveJob.request.equals(request)) {
            cancelLive();
            liveJob = new LiveJob(request);
        }
        return liveJob;
    }

    private void requestLive() {
        String request = null;
        if (ctx != 0 && composing && refiner != null) {
            // A pending final n becomes ん on Enter. Warm that reading
            // without replacing the still-incomplete preview.
            request = Native.liveCommitRequest(ctx);
            if (request == null) request = Native.liveRequest(ctx);
        }
        if (request == null) {
            cancelLive();
            // auto_low_load can pause live refinement: count and expose it
            // instead of letting the chosen ZL model look silently dead.
            if (composing && ctx != 0 && Native.liveLowLoadBlocked(ctx)) {
                logZl(ZlDiagnostics.record("low_load_skip"));
            }
        } else if (liveJob == null || !liveJob.request.equals(request)) {
            refiner.postDelayed(jobFor(request), ZlDiagnostics.LIVE_DELAY_MS);
        }
    }

    private void onRefined(LiveJob job, String surface) {
        if (job != liveJob || ctx == 0 || !composing) return;
        job.finished = true;
        job.surface = surface;
        if (job == pendingEnter) {
            finishEnter(job, surface);
        } else if (surface != null && job.request.equals(Native.liveRequest(ctx))) {
            // apply_live now returns a snapshot even when the surface text is
            // unchanged, so the ZL稼働 badge can turn on whenever ZL really ran.
            String snapshot = Native.applyLive(ctx, job.reading, surface);
            boolean changed = false;
            if (snapshot != null) {
                changed = !Native.State.parse(snapshot).preedit.equals(lastPreedit);
                apply(snapshot);
            }
            logZl(ZlDiagnostics.recordDone(job.elapsedMs, changed));
        } else if (surface == null) {
            logZl(ZlDiagnostics.record("cancel"));
        } else {
            logZl(ZlDiagnostics.recordDone(job.elapsedMs, false));
        }
    }

    private boolean deferEnter() {
        if (!composing || refiner == null) return false;
        String request = Native.liveCommitRequest(ctx);
        if (request == null) return false;
        LiveJob job = jobFor(request);
        if (job.finished) {
            if (job.surface == null) return false;
            String snapshot = Native.commitRefinedLive(ctx, job.reading, job.left, job.surface);
            if (snapshot == null) return false;
            apply(snapshot);
            return true;
        }
        pendingEnter = job;
        refiner.removeCallbacks(job);
        refiner.post(job);
        // Adaptive: 900 ms base, padded from the last refine() latency,
        // clamped to [500, 1500] ms for the slow ARMv7 CPU.
        main.postDelayed(enterTimeout, ZlDiagnostics.enterWaitMs());
        return true;
    }

    private void finishEnter(LiveJob job, String surface) {
        boolean timedOut = enterTimedOut;
        enterTimedOut = false;
        if (job == null || job != pendingEnter) return;
        pendingEnter = null;
        main.removeCallbacks(enterTimeout);
        if (ctx == 0 || !composing) return;
        String current = Native.liveCommitRequest(ctx);
        if (current != null && !job.request.equals(current)) return;
        String snapshot = surface != null && current != null
                ? Native.commitRefinedLive(ctx, job.reading, job.left, surface) : null;
        if (surface != null) {
            logZl(ZlDiagnostics.recordDone(job.elapsedMs, snapshot != null));
        } else if (timedOut) {
            logZl(ZlDiagnostics.record("timeout"));
        } else {
            logZl(ZlDiagnostics.record("cancel"));
        }
        if (snapshot == null) snapshot = Native.key(ctx, Native.KEY_ENTER);
        if (snapshot != null) apply(snapshot);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        cancelAquosTimer();
        stopClearRepeat();
        if (aquos != 0) {
            Native.aquosFree(aquos);
            aquos = 0;
        }
        cancelLive();
        cancelCloud();
        cloudWorker.shutdownNow();
        assetWorker.shutdownNow();
        refineThread.quitSafely();
        if (clipboardPanel != null) clipboardPanel.setInputActive(false, effectivePrivate());
        if (clipChip != null) clipChip.setActive(false, effectivePrivate());
        if (emojiPanel != null) emojiPanel.close();
        if (ctx != 0) {
            Native.free(ctx);
            ctx = 0;
        }
        super.onDestroy();
    }

    /** Copies the bundled dictionary and model out of the APK (once per update) and loads them. */
    private void loadEngine() {
        if (ready || loading) return;
        loading = true;
        new Thread(() -> {
            try {
                // v3: bundled defaults go to files/dicts/ (SWDICT02 d7000) and
                // files/models/ (xsmall p192); the saved profile follows.
                String err = AssetStore.ensureBundled(getApplicationContext());
                if (err != null) Log.w(TAG, err);
                AssetStore.Selection sel = AssetStore.currentSelection(getApplicationContext());
                if (sel.dict == null) throw new java.io.IOException("bundled dictionary missing");
                boolean ok = Native.init(sel.dict.getAbsolutePath(), getFilesDir().getAbsolutePath());
                if (ok) {
                    String status = Native.switchAssets(sel.dict.getAbsolutePath(),
                            sel.model == null ? "" : sel.model.getAbsolutePath(),
                            getFilesDir().getAbsolutePath());
                    Log.i(TAG, "assets: " + status);
                }
                Log.i(TAG, "dictionary loaded: " + ok);
                ready = ok;
            } catch (Exception e) {
                Log.e(TAG, "loading the dictionary failed", e);
            } finally {
                loading = false;
            }
        }, "sweet-ime-load").start();
    }

    private boolean effectivePrivate() {
        return privateField || (ctx != 0 && Native.privateMode(ctx));
    }

    private void syncLeftContext() {
        if (ctx == 0) return;
        if (effectivePrivate()) {
            Native.setLeftContext(ctx, "");
            return;
        }
        String before = textBeforeCursor();
        Native.setLeftContext(ctx, before != null ? before : "");
    }

    private boolean engine() {
        if (!ready) {
            if (!loading) loadEngine();
            return false;
        }
        if (ctx == 0) {
            ctx = Native.create();
            if (ctx != 0) {
                Native.setPrivate(ctx, privateField);
                Native.setFeedbackField(ctx, feedbackField, fieldInputType);
                syncLeftContext();
            }
        }
        return ctx != 0;
    }

    @Override
    public View onCreateInputView() {
        theme = Theme.of(this);
        attachSoftkeyBar();
        if (clipboardPanel != null) clipboardPanel.setInputActive(false, effectivePrivate());
        if (emojiPanel != null) emojiPanel.close();
        candidatesExpanded = false;
        clipboardOpen = false;
        emojiOpen = false;
        LinearLayout root = new LinearLayout(this);
        inputRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.background);
        // The key preview draws over the candidate bar.
        root.setClipChildren(false);

        candidateScroll = new HorizontalScrollView(this);
        candidateScroll.setHorizontalScrollBarEnabled(false);
        // The row spans the bar, so the clip chip can center in it.
        candidateScroll.setFillViewport(true);
        candidateRow = new LinearLayout(this);
        candidateRow.setOrientation(LinearLayout.HORIZONTAL);
        candidateScroll.addView(candidateRow);
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.addView(candidateScroll, new LinearLayout.LayoutParams(0, dp(48), 1));
        panelTitle = new TextView(this);
        panelTitle.setTextSize(16);
        panelTitle.setGravity(Gravity.CENTER_VERTICAL);
        panelTitle.setPadding(dp(14), 0, 0, 0);
        toolbar.addView(panelTitle, new LinearLayout.LayoutParams(0, dp(48), 1));
        undoButton = iconButton(() -> Icons.UNDO, "確定を取り消して読みに戻す", this::onUndo);
        toolbar.addView(undoButton, new LinearLayout.LayoutParams(dp(TOOLBAR_BUTTON_DP), dp(48)));
        cloudButton = iconButton(() -> Icons.CLOUD, "Simejiで顔文字を検索", this::requestCloud);
        cloudButton.setVisibility(View.GONE);
        expandButton = iconButton(() -> candidatesExpanded ? Icons.COLLAPSE : Icons.EXPAND,
                "候補を展開", () -> {
                    candidatesExpanded = !candidatesExpanded;
                    if (candidatesExpanded) {
                        if (ctx != 0 && composing && pendingEnter == null) {
                            String snapshot = Native.key(ctx, Native.KEY_EXPAND);
                            if (snapshot != null) {
                                apply(snapshot);
                                return;
                            }
                        }
                        renderExpandedCandidates();
                        expandedScroll.scrollTo(0, 0);
                    }
                    updatePanelVisibility();
                });
        toolbar.addView(expandButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        toolbar.addView(cloudButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        clipboardButton = iconButton(() -> clipboardOpen || emojiOpen ? Icons.BACK : Icons.CLIPBOARD,
                "クリップボード", () -> {
                    if (emojiOpen) {
                        emojiOpen = false;
                        updatePanelVisibility();
                        return;
                    }
                    clipboardOpen = !clipboardOpen;
                    candidatesExpanded = false;
                    updatePanelVisibility();
                    if (clipboardOpen) clipboardPanel.open(theme);
                });
        toolbar.addView(clipboardButton, new LinearLayout.LayoutParams(dp(TOOLBAR_BUTTON_DP), dp(48)));
        root.addView(toolbar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        toolbarRow = toolbar;

        keyboard = new KeyboardView(this, theme);
        keyboard.setListener(this);
        keyboard.setField(fieldUrl, fieldPassword);
        keyboard.setEnglish(english);
        configureKeyboard();
        KeyboardView keys = keyboard;
        FrameLayout board = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                keys.measure(widthSpec, heightSpec);
                // The emoji panel also takes the candidate bar's place, so
                // the keyboard keeps its height.
                int extra = emojiOpen ? dp(48) : 0;
                super.onMeasure(widthSpec,
                        MeasureSpec.makeMeasureSpec(keys.getMeasuredHeight() + extra, MeasureSpec.EXACTLY));
            }
        };
        board.setClipChildren(false);
        board.addView(keyboard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        expandedScroll = new ScrollView(this);
        expandedCandidates = new CandidateFlow(this, dp(5));
        expandedScroll.addView(expandedCandidates);
        board.addView(expandedScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        clipboardPanel = new ClipboardPanel(this, recentClips, new ClipboardPanel.Listener() {
            @Override public void pasteText(String value) {
                onText(value);
                closeClipboard();
            }
            @Override public void pasteCurrent() { pasteSystemClipboard(); }
            @Override public void pasteImage(Uri uri, String mime) { pasteSavedImage(uri, mime); }
        });
        if (clipChip == null) {
            clipChip = new ClipChip(this, new ClipChip.Listener() {
                @Override public void paste(String text) {
                    if (!privateField && !hidingInput && !composing) onText(text);
                }
                @Override public void changed() { refreshIdleToolbar(); }
            });
        }
        board.addView(clipboardPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        emojiPanel = new EmojiPanel(this, new EmojiPanel.Listener() {
            @Override public void onEmoji(String emoji) { onText(emoji); }
            @Override public void onSpace() { SweetIme.this.onKey(Native.KEY_SPACE); }
            @Override public void onBackspace() { SweetIme.this.onKey(Native.KEY_BACKSPACE); }
            @Override public void onClose() {
                emojiOpen = false;
                updatePanelVisibility();
            }
        });
        emojiPanel.setVisibility(View.GONE);
        board.addView(emojiPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(board, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (aquosUi()) {
            // Compact flip-phone look: no touch keyboard, no horizontal strip.
            // A 1-line status bar above the multi-row candidate grid and a
            // 1-line bottom soft-key guide at the bottom of the IME window.
            aquosBoard = board;
            toolbar.setVisibility(View.GONE);
            board.setVisibility(View.GONE);
            buildAquosPanel(root);
        }
        // Keep the keys above the navigation bar (edge to edge since Android 15).
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int inset = bottomInset(insets);
            if (v.getPaddingBottom() != inset) {
                v.setPadding(0, 0, 0, inset);
                // The insets arrive after the first measure of a new input
                // view. After a rotation (portrait, landscape with the keys
                // hidden, portrait) no second pass follows, so the window
                // keeps the height without the padding and the IME's own bar
                // covers the bottom row. Lay out again to resize it. The
                // floating candidates for a hardware keyboard hide the keys
                // and need no extra pass while the window opens and closes.
                if (v.getVisibility() == View.VISIBLE) v.post(v::requestLayout);
            }
            return insets;
        });
        FrameLayout host = new FrameLayout(this);
        host.setClipChildren(false);
        host.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.addView(createHardwareCandidates(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setInputLayout();
        if (!hardwareCandidates) showCandidates(candidateItems, selectedCandidate, false);
        return host;
    }

    /**
     * Space to leave below the keys for the navigation bar. The IME's own
     * bar (back, switch keyboard) is taller than navigationBars() reports;
     * systemBars() covers it. While the app hides the navigation bar, the
     * visible insets drop to 0 but the IME still draws its bar over the
     * bottom row, so its size counts too.
     */
    private static int bottomInset(android.view.WindowInsets insets) {
        if (android.os.Build.VERSION.SDK_INT < 30) return insets.getSystemWindowInsetBottom();
        int bars = android.view.WindowInsets.Type.systemBars()
                | android.view.WindowInsets.Type.tappableElement();
        return Math.max(insets.getInsets(bars).bottom,
                insets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom);
    }

    private View createHardwareCandidates() {
        FloatingCandidates floating = new FloatingCandidates(this);
        // Keep the list above the navigation bar.
        floating.setOnApplyWindowInsetsListener((v, insets) -> {
            floating.setBottomInset(bottomInset(insets));
            return insets;
        });
        hwCandidateRoot = floating;
        showFloatingCandidates();
        return floating;
    }

    /** Shows the current candidates in the floating window, or hides it. */
    private void showFloatingCandidates() {
        if (hwCandidateRoot == null) return;
        hwCandidateRoot.show(candidateItems, selectedCandidate, currentTheme(), displayFont,
                candidateClickListener);
    }

    /** Asks the app where its text is, to place the floating window there. */
    private void requestCursorPosition() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        boolean reported = ic.requestCursorUpdates(
                InputConnection.CURSOR_UPDATE_IMMEDIATE | InputConnection.CURSOR_UPDATE_MONITOR);
        if (!reported && hwCandidateRoot != null) hwCandidateRoot.clearAnchor();
    }

    @Override
    public void onUpdateCursorAnchorInfo(android.view.inputmethod.CursorAnchorInfo info) {
        super.onUpdateCursorAnchorInfo(info);
        if (!hardwareCandidates || hwCandidateRoot == null) return;
        float[] point = null;
        int start = info.getComposingTextStart();
        android.graphics.RectF bounds = start >= 0 ? info.getCharacterBounds(start) : null;
        if (bounds != null) {
            point = new float[] {bounds.left, bounds.top, bounds.left, bounds.bottom};
        } else if (!Float.isNaN(info.getInsertionMarkerHorizontal())) {
            float x = info.getInsertionMarkerHorizontal();
            point = new float[] {x, info.getInsertionMarkerTop(), x, info.getInsertionMarkerBottom()};
        }
        if (point == null) {
            hwCandidateRoot.clearAnchor();
            return;
        }
        // From the editor's coordinates to the screen's.
        info.getMatrix().mapPoints(point);
        hwCandidateRoot.setAnchor(point[0], point[1], point[3]);
    }

    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (aquosUi() && !hardwareCandidates && inputRoot != null) {
            // The compact panel is the whole input view: report the top of the
            // visible panel relative to the window so the app is resized by
            // exactly the panel's height and the active text box stays visible
            // above it (never covered on the 540×960 screen).
            int[] loc = new int[2];
            View visible = (emojiOpen || clipboardOpen) && aquosBoard != null ? aquosBoard : inputRoot;
            visible.getLocationInWindow(loc);
            int top = Math.max(0, loc[1]);
            android.app.Dialog dialog = getWindow();
            if (dialog != null && dialog.getWindow() != null) {
                int decorHeight = dialog.getWindow().getDecorView().getHeight();
                if (decorHeight > 0 && top > decorHeight) top = decorHeight;
            }
            outInsets.contentTopInsets = top;
            outInsets.visibleTopInsets = top;
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_FRAME;
            outInsets.touchableRegion.setEmpty();
            return;
        }
        if (!hardwareCandidates || hwCandidateRoot == null || !hwCandidateRoot.isShown()) return;
        // The floating window covers the screen without resizing the app,
        // and only the list takes touches.
        android.app.Dialog dialog = getWindow();
        if (dialog == null || dialog.getWindow() == null) return;
        View decor = dialog.getWindow().getDecorView();
        int[] window = new int[2];
        int[] view = new int[2];
        decor.getLocationInWindow(window);
        hwCandidateRoot.getLocationInWindow(view);
        outInsets.contentTopInsets = decor.getHeight();
        outInsets.visibleTopInsets = decor.getHeight();
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
        hwCandidateRoot.panelRect(floatingRect);
        floatingRect.offset(view[0] - window[0], view[1] - window[1]);
        outInsets.touchableRegion.set(floatingRect);
    }

    private void setInputLayout() {
        if (inputRoot != null) inputRoot.setVisibility(hardwareCandidates ? View.GONE : View.VISIBLE);
        if (hwCandidateRoot != null) {
            hwCandidateRoot.setVisibility(hardwareCandidates ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        // Never show (or claim isInputViewShown) on non-text screens such as
        // SettingsActivity's 12-key menu, the launcher, menus or dialogs:
        // there SweetIME must not pop up or intercept any hardware key.
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ei == null || (ei.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_NULL) {
            return false;
        }
        // The flip-phone panel always shows while an editable field is focused.
        if (aquosUi()) return true;
        return softKeysShown() || hardwareCandidates;
    }

    @Override
    public boolean onShowInputRequested(int flags, boolean configChange) {
        if (aquosUi()) {
            // Never enter the floating-candidate mode: the compact panel at
            // the bottom is the IME's only view on this fork.
            floatingShowRequested = false;
            hardwareCandidates = false;
            return true;
        }
        // With a hardware keyboard Android keeps the soft keys hidden and
        // refuses the field's request. The app then counts the IME as
        // requested, and a later request from here is dropped as a
        // duplicate. Accept it with nothing shown (no height), so the
        // candidate row can appear as soon as there are candidates.
        if (floatingShowRequested) {
            // This IME's own request for the floating list.
            floatingShowRequested = false;
            return true;
        }
        // Android can deliver the show for this IME's own request twice.
        // Leaving the floating list here would bring up the soft keys and
        // keep the window open after the text is committed.
        if (hardwareCandidates && isInputViewShown()) return true;
        if (!softKeysShown()) return true;
        // The soft keys can show again (the field was tapped after Back, or
        // the hardware keyboard was disconnected): leave the floating list.
        leaveHardwareCandidates();
        return super.onShowInputRequested(flags, configChange);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        // A hardware keyboard was disconnected while the floating list was up.
        if (hardwareCandidates && softKeysShown()) {
            leaveHardwareCandidates();
            updateInputViewShown();
        }
        // Screen rotation: re-layout the compact panel (shorter rows in
        // landscape) and refresh the real OS softkey bar labels.
        if (aquosUi()) {
            attachSoftkeyBar();
            if (aquosPanel != null) renderAquosPanel();
            updateKeys();
        }
    }

    /** Back to the soft keyboard from the floating candidate list. */
    private void leaveHardwareCandidates() {
        if (!hardwareCandidates) return;
        hardwareCandidates = false;
        stopCursorUpdates();
        if (hwCandidateRoot != null) hwCandidateRoot.hidePanel();
        setInputLayout();
    }

    /**
     * Closes the window, for the soft keys next time. Hardware mode lasts
     * until onWindowHidden: onFinishInputView would otherwise treat this as
     * the soft keys closing and commit the text being typed.
     */
    private void closeFloatingWindow() {
        stopCursorUpdates();
        if (hwCandidateRoot != null) hwCandidateRoot.hidePanel();
        requestHideSelf(0);
    }

    /** Stops the app's reports of where its text is. */
    private void stopCursorUpdates() {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.requestCursorUpdates(0);
    }

    @Override
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        super.dump(fd, out, args);
        // Read by android/tests/smoke.sh.
        out.println("  floatingCandidates=" + (hardwareCandidates && hwCandidateRoot != null
                ? hwCandidateRoot.describe() : "off"));
    }

    /** Whether Android shows the soft keys (no hardware keyboard, or set to show them anyway). */
    private boolean softKeysShown() {
        return super.onEvaluateInputViewShown();
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        // The compact panel is tiny: never use the landscape extract editor.
        if (aquosUi()) return false;
        // Tablets and other large screens keep the app visible in landscape,
        // as Gboard and the AOSP keyboard do; only phones use the extract editor.
        if (getResources().getConfiguration().smallestScreenWidthDp >= 600) return false;
        // A field that asks for no extract editor would get a fullscreen
        // window with nothing in it: the app is not resized, and the field
        // stays behind the keys (Discord).
        EditorInfo attr = getCurrentInputEditorInfo();
        if (attr != null && (attr.imeOptions & EditorInfo.IME_FLAG_NO_EXTRACT_UI) != 0) return false;
        // The candidate row for a hardware keyboard, or the empty window
        // before it, must not open the landscape extract editor.
        return !hardwareCandidates && softKeysShown() && super.onEvaluateFullscreenMode();
    }

    @Override
    public void onWindowHidden() {
        super.onWindowHidden();
        imeReleasing = true;
        cancelAquosTimer();
        stopClearRepeat();
        main.removeCallbacks(softLeftLong);
        softLeftDown = false;
        softLeftLongFired = false;
        main.removeCallbacks(softRightLong);
        softRightDown = false;
        softRightLongFired = false;
        aquosQuickOpen = false;
        aquosQuickIndex = 0;
        // Reset the physical-keypad state so nothing stays pending, stale or
        // mapped across windows (a stray key-up must not leak or stick).
        // flushAquosPending commits a pending direct-mode character and calls
        // Native.aquosFlush, which also clears the state machine's menu and
        // Shift, so the native state matches the Java mirrors reset below.
        flushAquosPending();
        consumedKeys.clear();
        if (emojiPanel != null) emojiPanel.close();
        emojiOpen = false;
        clipboardOpen = false;
        updatePanelVisibility();
        // The candidate-only window stays across a change of editor and ends
        // only when the window closes.
        if (hardwareCandidates) stopCursorUpdates();
        hardwareCandidates = false;
        floatingShowRequested = false;
        // A hidden keyboard keeps only the shared, memory-mapped model
        // weights, as an application in the background does on Windows.
        Native.releaseMemory();
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        imeReleasing = false;
        // The window really is shown now; refresh the compact panel and the
        // OS softkey labels (isInputViewShown() is true from here on).
        if (isActiveTextTarget()) {
            renderAquosPanel();
            updateKeys();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Native.releaseMemory();
    }

    private void refreshTheme() {
        Theme t = Theme.of(this);
        theme = t;
        if (inputRoot != null) {
            inputRoot.setBackgroundColor(t.background);
            if (panelTitle != null) panelTitle.setTextColor(t.text);
            if (cloudButton != null) cloudButton.invalidate();
            if (undoButton != null) undoButton.invalidate();
            if (clipboardButton != null) clipboardButton.invalidate();
            if (expandButton != null) expandButton.invalidate();
            refreshCandidateRowTheme(candidateRow);
        }
        if (aquosStatus != null) {
            if (aquosPanel != null) aquosPanel.setBackgroundColor(t.background);
            if (aquosGrid != null) aquosGrid.setBackgroundColor(t.background);
            aquosStatus.setBackgroundColor(t.specialKey);
            if (aquosSoftBar != null) {
                aquosSoftBar.setBackgroundColor(t.specialKey);
                for (TextView k : new TextView[]{aquosSoftLeft, aquosSoftCenter, aquosSoftRight}) {
                    if (k != null) k.setTextColor(t.text);
                }
            }
            for (TextView badge : new TextView[]{aquosModeBadge, aquosStyleBadge, aquosZlBadge, aquosNoteBadge}) {
                if (badge != null) badge.setTextColor(badge == aquosModeBadge ? t.onAccent : t.text);
            }
            if (aquosModeBadge != null) {
                GradientDrawable bb = new GradientDrawable();
                bb.setColor(t.accent);
                bb.setCornerRadius(dp(1));
                aquosModeBadge.setBackground(bb);
            }
            renderAquosPanel();
        }
        if (hardwareCandidates) showFloatingCandidates();
    }

    private void refreshCandidateRowTheme(LinearLayout row) {
        if (row == null) return;
        if (settingsGearButton != null && row.getChildAt(0) == settingsGearButton) {
            settingsGearButton.invalidate();
            return;
        }
        Theme t = currentTheme();
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child instanceof TextView) {
                ((TextView) child).setTextColor(t.text);
                if (selectedCandidate >= 0 && i == selectedCandidate * 2) {
                    child.setBackgroundColor(t.focus);
                }
            } else if (i % 2 == 1) {
                child.setBackgroundColor(t.specialKey);
            }
        }
    }

    private boolean configureKeyboard() {
        Typeface font = ImeFont.selected(this);
        boolean fontChanged = font != displayFont;
        displayFont = font;
        keyboard.setTypeface(font);
        keyboard.configure(theme,
                Prefs.flag(this, Prefs.HAPTIC, true),
                Prefs.flag(this, Prefs.SOUND, false),
                Prefs.flag(this, Prefs.KANA_FLICK, false),
                Prefs.flag(this, Prefs.ENGLISH_FLICK, false),
                Prefs.flag(this, Prefs.NUMBER_ROW, false),
                Prefs.flag(this, Prefs.KEY_SYMBOLS, false),
                Prefs.number(this, Prefs.KANA_FLICK_BRACKETS, 0),
                Prefs.flag(this, Prefs.KEY_PREVIEW, true),
                Prefs.flag(this, Prefs.KEY_BORDERS, true),
                Prefs.keyHeightDp(this),
                Prefs.flickKeyHeightDp(this),
                Prefs.fixedHeight(this) ? Prefs.totalHeightDp(this) : 0,
                Prefs.number(this, Prefs.PUNCTUATION_WIDTH, 1));
        return fontChanged;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    /**
     * Alpha feedback is collected only from plain text fields: not from
     * passwords, addresses, names, URLs, filters or any other variation.
     * Web editors (WEB_EDIT_TEXT, used by browsers such as Firefox) and mail
     * subjects count as plain text.
     */
    private static boolean feedbackField(int inputType) {
        if ((inputType & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return false;
        int variation = inputType & EditorInfo.TYPE_MASK_VARIATION;
        return variation == EditorInfo.TYPE_TEXT_VARIATION_NORMAL
                || variation == EditorInfo.TYPE_TEXT_VARIATION_SHORT_MESSAGE
                || variation == EditorInfo.TYPE_TEXT_VARIATION_LONG_MESSAGE
                || variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_SUBJECT
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT;
    }

    @Override
    public void onStartInput(EditorInfo attr, boolean restarting) {
        super.onStartInput(attr, restarting);
        hidingInput = false;
        consumedKeys.clear();
        cancelAquosTimer();
        stopClearRepeat();
        main.removeCallbacks(softLeftLong);
        softLeftDown = false;
        softLeftLongFired = false;
        main.removeCallbacks(softRightLong);
        softRightDown = false;
        softRightLongFired = false;
        aquosPreview = "";
        previewSeen = false;
        aquosPending = "";
        aquosMenuOpen = false;
        aquosMenuIndex = -1;
        aquosQuickOpen = false;
        aquosQuickIndex = 0;
        aquosShift = false;
        aquosLastKey = "";
        zlLive = false;
        zlSurface = "";
        if (emojiPanel != null) emojiPanel.close();
        emojiOpen = false;
        clipboardOpen = false;
        loadAquosPrefs();
        if (aquos != 0) {
            aquosLayout = Prefs.aquosKeypad(this);
            aquosMode = Prefs.aquosDefaultMode(this);
            Native.aquosConfigure(aquos, aquosLayout, aquosMode);
        }
        cancelLive();
        cancelCloud();
        clearUndo();
        theme = Theme.of(this);
        displayFont = ImeFont.selected(this);
        cloudEnabled = Prefs.flag(this, Prefs.SIMEJI_CLOUD, false)
                || Prefs.flag(this, Prefs.GOOGLE_CLOUD, false);
        if (ctx != 0) {
            Native.reloadOptions(ctx);
            Native.reset(ctx);
            optionsReloadedInStartInput = true;
        }
        composing = false;
        composingLength = 0;
        int inputType = attr != null ? attr.inputType : 0;
        int imeOptions = attr != null ? attr.imeOptions : 0;
        int cls = inputType & EditorInfo.TYPE_MASK_CLASS;
        int variation = inputType & EditorInfo.TYPE_MASK_VARIATION;
        fieldPassword = (cls == EditorInfo.TYPE_CLASS_TEXT
                && (variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD))
                || (cls == EditorInfo.TYPE_CLASS_NUMBER
                    && variation == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD);
        privateField = fieldPassword || (imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
        fieldInputType = inputType;
        feedbackField = !privateField && feedbackField(inputType);
        if (ctx != 0) {
            Native.setPrivate(ctx, privateField);
            Native.setFeedbackField(ctx, feedbackField, fieldInputType);
        }
        boolean priv = effectivePrivate();
        if (clipboardPanel != null) clipboardPanel.setInputActive(false, priv);
        if (clipChip != null) clipChip.setActive(false, priv);
        if (emojiPanel != null) emojiPanel.setPrivateInput(priv);
        clipboardOpen = false;
        emojiOpen = false;
        fieldNumeric = cls == EditorInfo.TYPE_CLASS_NUMBER || cls == EditorInfo.TYPE_CLASS_PHONE
                || cls == EditorInfo.TYPE_CLASS_DATETIME;
        fieldUrl = cls == EditorInfo.TYPE_CLASS_TEXT && variation == EditorInfo.TYPE_TEXT_VARIATION_URI;
        boolean address = fieldUrl || variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS;
        fieldEnglish = cls != EditorInfo.TYPE_CLASS_TEXT || fieldPassword || address;
        english = fieldEnglish || chosenEnglish;
        if (keyboard != null) {
            keyboard.setField(fieldUrl, fieldPassword);
            keyboard.setEnglish(english);
        }
        syncLeftContext();
        showCandidates(new String[0], -1, false);
    }

    @Override
    public void onStartInputView(EditorInfo attr, boolean restarting) {
        super.onStartInputView(attr, restarting);
        imeReleasing = false;
        hidingInput = false;
        loadAquosPrefs();
        attachSoftkeyBar();
        if (aquos != 0) {
            int want = Prefs.aquosKeypad(this);
            int wantMode = Prefs.aquosDefaultMode(this);
            if (want != aquosLayout || wantMode != aquosMode) {
                aquosLayout = want;
                aquosMode = wantMode;
                Native.aquosConfigure(aquos, aquosLayout, aquosMode);
                cancelAquosTimer();
                aquosPreview = "";
                previewSeen = false;
                aquosPending = "";
                aquosMenuOpen = false;
                aquosMenuIndex = -1;
                aquosQuickOpen = false;
                aquosQuickIndex = 0;
                aquosShift = false;
            }
        }
        setInputLayout();
        if (aquosUi()) renderAquosPanel();
        if (hardwareCandidates) {
            // A new editor starts with no candidates. Without soft keys the
            // window stays, so the navigation bar and the app's layout do not
            // change as words are typed and committed.
            showFloatingCandidates();
            if (candidateItems.length == 0 && softKeysShown()) {
                closeFloatingWindow();
            } else {
                requestCursorPosition();
            }
            return;
        }
        cloudEnabled = Prefs.flag(this, Prefs.SIMEJI_CLOUD, false)
                || Prefs.flag(this, Prefs.GOOGLE_CLOUD, false);
        if (ctx != 0) {
            if (optionsReloadedInStartInput) {
                optionsReloadedInStartInput = false;
            } else {
                Native.reloadOptions(ctx);
            }
        }
        boolean priv = effectivePrivate();
        if (emojiPanel != null) emojiPanel.setPrivateInput(priv);
        // Keep the attached view and its navigation-bar insets when changing themes.
        if (keyboard != null) {
            refreshTheme();
            boolean fontChanged = configureKeyboard();
            clipboardPanel.setInputActive(true, priv);
            clipChip.setActive(true, priv);
            refreshIdleToolbar();
            if (fontChanged && candidateItems.length > 0) {
                if (candidatesExpanded) renderExpandedCandidates();
                populateCandidateRow(candidateRow, candidateScroll, candidateItems, selectedCandidate,
                        true, true, -1);
            } else if (candidatesExpanded) {
                renderExpandedCandidates();
            }
            if (clipboardOpen) clipboardPanel.open(theme);
        }
        if (keyboard != null) {
            // From the settings file: the engine starts on the first key.
            keyboard.setPunctuation(Prefs.punctuation(this));
            keyboard.setEnglish(english);
            // A Shift tapped in the previous editor must not carry over.
            if (!restarting) keyboard.clearShift();
            // Apps restart the same editor while it is typed in (one-time
            // codes, search boxes): keep the page the user switched to.
            if (!restarting && fieldNumeric && Prefs.flag(this, Prefs.NUMBER_PAD, true)) {
                keyboard.showNumbers();
            } else if (!restarting) {
                keyboard.showLetters();
            }
        }
        updateKeys();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        imeReleasing = true;
        flushAquosPending();
        if (hardwareCandidates) {
            // The candidate row can close independently of the editor and
            // its composition. onFinishInput handles a change of editor, and
            // onWindowHidden ends the candidate-only mode.
            return;
        }
        hidingInput = true;
        cancelLive();
        cancelCloud();
        clearUndo();
        boolean priv = effectivePrivate();
        if (clipboardPanel != null) clipboardPanel.setInputActive(false, priv);
        if (clipChip != null) clipChip.setActive(false, priv);
        if (emojiPanel != null) emojiPanel.close();
        main.removeCallbacks(softRightLong);
        softRightDown = false;
        softRightLongFired = false;
        clipboardOpen = false;
        emojiOpen = false;
        aquosMenuOpen = false;
        aquosMenuIndex = -1;
        aquosQuickOpen = false;
        aquosQuickIndex = 0;
        candidatesExpanded = false;
        updatePanelVisibility();
        // Hiding the keyboard keeps the text being typed, as it is shown.
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        super.onFinishInputView(finishingInput);
        // Closing the soft keyboard leaves the editor available to hardware
        // keys. Those keys can open the candidates-only view.
        hidingInput = finishingInput;
    }

    @Override
    public void onFinishInput() {
        imeReleasing = true;
        hidingInput = true;
        consumedKeys.clear();
        flushAquosPending();
        stopClearRepeat();
        main.removeCallbacks(softLeftLong);
        softLeftDown = false;
        softLeftLongFired = false;
        main.removeCallbacks(softRightLong);
        softRightDown = false;
        softRightLongFired = false;
        if (emojiPanel != null) emojiPanel.close();
        emojiOpen = false;
        clipboardOpen = false;
        aquosMenuOpen = false;
        aquosMenuIndex = -1;
        aquosQuickOpen = false;
        aquosQuickIndex = 0;
        aquosPreview = "";
        previewSeen = false;
        aquosPending = "";
        updatePanelVisibility();
        cancelLive();
        cancelCloud();
        clearUndo();
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        if (ready) Native.feedbackFlush();
        // Free the model's prompt cache and scratch buffers when input ends;
        // the mmap'd weights stay mapped for the next field.
        Native.releaseMemory();
        super.onFinishInput();
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                candidatesStart, candidatesEnd);
        if (undoTarget != null && (newSelStart != undoTarget.end || newSelEnd != undoTarget.end)
                && commitEnd(getCurrentInputConnection(), undoTarget.text) != undoTarget.end) {
            clearUndo();
        }
        // The editor shows our composing text: from now on, losing it
        // means the app committed it (e.g. on a tap). Updates can be late,
        // so only one matching the current text counts.
        if (composing && candidatesStart >= 0 && candidatesEnd - candidatesStart == composingLength) {
            compositionSeen = true;
        }
        boolean lost = composing && compositionSeen && candidatesStart < 0;
        // A tap inside the composing text: the reading's caret cannot
        // follow it, so the text is kept as it is.
        boolean moved = composing && candidatesStart >= 0 && newSelStart == newSelEnd
                && newSelStart >= candidatesStart && newSelStart <= candidatesEnd
                && !shown.contains(((long) (candidatesEnd - candidatesStart) << 32)
                        | (newSelStart - candidatesStart));
        // The caret left the composing text (a tap elsewhere), or the app
        // finished it: keep the text and start over, or the next key
        // would type the old reading again.
        if (lost || moved || composing && candidatesStart >= 0
                && (newSelStart != newSelEnd || newSelStart < candidatesStart
                || newSelStart > candidatesEnd)) {
            cancelLive();
            cancelCloud();
            if (ctx != 0) Native.reset(ctx);
            cancelAquosTimer();
            if (aquos != 0) Native.aquosFlush(aquos);
            aquosPreview = "";
            previewSeen = false;
            aquosPending = "";
            aquosMenuOpen = false;
            aquosMenuIndex = -1;
            aquosQuickOpen = false;
            aquosQuickIndex = 0;
            aquosShift = false;
            composing = false;
            InputConnection ic = getCurrentInputConnection();
            if (ic != null) ic.finishComposingText();
            showCandidates(new String[0], -1, false);
        }
        // Direct-mode preview (katakana / abc / digits): the editor reports
        // our preview as its composing region. When the app commits it (region
        // cleared) or the caret leaves it, keep the editor's copy and drop our
        // preview and pending character, so the auto-commit timer cannot commit
        // the same character a second time. Late selection updates that predate
        // our preview are ignored until the editor has shown it (previewSeen).
        if (!composing && !aquosPreview.isEmpty()) {
            int plen = aquosPreview.length();
            if (candidatesStart >= 0 && candidatesEnd - candidatesStart == plen) {
                previewSeen = true;
                if (newSelStart != newSelEnd || newSelStart < candidatesStart
                        || newSelStart > candidatesEnd) {
                    dropDirectPreview();
                }
            } else if (previewSeen && candidatesStart < 0) {
                dropDirectPreview();
            }
        }
        updateKeys();
    }

    /** Keeps the editor's already committed preview text and drops our pending copy. */
    private void dropDirectPreview() {
        cancelAquosTimer();
        if (aquos != 0) Native.aquosFlush(aquos);
        aquosPreview = "";
        aquosPending = "";
        previewSeen = false;
        updateAquosStatus();
    }

    private String textBeforeCursor() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return null;
        CharSequence t = ic.getTextBeforeCursor(40, 0);
        return t == null ? null : t.toString();
    }

    @Override
    public void onToggleMode() {
        setJapaneseMode(english);
    }

    private void setJapaneseMode(boolean japanese) {
        if (fieldPassword) return;
        boolean wantEnglish = !japanese;
        if (english == wantEnglish) return;
        cancelCloud();
        clearUndo();
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        english = wantEnglish;
        if (!fieldEnglish) chosenEnglish = english;
        if (keyboard != null) keyboard.setEnglish(english);
        updateKeys();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // GOLDEN GATE: Android delivers hardware keys to InputMethodService
        // BEFORE Activity.dispatchKeyEvent(). Unless an editable text field
        // is the active input target (EditorInfo != null, not TYPE_NULL, IME
        // view shown) or one of our own overlays is open, hand EVERY key
        // (0-9, *, #, F1-F3, DPAD_*, BACK, DEL, ...) straight to the
        // foreground Activity / OS: SettingsActivity's 12-key jump, menus,
        // dialogs and the launcher must never be swallowed by SweetIME.
        if (!isActiveTextTarget() && !aquosOverlayOpen()) {
            return super.onKeyDown(keyCode, event);
        }
        if (event.getRepeatCount() == 0 && keyCode != lastDiagKeyIme) {
            lastDiagKeyIme = keyCode;
            Prefs.keyboard(this).edit().putInt(Prefs.DIAG_LAST_KEY_IME, keyCode).apply();
        }
        if (aquosKeycodeLog) logAquosKey(keyCode, event);
        // Another key pressed while Clear is repeating stops the repeat cleanly.
        if (clearRepeating && keyCode != KeyEvent.KEYCODE_DEL
                && keyCode != KeyEvent.KEYCODE_FORWARD_DEL
                && keyCode != KeyEvent.KEYCODE_BACK && keyCode != KeyEvent.KEYCODE_ESCAPE) {
            stopClearRepeat();
        }
        // Camera / TV / call / end call / volume / power keys belong to the
        // phone itself: the IME must never consume them (pass to Android).
        if (Native.aquosPassThrough(keyCode)) return super.onKeyDown(keyCode, event);
        if (getCurrentInputConnection() == null || getCurrentInputEditorInfo() == null) {
            return super.onKeyDown(keyCode, event);
        }
        if (KeyEvent.isModifierKey(keyCode)
                || keyCode == KeyEvent.KEYCODE_CAPS_LOCK
                || keyCode == KeyEvent.KEYCODE_NUM_LOCK
                || keyCode == KeyEvent.KEYCODE_SCROLL_LOCK
                || keyCode == KeyEvent.KEYCODE_FUNCTION) {
            return super.onKeyDown(keyCode, event);
        }
        if (handleAquosSpecialKey(keyCode, event)) {
            consumedKeys.add(keyCode);
            return true;
        }
        if (handleAquosKey(keyCode, event)) {
            consumedKeys.add(keyCode);
            return true;
        }
        if (handleHardwareModeKey(keyCode, event)) {
            consumedKeys.add(keyCode);
            return true;
        }
        if (english) {
            return super.onKeyDown(keyCode, event);
        }
        // Back while converting cancels the conversion (or the reading) first.
        if (keyCode == KeyEvent.KEYCODE_BACK && composing && ctx != 0
                && !event.isCtrlPressed() && !event.isAltPressed() && !event.isMetaPressed()) {
            String snapshot = Native.key(ctx, Native.KEY_ESCAPE);
            if (snapshot != null) {
                apply(snapshot);
                consumedKeys.add(keyCode);
                return true;
            }
        }
        // Right after committing a reading with letters left in it (とーkん),
        // Backspace edits the reading again, as on the soft keyboard.
        if (keyCode == KeyEvent.KEYCODE_DEL && !composing && undoTarget != null && ctx != 0
                && !event.isCtrlPressed() && !event.isAltPressed() && !event.isMetaPressed()
                && !event.isShiftPressed() && Native.backspaceReopens(ctx) && takeBack(true)) {
            consumedKeys.add(keyCode);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DEL
                && event.isCtrlPressed()
                && !event.isAltPressed()
                && !event.isMetaPressed()
                && !event.isShiftPressed()) {
            if (!composing && undoTarget != null) {
                onUndo();
                consumedKeys.add(keyCode);
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        if (event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed()) {
            return super.onKeyDown(keyCode, event);
        }
        int code = hardwareKeyCode(keyCode, event);
        if (code != 0 && handleHardwareEngineKey(code)) {
            consumedKeys.add(keyCode);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /**
     * Asks to show this IME's own window. `requestShowSelf` is Android 9
     * (API 28)+; on Android 8.1 the equivalent is `showWindow(true)`.
     */
    private void requestShowSelfCompat() {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            requestShowSelf(0);
        } else {
            try {
                showWindow(true);
            } catch (RuntimeException ignored) {
                // Some ROMs refuse while the app holds the input session.
            }
        }
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        // Only keep a long press when the matching ACTION_DOWN was consumed by
        // SweetIME; an idle DPAD_CENTER (or any other key's) long press belongs
        // to the foreground app / OS.
        if (consumedKeys.contains(keyCode)) return true;
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        // Same golden gate as onKeyDown: never consume ACTION_UP unless the
        // matching ACTION_DOWN was ours.
        if (!isActiveTextTarget() && !aquosOverlayOpen()) {
            consumedKeys.remove(keyCode);
            return super.onKeyUp(keyCode, event);
        }
        if (Native.aquosPassThrough(keyCode)) return super.onKeyUp(keyCode, event);
        // Left soft key (メール / F1=131, fallback SOFT_LEFT / MENU): short press
        // opens the 12-key character-type menu (or moves to the previous
        // emoji tab while the emoji picker is open); a long press opened the
        // quick menu or closed the emoji picker.
        if (AquosKeys.isLeftSoft(keyCode) && (aquos != 0 || emojiOpen)) {
            if (consumedKeys.remove(keyCode)) {
                main.removeCallbacks(softLeftLong);
                softLeftDown = false;
                if (!softLeftLongFired) {
                    if (aquosQuickOpen) {
                        closeAquosQuickMenu();
                    } else if (emojiOpen) {
                        if (emojiPanel != null) emojiPanel.prevCategory();
                    } else if (clipboardOpen) {
                        closeClipboard();
                    } else {
                        aquosSend(AQ_SOFT_LEFT);
                    }
                }
                softLeftLongFired = false;
                return true;
            }
        }
        // Right soft key (インターネット / F2=132, fallback SOFT_RIGHT) while
        // the emoji picker is open: short press = next tab, long press = close.
        if (AquosKeys.isRightSoft(keyCode) && emojiOpen) {
            if (consumedKeys.remove(keyCode)) {
                main.removeCallbacks(softRightLong);
                softRightDown = false;
                boolean longFired = softRightLongFired;
                softRightLongFired = false;
                if (!longFired && emojiPanel != null) emojiPanel.nextCategory();
                return true;
            }
        }
        main.removeCallbacks(softRightLong);
        softRightDown = false;
        softRightLongFired = false;
        if (keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL
                || keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            stopClearRepeat();
        }
        clearLongFired = false;
        clearAllFired = false;
        if (consumedKeys.remove(keyCode)) return true;
        return super.onKeyUp(keyCode, event);
    }

    // ---- AQUOSケータイ3 keypad (ケータイ入力 / ポベル入力) ----

    /**
     * Hardware keys that belong to the IME window itself rather than the
     * keypad text state machine: the left soft key (メール / F1=131)
     * opens the 12-key menu (short) / quick menu (long). The 「文字」 key is
     * F3 (133) / SWITCH_CHARSET / LANGUAGE_SWITCH and is Shift only (see
     * {@link #isAquosLangKey}); ZenzLite v2 is never bound to a keypad key.
     * F4 (カメラ・テレビ), F9 (外画面点灯) and CALL (電話) are OS pass-through.
     */
    private boolean handleAquosSpecialKey(int keyCode, KeyEvent event) {
        // Left soft key (メール / F1=131, fallback SOFT_LEFT / MENU): short press
        // -> 12-key character-type menu, long press (~600ms) -> IME quick menu.
        // The decision is made on key-up (or when the long-press timer fires).
        if (AquosKeys.isLeftSoft(keyCode)) {
            if (aquos == 0) return false;
            if (event.getRepeatCount() == 0) {
                main.removeCallbacks(softLeftLong);
                softLeftDown = true;
                softLeftLongFired = false;
                // While the emoji picker is open the long press closes it;
                // quick menu / clipboard keep their own handling.
                if (!aquosQuickOpen && !clipboardOpen) {
                    main.postDelayed(softLeftLong, AQUOS_SOFT_LONG_MS);
                }
            }
            return true;
        }
        return false;
    }

    /** Left soft key long press: close the emoji picker, or open the IME quick menu. */
    private void onSoftLeftLong() {
        if (!softLeftDown) return;
        softLeftLongFired = true;
        if (aquosQuickOpen) {
            renderAquosPanel();
            return;
        }
        if (emojiOpen) {
            closeEmojiPanel();
            return;
        }
        if (clipboardOpen) return;
        if (aquos == 0) return;
        Native.aquosSetComposing(aquos, composing || !aquosPreview.isEmpty());
        String snap = Native.aquosKey(aquos, AQ_SOFT_LEFT_LONG, SystemClock.uptimeMillis());
        if (snap == null) return;
        Native.Aquos o = Native.Aquos.parse(snap);
        if (o.consumed) applyAquos(o);
    }

    /** Right soft key long press while the emoji picker is open: close it. */
    private void onSoftRightLong() {
        if (!softRightDown) return;
        softRightLongFired = true;
        softRightDown = false;
        if (emojiOpen) closeEmojiPanel();
    }

    /** Closes the emoji / symbol picker and restores the compact panel. */
    private void closeEmojiPanel() {
        main.removeCallbacks(softRightLong);
        softRightDown = false;
        softRightLongFired = false;
        emojiOpen = false;
        if (emojiPanel != null) emojiPanel.close();
        updatePanelVisibility();
    }

    private void openAquosQuickMenu() {
        aquosMenuOpen = false;
        aquosMenuIndex = -1;
        aquosQuickOpen = true;
        aquosQuickIndex = 0;
        renderAquosPanel();
    }

    private void closeAquosQuickMenu() {
        aquosQuickOpen = false;
        aquosQuickIndex = 0;
        renderAquosPanel();
    }

    /**
     * Closes the IME on purpose from the keypad: the quick menu's 「IMEを閉じる」
     * entry, or 戻る (BACK / ESCAPE) while there is nothing being composed or
     * cleared. requestHideSelf(0) hides the window; tapping the text field again
     * brings it back.
     */
    private void closeIme() {
        main.removeCallbacks(softLeftLong);
        main.removeCallbacks(softRightLong);
        softLeftDown = false;
        softLeftLongFired = false;
        softRightDown = false;
        softRightLongFired = false;
        stopClearRepeat();
        cancelAquosTimer();
        if (aquosQuickOpen) closeAquosQuickMenu();
        requestHideSelf(0);
    }

    /**
     * The hardware 「文字」 key (Shift): SWITCH_CHARSET (95), LANGUAGE_SWITCH
     * (204), F3 (133, what the AQUOSケータイ3 文字 key sends) or the optional
     * configured code. It is Shift only - never ZenzLite v2.
     */
    private boolean isAquosLangKey(int keyCode) {
        return Native.aquosIsShiftKey(keyCode, Prefs.number(this, Prefs.AQUOS_LANG_KEY, 0));
    }

    /**
     * Routes the 12-key keypad, D-pad, 「文字」(Shift) key, soft keys and
     * clear keys to the ケータイ/ポベル state machine. When a key is not
     * handled, the normal hardware-key path or Android itself sees it.
     */
    private boolean handleAquosKey(int keyCode, KeyEvent event) {
        if (aquos == 0) return false;
        // ---- Emoji / symbol picker and clipboard overlay (D-pad + Center + Back) ----
        if (emojiOpen) return handleAquosEmojiKey(keyCode, event);
        if (clipboardOpen) return handleAquosClipboardKey(keyCode, event);
        // ---- IME quick menu is open (Java-side overlay) ----
        if (aquosQuickOpen) return handleAquosQuickKey(keyCode, event);
        // ---- 12-key character-type menu is open: every key belongs to the menu ----
        if (aquosMenuOpen) {
            int aq = -1;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                aq = AQ_UP;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                aq = AQ_DOWN;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                aq = AQ_LEFT;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                aq = AQ_RIGHT;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                aq = AQ_CENTER;
            } else if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
                aq = keyCode - KeyEvent.KEYCODE_0; // 1..9 jump straight to an entry
            } else if (keyCode == KeyEvent.KEYCODE_STAR) {
                aq = AQ_STAR;
            } else if (keyCode == KeyEvent.KEYCODE_POUND) {
                aq = AQ_POUND;
            } else if (isAquosLangKey(keyCode)) {
                aq = AQ_MODE; // closes the menu and toggles Shift
            } else if (keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL
                    || keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                aq = AQ_CLEAR; // cancel the menu
            } else if (AquosKeys.isRightSoft(keyCode)) {
                aq = AQ_SOFT_RIGHT; // closes the menu
            } else {
                // Some AQUOS keypads report * / # / digits only through the
                // unicode char: use it as a fallback here too.
                int uni = event.getUnicodeChar();
                if (uni == '*') aq = AQ_STAR;
                else if (uni == '#') aq = AQ_POUND;
                else if (uni >= '0' && uni <= '9') aq = uni - '0';
            }
            if (aq < 0) return true; // swallow other keys while the menu is open
            if (event.getRepeatCount() > 0) return true;
            return aquosSend(aq);
        }
        // ---- 「文字」 key: one-shot Shift toggle (⇧) ----
        if (isAquosLangKey(keyCode)) {
            if (event.getRepeatCount() > 0) return true;
            return aquosSend(AQ_MODE);
        }
        // ---- Right soft key (インターネット / F2=132, fallback SOFT_RIGHT):
        //      変換 while composing, emoji/symbol picker while idle.
        //      While the conversion candidate list is open: next candidate
        //      (same highlight the provisional preedit shows; Center commits it). ----
        if (AquosKeys.isRightSoft(keyCode)) {
            if (event.getRepeatCount() > 0) return true;
            if (composing && ctx != 0 && Native.converting(ctx)
                    && candidateItems.length > 1 && aquosSel >= 0) {
                moveAquosSelection(1);
                return true;
            }
            Native.aquosSetComposing(aquos, composing || !aquosPreview.isEmpty());
            return aquosSend(AQ_SOFT_RIGHT);
        }
        // ---- Clear / Back (BACK=4, DEL, ESCAPE): short = delete 1 char;
        //      long = continuous repeat delete (or full clear when the setting is ON).
        //      Idle (nothing pending / composing / preview): 戻る (BACK/ESCAPE) closes
        //      the IME; DEL still belongs to the foreground app / editor. ----
        if (AquosKeys.isClearOrBack(keyCode)) {
            if (!isAquosHoldingInput()) {
                if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    if (event.getRepeatCount() == 0) closeIme();
                    return true;
                }
                return false;
            }
            return handleAquosClearKey(keyCode, event);
        }
        // ---- Center / 決定 (DPAD_CENTER=23, ENTER, NUMPAD_ENTER): decides only
        //      while the IME is holding input (menu/pending/preview/composing/
        //      candidates). Idle Center passes straight through to the app. ----
        if (AquosKeys.isCenter(keyCode)) {
            if (!isAquosHoldingInput()) return false;
            if (event.getRepeatCount() > 0) return true;
            return handleCenterKey();
        }
        if (aquosLayout == 2) return false; // 通常: upstream hardware keys
        // ---- D-pad on the candidate grid (when no kana is pending) ----
        if (aquosPending.isEmpty() && aquosSel >= 0 && candidateItems.length > 0
                && scrollAquosSelectedCell(keyCode)) {
            return true;
        }
        if (aquosPending.isEmpty() && aquosSel >= 0 && candidateItems.length > 1
                && handleAquosGridKey(keyCode)) {
            return true;
        }
        // Idle D-pad (no overlay/pending/preview/composing/candidates) must
        // move focus in the foreground app, never be trapped by the IME.
        boolean dpadKey = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (dpadKey && !isAquosHoldingInput()) return false;
        int aq;
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            aq = keyCode - KeyEvent.KEYCODE_0;
        } else if (keyCode == KeyEvent.KEYCODE_STAR) {
            aq = AQ_STAR;
        } else if (keyCode == KeyEvent.KEYCODE_POUND) {
            aq = AQ_POUND;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            aq = AQ_RIGHT;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            aq = AQ_LEFT;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            aq = AQ_UP;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            aq = AQ_DOWN;
        } else {
            // Keycode quirk fallback: some AQUOS keypads only report the
            // character for * / # / digits through KeyEvent.getUnicodeChar().
            int uni = event.getUnicodeChar();
            if (uni == '*') aq = AQ_STAR;
            else if (uni == '#') aq = AQ_POUND;
            else if (uni >= '0' && uni <= '9') aq = uni - '0';
            else return false;
        }
        if (event.getRepeatCount() > 0) return true;
        if (aq == AQ_STAR) return aquosStarKey();
        if (aq == AQ_POUND) return aquosPoundKey();
        return aquosSend(aq);
    }

    /**
     * `*`: cycles the pending character; when nothing is pending, cycles the
     * last convertible character before the cursor (は → ば → ぱ → は,
     * つ → っ → づ → つ).
     *
     * S-Shoin measured rules (2026-12-25):
     * - ケータイ入力 and no convertible target: 改行 (Enter).
     * - ポケベル入力 and no convertible target: nothing.
     */
    private boolean aquosStarKey() {
        if (aquos == 0) return false;
        Native.aquosSetComposing(aquos, composing || !aquosPreview.isEmpty());
        String snap = Native.aquosKey(aquos, AQ_STAR, SystemClock.uptimeMillis());
        if (snap == null) return false;
        Native.Aquos o = Native.Aquos.parse(snap);
        if (!o.consumed) return false;
        if ("enter".equals(o.action)) {
            // ケータイ入力: idle `*` is 改行, unless a committed character before
            // the cursor can still be variant-cycled (committed-before-cursor).
            if (aquosCycleLastVariant(true, false)) return true;
            applyAquos(o);
            return true;
        }
        if ("noop".equals(o.action)) {
            // ポケベル入力: leading `*` does nothing; after a commit it still
            // cycles a convertible character before the cursor. While a pager
            // first digit is waiting (pending "1…") it is just swallowed.
            if (o.pending.isEmpty()) aquosCycleLastVariant(true, false);
            return true;
        }
        applyAquos(o);
        return true;
    }

    /**
     * `#`: the punctuation loop of the current character type (aquos.rs
     * `punct_cycle`). Continuous taps advance and loop back to the first entry.
     *
     * ケータイ入力:
     * - あ漢 / あいう / アイウ: `、` `。` `？` `！` `・` `　`
     * - ｱｲｳ: `､` `｡` `?` `!` `･` ` ` (half-width, including `?` `!`)
     * - abc / ABC / 123 / 記号: `.` `,` `?` `!` `-` `_` ` ` (half-width)
     * - ａｂｃ / ＡＢＣ / １２３: `．` `，` `？` `！` `－` `＿` `　`
     * ポケベル入力: the same half-width loop in the half-width modes
     * (ｱｲｳ / abc / ABC / 123 / 記号); the full-width modes keep the S-Shoin rule
     * (`#` does nothing). Never changes modes; the state machine decides.
     */
    private boolean aquosPoundKey() {
        if (aquos == 0) return false;
        Native.aquosSetComposing(aquos, composing || !aquosPreview.isEmpty());
        String snap = Native.aquosKey(aquos, AQ_POUND, SystemClock.uptimeMillis());
        if (snap == null) return false;
        Native.Aquos o = Native.Aquos.parse(snap);
        if (!o.consumed) return false;
        applyAquos(o);
        return true;
    }

    /** The last character unit: one code point, or a half-width kana + its combining mark. */
    private static String aquosLastUnit(String text) {
        if (text == null || text.isEmpty()) return "";
        int end = text.length();
        if (end >= 2) {
            char mark = text.charAt(end - 1);
            char base = text.charAt(end - 2);
            if ((mark == '\uff9e' || mark == '\uff9f') && base >= '\uff66' && base <= '\uff9d') {
                return text.substring(end - 2);
            }
        }
        int cp = Character.codePointBefore(text, end);
        return text.substring(end - Character.charCount(cp));
    }

    /**
     * Cycles the variant of the last character before the cursor (or the last
     * character of the engine reading in あ漢 mode). Returns true when a
     * character was changed. `onlyKanaVariant` makes `#` step back only a
     * non-base kana variant (ば → は) and leave the punctuation helper alone.
     */
    private boolean aquosCycleLastVariant(boolean forward, boolean onlyKanaVariant) {
        String unit;
        boolean engineReading = false;
        if (aquosMode == 0 && composing) {
            if (ctx == 0 || Native.converting(ctx)) return false;
            engineReading = true;
            unit = aquosLastUnit(Native.readingKana(ctx));
        } else if (!aquosPreview.isEmpty()) {
            unit = aquosPreview;
        } else {
            InputConnection ic = getCurrentInputConnection();
            CharSequence before = ic == null ? null : ic.getTextBeforeCursor(4, 0);
            unit = aquosLastUnit(before == null ? "" : before.toString());
        }
        if (unit.isEmpty()) return false;
        String result = Native.aquosCycleVariant(unit, forward);
        if (result == null) return false;
        String[] f = result.split("\u001f", 3);
        if (f.length < 3) return false;
        int index;
        try {
            index = Integer.parseInt(f[0]);
        } catch (NumberFormatException e) {
            return false;
        }
        String kind = f[1];
        String next = f[2];
        if (next.isEmpty() || next.equals(unit)) return false;
        if (onlyKanaVariant && (!"kana".equals(kind) || index == 0)) return false;
        if (engineReading) {
            // Re-feed the engine reading cleanly: Backspace removes the last
            // kana of the reading and the new spelling is fed in (ば → ぱ → は).
            cancelCloud();
            finishEnter(pendingEnter, null);
            clearUndo();
            String back = Native.key(ctx, Native.KEY_BACKSPACE);
            if (back != null) apply(back);
            if (!composing) syncLeftContext();
            feedKanaText(next);
        } else if (!aquosPreview.isEmpty()) {
            InputConnection ic = getCurrentInputConnection();
            if (ic == null) return false;
            ic.setComposingText(next, 1);
            aquosPreview = next;
            previewSeen = false;
            updateKeys();
        } else {
            InputConnection ic = getCurrentInputConnection();
            if (ic == null) return false;
            ic.beginBatchEdit();
            ic.deleteSurroundingText(unit.length(), 0);
            ic.commitText(next, 1);
            ic.endBatchEdit();
            updateKeys();
        }
        return true;
    }

    /** Feeds every code point of `text` to the engine reading. */
    private void feedKanaText(String text) {
        if (ctx == 0) return;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String s = Native.key(ctx, cp);
            if (s != null) apply(s);
            i += Character.charCount(cp);
        }
    }

    /**
     * Keys while the emoji / symbol picker is open: D-pad moves the cursor,
     * Center inserts, Left soft = previous tab (short) / close (long),
     * Right soft = next tab (short) / close (long), Back closes immediately.
     */
    private boolean handleAquosEmojiKey(int keyCode, KeyEvent event) {
        if (event.getRepeatCount() > 0) return true;
        if (AquosKeys.isClearOrBack(keyCode)) {
            closeEmojiPanel();
            return true;
        }
        if (AquosKeys.isLeftSoft(keyCode)) {
            // Short = previous tab (handled on key-up in onKeyUp), long = close
            // (softLeftLong timer). Normally this key-down was already taken
            // by handleAquosSpecialKey, which schedules the same timer.
            if (event.getRepeatCount() == 0) {
                main.removeCallbacks(softLeftLong);
                softLeftDown = true;
                softLeftLongFired = false;
                main.postDelayed(softLeftLong, AQUOS_SOFT_LONG_MS);
            }
            return true;
        }
        if (AquosKeys.isRightSoft(keyCode)) {
            // Short = next tab (handled on key-up), long = close.
            if (event.getRepeatCount() == 0) {
                main.removeCallbacks(softRightLong);
                softRightDown = true;
                softRightLongFired = false;
                main.postDelayed(softRightLong, AQUOS_SOFT_LONG_MS);
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (emojiPanel != null) emojiPanel.moveCursor(0, -1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (emojiPanel != null) emojiPanel.moveCursor(0, 1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (emojiPanel != null) emojiPanel.moveCursor(-1, 0);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (emojiPanel != null) emojiPanel.moveCursor(1, 0);
            return true;
        }
        if (AquosKeys.isCenter(keyCode)) {
            if (emojiPanel != null) emojiPanel.activate();
            return true;
        }
        return true; // swallow everything else while the picker is open
    }

    /** Keys while the clipboard panel is open (D-pad + Center + Back/soft close). */
    private boolean handleAquosClipboardKey(int keyCode, KeyEvent event) {
        if (event.getRepeatCount() > 0) return true;
        if (AquosKeys.isClearOrBack(keyCode) || AquosKeys.isRightSoft(keyCode)
                || AquosKeys.isLeftSoft(keyCode)) {
            closeClipboard();
            return true;
        }
        if (clipboardPanel != null && clipboardPanel.handleKey(keyCode)) return true;
        return true;
    }

    /** Sends one key to the state machine; true when our keypad consumed it. */
    private boolean aquosSend(int aq) {
        if (aquos == 0) return false;
        Native.aquosSetComposing(aquos, composing || !aquosPreview.isEmpty());
        String snap = Native.aquosKey(aquos, aq, SystemClock.uptimeMillis());
        if (snap == null) return false;
        Native.Aquos o = Native.Aquos.parse(snap);
        if (!o.consumed) return false;
        applyAquos(o);
        return true;
    }

    // ---- IME quick menu (left soft key long press) ----

    private boolean handleAquosQuickKey(int keyCode, KeyEvent event) {
        if (event.getRepeatCount() > 0) return true;
        int n = AQUOS_QUICK_LABELS.length;
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            aquosQuickIndex = (aquosQuickIndex + n - 1) % n;
            renderAquosPanel();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            aquosQuickIndex = (aquosQuickIndex + 1) % n;
            renderAquosPanel();
            return true;
        }
        if (AquosKeys.isCenter(keyCode)) {
            aquosQuickActivate(aquosQuickIndex);
            return true;
        }
        if (keyCode >= KeyEvent.KEYCODE_1
                && keyCode <= KeyEvent.KEYCODE_1 + AQUOS_QUICK_LABELS.length - 1) {
            aquosQuickActivate(keyCode - KeyEvent.KEYCODE_1);
            return true;
        }
        if (AquosKeys.isClearOrBack(keyCode) || AquosKeys.isRightSoft(keyCode)
                || AquosKeys.isLeftSoft(keyCode)) {
            closeAquosQuickMenu();
            return true;
        }
        return true; // swallow everything while the quick menu is open
    }

    private void aquosQuickActivate(int index) {
        switch (index) {
            case 0: {
                int v = (Prefs.aquosKeypad(this) + 1) % 3;
                Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_KEYPAD, v).apply();
                aquosLayout = v;
                if (aquos != 0) Native.aquosConfigure(aquos, aquosLayout, aquosMode);
                Toast.makeText(this, "入力方式: " + Prefs.aquosKeypadLabel(v), Toast.LENGTH_SHORT).show();
                renderAquosPanel();
                break;
            }
            case 1:
                toggleZenzlite();
                renderAquosPanel();
                break;
            case 2: {
                int r = Prefs.aquosCandidateRows(this);
                r = r >= 4 ? 2 : r + 1;
                Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_ROWS, r).apply();
                aquosRows = r;
                Toast.makeText(this, "候補の行数: " + r + " 行", Toast.LENGTH_SHORT).show();
                renderAquosPanel();
                break;
            }
            case 3: {
                aquosQuickOpen = false;
                aquosQuickIndex = 0;
                openAquosClipboard();
                break;
            }
            case 4: {
                closeAquosQuickMenu();
                Intent intent = new Intent(this, SettingsActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                break;
            }
            default: {
                // 6 IMEを閉じる: close the keyboard without deleting any text.
                closeIme();
                break;
            }
        }
    }

    /** Opens the clipboard panel in the compact panel area (D-pad + Center + Back). */
    private void openAquosClipboard() {
        aquosMenuOpen = false;
        aquosMenuIndex = -1;
        emojiOpen = false;
        clipboardOpen = true;
        updatePanelVisibility();
        if (clipboardPanel != null) clipboardPanel.open(currentTheme());
    }

    /** Commits the candidate highlighted in the bottom grid (center / Enter). */
    private boolean commitAquosCandidate() {
        if (ctx == 0 || candidateItems.length == 0) return false;
        int idx = aquosSel >= 0 && aquosSel < candidateItems.length ? aquosSel : selectedCandidate;
        if (idx < 0) return false;
        cancelCloud();
        finishEnter(pendingEnter, null);
        clearUndo();
        apply(Native.select(ctx, idx));
        return true;
    }

    /**
     * Center / 決定 (DPAD_CENTER=23, ENTER, NUMPAD_ENTER): decides ONLY while
     * the IME is holding input (the caller checked isAquosHoldingInput()).
     * Order:
     * 1. finalize a pending ケータイ/ポケベル character (direct mode commits it);
     * 2. あ漢 composing/converting: commit the highlighted candidate or the reading;
     * 3. direct-mode preview (あいう/アイウ/abc/123...): commit the preview;
     * 4. candidate grid selection;
     * 5. otherwise return false: the key belongs to the foreground app / OS
     *    (never call performEditorAction / sendDownUpKeyEvents(ENTER) idle).
     */
    private boolean handleCenterKey() {
        // 1) Pending multi-tap / pager character.
        if (aquosLayout != 2 && aquosSend(AQ_CENTER)) {
            if (aquosMode != 0) return true; // direct mode: pending text was committed
            // あ漢: take_pending() leaves the kana in the engine reading and only
            // fixes the pending slot; continue to 確定 below.
        }
        // 2) あ漢 composing / converting.
        if (composing && ctx != 0) {
            if (commitAquosCandidate()) return true;
            finishEnter(pendingEnter, null);
            cancelCloud();
            clearUndo();
            String s = Native.key(ctx, Native.KEY_ENTER);
            if (s != null) {
                apply(s);
                return true;
            }
        }
        // 3) Direct-mode preview.
        if (!aquosPreview.isEmpty()) {
            commitDirect(aquosPreview);
            updateKeys();
            return true;
        }
        // 4) Highlighted candidate safety.
        if (aquosSel >= 0 && candidateItems.length > 0 && commitAquosCandidate()) return true;
        // Nothing of ours to decide: pass the key to the app / OS.
        return false;
    }

    /**
     * A candidate chip taller than the visible candidate area (a very long
     * prediction that wraps past the row clamp) is read by scrolling it up/down
     * with the D-pad before the selection moves on.
     */
    private boolean scrollAquosSelectedCell(int keyCode) {
        if (aquosScroll == null) return false;
        if (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return false;
        if (aquosSel < 0 || aquosSel >= aquosCandidateViews.size()) return false;
        View cell = aquosCandidateViews.get(aquosSel);
        if (cell == null) return false;
        int vh = aquosScroll.getHeight();
        if (vh <= 0) return false;
        int top = 0;
        View v = cell;
        while (v != null && v != aquosGrid) {
            top += v.getTop();
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        int bottom = top + cell.getHeight();
        if (bottom - top <= vh) return false; // chip fits: normal grid navigation
        int sy = aquosScroll.getScrollY();
        int page = Math.max(dp(24), vh * 3 / 4);
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (bottom > sy + vh) {
                int ty = Math.min(sy + page, bottom - vh);
                if (ty > sy) {
                    aquosScroll.smoothScrollTo(0, ty);
                    return true;
                }
            }
            return false;
        }
        if (top < sy) {
            int ty = Math.max(sy - page, top);
            if (ty < sy) {
                aquosScroll.smoothScrollTo(0, ty);
                return true;
            }
        }
        return false;
    }

    /**
     * D-pad navigation over the variable-width wrapping candidate rows.
     * Uses the real flow layout (row/column per candidate) so LEFT/RIGHT move
     * visually along each wrapped row and UP/DOWN jump to the same column of
     * the adjacent row (clamped to its last chip).
     */
    private boolean handleAquosGridKey(int keyCode) {
        int n = candidateItems.length;
        if (n <= 1 || aquosSel < 0 || aquosSel >= n) return false;
        if (aquosCellRow.length != n || aquosFlowRows.isEmpty()) return false;
        int cur = aquosSel;
        int r = aquosCellRow[cur];
        int c = aquosCellCol[cur];
        int next = cur;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                next = (cur + 1) % n;
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                next = (cur + n - 1) % n;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                int nr = r + 1;
                if (nr < aquosFlowRows.size()) {
                    int s = aquosFlowRows.get(nr)[0], e = aquosFlowRows.get(nr)[1];
                    next = s + Math.min(c, e - s - 1);
                }
                break;
            }
            case KeyEvent.KEYCODE_DPAD_UP: {
                int pr = r - 1;
                if (pr >= 0) {
                    int s = aquosFlowRows.get(pr)[0], e = aquosFlowRows.get(pr)[1];
                    next = s + Math.min(c, e - s - 1);
                }
                break;
            }
            default:
                return false;
        }
        if (next != cur) {
            aquosSel = next;
            selectedCandidate = next;
            showProvisionalCandidate();
            renderAquosPanel();
        }
        return true;
    }

    /** Moves the candidate highlight by delta (wrapping) and previews it above. */
    private void moveAquosSelection(int delta) {
        int n = candidateItems.length;
        if (n <= 0) return;
        int cur = aquosSel < 0 ? 0 : aquosSel;
        int next = ((cur + delta) % n + n) % n;
        aquosSel = next;
        selectedCandidate = next;
        showProvisionalCandidate();
        renderAquosPanel();
    }

    /**
     * Provisional display while browsing candidates: the editor's composing
     * text shows the currently highlighted candidate (composing underline + focus),
     * not the engine's fixed top-1 surface. commitAquosCandidate() commits this
     * same selected item; BACK/clear restores the engine reading via apply().
     */
    private void showProvisionalCandidate() {
        if (!composing || ctx == 0 || aquosSel < 0 || aquosSel >= candidateItems.length) return;
        String text = candidateItems[aquosSel];
        if (text == null || text.isEmpty()) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        Theme t = currentTheme();
        SpannableString styled = new SpannableString(text);
        styled.setSpan(new UnderlineSpan(), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        styled.setSpan(new BackgroundColorSpan(t.focus), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!ic.setComposingText(styled, 1)) return;
        int len = text.length();
        // Remember our own composing state so onUpdateSelection does not take
        // the selection preview for a user caret jump and drop the preview.
        shown.addLast(((long) len << 32) | len);
        while (shown.size() > 32) shown.removeFirst();
        composingLength = len;
    }

    // ---- Clear / Back: short = delete 1 char; long = continuous repeat delete ----

    private boolean isClearLongTrigger(KeyEvent event) {
        if (event.getRepeatCount() == 0) return false;
        return event.isLongPress() || SystemClock.uptimeMillis() - event.getDownTime() >= CLEAR_LONG_MS;
    }

    private boolean handleAquosClearKey(int keyCode, KeyEvent event) {
        if (clearRepeating) return true;
        if (isClearLongTrigger(event)) {
            if (aquosClearLongAll) {
                return handleAquosClearAll();
            }
            // Continuous repeat delete: delete one character now, then every
            // CLEAR_REPEAT_MS while the key is held.
            clearRepeating = true;
            if (!clearStep()) {
                clearRepeating = false;
            } else {
                main.removeCallbacks(clearRepeatRunner);
                main.postDelayed(clearRepeatRunner, CLEAR_REPEAT_MS);
            }
            return true;
        }
        if (event.getRepeatCount() > 0) return true; // swallow repeats before the long threshold
        boolean handled = clearStep();
        if (handled) return true;
        // Nothing of ours to delete: Back lets Android close the keyboard,
        // DEL passes to Android.
        return false;
    }

    private void onClearRepeat() {
        if (!clearRepeating) return;
        if (clearStep()) {
            main.postDelayed(clearRepeatRunner, CLEAR_REPEAT_MS);
        } else {
            clearRepeating = false;
        }
    }

    private void stopClearRepeat() {
        clearRepeating = false;
        clearLongFired = false;
        clearAllFired = false;
        if (main != null) main.removeCallbacks(clearRepeatRunner);
    }

    /** Deletes one character: pending keypad char → preview → engine reading → editor text. */
    private boolean clearStep() {
        cancelAquosTimer();
        // 1. Pending keypad character (Cancel / Drop).
        if (aquos != 0) {
            String snap = Native.aquosKey(aquos, AQ_CLEAR, SystemClock.uptimeMillis());
            if (snap != null) {
                Native.Aquos o = Native.Aquos.parse(snap);
                if (o.consumed) {
                    applyAquos(o);
                    return true;
                }
            }
        }
        // 2. Direct-mode preview.
        if (!aquosPreview.isEmpty()) {
            clearDirectPreview();
            updateAquosStatus();
            return true;
        }
        // 3. Engine composing reading (あ漢 mode).
        if (composing && ctx != 0) {
            finishEnter(pendingEnter, null);
            cancelCloud();
            clearUndo();
            String s = Native.key(ctx, Native.KEY_BACKSPACE);
            if (s != null) {
                apply(s);
                return true;
            }
        }
        // 4. Committed text before the cursor: delete one character unit
        //    (a half-width kana + combining mark counts as one unit).
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            CharSequence before = ic.getTextBeforeCursor(4, 0);
            if (before != null && before.length() > 0) {
                String unit = aquosLastUnit(before.toString());
                ic.deleteSurroundingText(Math.max(1, unit.length()), 0);
                updateKeys();
                return true;
            }
        }
        return false;
    }

    /** Full clear on long press (only when the "clear long press" setting is ON). */
    private boolean handleAquosClearAll() {
        if (clearAllFired) return true;
        clearAllFired = true;
        if (aquosPending.isEmpty() && !composing && aquosPreview.isEmpty()) {
            return false; // nothing of ours to clear: Android handles the key
        }
        if (aquos != 0) {
            String snap = Native.aquosKey(aquos, AQ_CLEAR_LONG, SystemClock.uptimeMillis());
            if (snap != null) {
                Native.Aquos o = Native.Aquos.parse(snap);
                if (o.consumed) applyAquos(o);
            }
        }
        clearAllComposing();
        return true;
    }

    /** Clears the entire composing text / direct preview (clear-key long press). */
    private void clearAllComposing() {
        cancelAquosTimer();
        cancelCloud();
        finishEnter(pendingEnter, null);
        clearUndo();
        aquosPending = "";
        zlLive = false;
        zlSurface = "";
        boolean did = false;
        if (composing && ctx != 0) {
            Native.reset(ctx);
            InputConnection ic = getCurrentInputConnection();
            if (ic != null) {
                ic.setComposingText("", 1);
                ic.finishComposingText();
            }
            composing = false;
            composingLength = 0;
            did = true;
        }
        if (!aquosPreview.isEmpty()) {
            clearDirectPreview();
            did = true;
        }
        if (did) {
            showCandidates(new String[0], -1, false);
            updateKeys();
        } else {
            updateAquosStatus();
        }
    }

    private void applyAquos(Native.Aquos o) {
        cancelAquosTimer();
        int prevLayout = aquosLayout;
        int prevMode = aquosMode;
        aquosLayout = o.layout;
        aquosMode = o.mode;
        aquosShift = o.shift;
        aquosPending = o.pending == null ? "" : o.pending;
        boolean wasMenu = aquosMenuOpen;
        aquosMenuOpen = o.menu >= 0;
        aquosMenuIndex = o.menu;
        if (aquosLayout != prevLayout) {
            Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_KEYPAD, aquosLayout).apply();
            Toast.makeText(this, "物理キー入力: " + aquosLayoutLabel(aquosLayout),
                    Toast.LENGTH_SHORT).show();
        }
        boolean wasHiragana = prevMode == 0;
        boolean isHiragana = aquosMode == 0;
        if (wasHiragana && !isHiragana) {
            // Leaving あ漢: fix the reading as committed text first.
            if (composing && ctx != 0) apply(Native.commitAll(ctx));
        }
        if (!o.finalize.isEmpty()) {
            commitDirect(o.finalize);
        } else if (!wasHiragana && isHiragana) {
            clearDirectPreview();
        }
        switch (o.action) {
            case "menu":
                // Opened / moved / closed the character-type menu.
                break;
            case "quick_menu":
                openAquosQuickMenu();
                return;
            case "shift":
                // One-shot Shift toggled (⇧ badge in the status bar).
                break;
            case "mode":
                // Picked from the menu: remember it as the default mode.
                Prefs.keyboard(this).edit().putInt(Prefs.AQUOS_DEFAULT_MODE, aquosMode).apply();
                Toast.makeText(this, "文字種: " + Prefs.aquosModeLabel(aquosMode),
                        Toast.LENGTH_SHORT).show();
                break;
            case "append":
            case "replace":
                if (isHiragana) {
                    feedKana(o.action, o.text);
                } else {
                    showDirectPreview(o.text);
                }
                break;
            case "cancel":
                if (isHiragana) {
                    if (composing && ctx != 0) {
                        String s = Native.key(ctx, Native.KEY_BACKSPACE);
                        if (s != null) apply(s);
                    }
                } else {
                    clearDirectPreview();
                }
                break;
            case "convert":
                // Right soft key: 変換 (start conversion / next candidate).
                if (composing && ctx != 0) {
                    finishEnter(pendingEnter, null);
                    clearUndo();
                    String s = Native.key(ctx, Native.KEY_SPACE);
                    if (s != null) apply(s);
                }
                break;
            case "emoji":
                // Right soft key while idle: 絵文字・記号ピッカー.
                onEmoji();
                break;
            case "enter":
                // ケータイ入力 `*` with no convertible target: 改行 (Enter).
                // In あ漢 mode the composing reading is committed first.
                if (isHiragana && composing && ctx != 0) {
                    finishEnter(pendingEnter, null);
                    cancelCloud();
                    clearUndo();
                    String s = Native.key(ctx, Native.KEY_ENTER);
                    if (s != null) apply(s);
                }
                direct(Native.KEY_ENTER);
                break;
            default:
                break;
        }
        if (!o.pending.isEmpty()
                && ("append".equals(o.action) || "replace".equals(o.action)
                        || "pending".equals(o.action))) {
            main.postDelayed(aquosTimeout, AQUOS_TIMEOUT_MS);
        }
        if (wasMenu || aquosMenuOpen) renderAquosPanel();
        updateKeys();
    }

    /** Adds or replaces the last kana of the engine reading. */
    private void feedKana(String action, String text) {
        if (!engine()) return;
        cancelCloud();
        finishEnter(pendingEnter, null);
        clearUndo();
        if (!composing) syncLeftContext();
        if ("replace".equals(action)) {
            String back = Native.key(ctx, Native.KEY_BACKSPACE);
            if (back != null) apply(back);
            if (!composing) syncLeftContext();
        }
        if (text.isEmpty()) return;
        feedKanaText(text);
    }

    /** Shows a direct-mode character (katakana/alpha/digit/symbol) as preview. */
    private void showDirectPreview(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            aquosPreview = "";
            previewSeen = false;
            return;
        }
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        ic.setComposingText(text, 1);
        aquosPreview = text;
        previewSeen = false;
        updateKeys();
    }

    private void commitDirect(String text) {
        if (text == null || text.isEmpty()) {
            clearDirectPreview();
            return;
        }
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText(text, 1);
        aquosPreview = "";
        previewSeen = false;
        updateKeys();
    }

    private void clearDirectPreview() {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && !aquosPreview.isEmpty()) {
            ic.setComposingText("", 1);
            ic.finishComposingText();
        }
        aquosPreview = "";
        previewSeen = false;
    }

    private void onAquosTimeout() {
        if (aquos == 0) return;
        String snap = Native.aquosTick(aquos, SystemClock.uptimeMillis());
        if (snap == null) return;
        Native.Aquos o = Native.Aquos.parse(snap);
        if (o.consumed) applyAquos(o);
    }

    private void cancelAquosTimer() {
        main.removeCallbacks(aquosTimeout);
    }

    /** Finalizes a pending ケータイ/ポベル character when the field or view ends. */
    private void flushAquosPending() {
        cancelAquosTimer();
        aquosPending = "";
        if (aquosMenuOpen) {
            aquosMenuOpen = false;
            aquosMenuIndex = -1;
        }
        aquosQuickOpen = false;
        aquosQuickIndex = 0;
        if (aquos == 0) return;
        String text = Native.aquosFlush(aquos);
        if (text != null && !text.isEmpty()) commitDirect(text);
        aquosPreview = "";
        previewSeen = false;
        aquosShift = false;
    }

    /** Quick ZenzLite v2 switch (quick menu): swaps the model between the
     *  bundled default (標準 xsmall p192) and 「モデルなし」. */
    private void toggleZenzlite() {
        if (zenzliteSwitching) {
            Toast.makeText(this, "切り替え中です…", Toast.LENGTH_SHORT).show();
            return;
        }
        zenzliteSwitching = true;
        boolean toNone = !AssetCatalog.MODEL_NONE_ID.equals(AssetStore.activeModelId(this));
        String dictId = AssetStore.activeDictId(this);
        String modelId = toNone ? AssetCatalog.MODEL_NONE_ID : AssetCatalog.defaultModel().id;
        Toast.makeText(this, "ZenzLite v2: 切り替え中…", Toast.LENGTH_SHORT).show();
        assetWorker.execute(() -> {
            final String err = AssetStore.applySelection(getApplicationContext(), dictId, modelId);
            main.post(() -> {
                if (destroyed) return;
                zenzliteSwitching = false;
                if (ctx != 0) Native.reloadOptions(ctx);
                loadAquosPrefs();
                if (err != null && !err.isEmpty()) {
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                } else {
                    boolean active = !toNone && zlEnabled;
                    String note = active ? "（有効）" : toNone ? "（モデルなし）" : "（未搭載）";
                    Toast.makeText(this, "ZenzLite v2: " + (toNone ? "オフ" : "オン") + note,
                            Toast.LENGTH_SHORT).show();
                }
                updateAquosStatus();
                renderAquosPanel();
            });
        });
    }

    private static String aquosLayoutLabel(int layout) {
        return layout == 0 ? "ケータイ入力" : layout == 1 ? "ポケベル入力" : "通常";
    }

    /** Screen rotation helpers: compact rows in landscape (shorter screen). */
    private boolean landscape() {
        return getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    private int aquosVisibleRows() {
        int rows = Math.max(1, Math.min(4, aquosRows));
        if (landscape()) rows = Math.min(rows, 2);
        return rows;
    }

    private int aquosRowHeight(int sp) {
        int h = Math.max(24, sp + 11);
        if (landscape()) h = Math.min(24, Math.max(20, sp + 8));
        return dp(h);
    }

    // ---- AQUOSケータイ3 compact flip-phone panel ----

    /** Status-bar mode badge: あ漢 / あ / ア / ｱ / abc / ａｂｃ / 123 / １２３ / 記 / ABC / ＡＢＣ. */
    private static String aquosModeText(int mode) {
        switch (mode) {
            case 0: return "あ漢";
            case 1: return "あ";
            case 2: return "ア";
            case 3: return "ｱ";
            case 4: return "abc";
            case 5: return "ａｂｃ";
            case 6: return "123";
            case 7: return "１２３";
            case 8: return "記";
            case 9: return "ABC";
            case 10: return "ＡＢＣ";
            default: return "あ漢";
        }
    }

    private int aquosFontSp() {
        int size = Prefs.aquosFontSize(this);
        return size == 0 ? 12 : size == 2 ? 17 : 15;
    }

    /** Border color of the candidate / menu cells: crisp 1px rules. */
    private int aquosBorderColor(Theme t) {
        return t.dark ? 0xFF6B7280 : 0xFF7A7A7A;
    }

    private void buildAquosPanel(LinearLayout root) {
        Theme t = currentTheme();
        aquosPanel = new LinearLayout(this);
        aquosPanel.setOrientation(LinearLayout.VERTICAL);
        aquosPanel.setBackgroundColor(t.background);

        // ---- 1-line status bar: あ漢 | ケータイ | [ZL] | ZL稼働 | ⇧ ----
        aquosStatus = new LinearLayout(this);
        aquosStatus.setOrientation(LinearLayout.HORIZONTAL);
        aquosStatus.setGravity(Gravity.CENTER_VERTICAL);
        aquosStatus.setPadding(dp(3), 0, dp(3), 0);
        aquosStatus.setBackgroundColor(t.specialKey);
        aquosModeBadge = aquosBadge(13, t);
        aquosModeBadge.setGravity(Gravity.CENTER);
        GradientDrawable mbg = new GradientDrawable();
        mbg.setColor(t.accent);
        mbg.setCornerRadius(dp(1));
        aquosModeBadge.setBackground(mbg);
        aquosStatus.addView(aquosModeBadge, new LinearLayout.LayoutParams(dp(42), dp(20)));
        aquosStyleBadge = aquosBadge(11, t);
        aquosStyleBadge.setPadding(dp(3), 0, dp(2), 0);
        aquosStatus.addView(aquosStyleBadge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(20)));
        aquosStatus.addView(aquosSeparator(t), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(20)));
        // Compact rounded ZL logo pill (enabled = accent, disabled = muted gray).
        aquosZlBadge = aquosBadge(10, t);
        aquosZlBadge.setGravity(Gravity.CENTER);
        aquosZlBadge.setTypeface(Typeface.DEFAULT_BOLD);
        aquosZlBadge.setText("ZL");
        aquosZlBadge.setPadding(dp(4), 0, dp(4), 0);
        aquosStatus.addView(aquosZlBadge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(16)));
        // Separate live indicator: "ZL稼働" only when ZenzLite actually ran.
        aquosZlLiveBadge = aquosBadge(9, t);
        aquosZlLiveBadge.setGravity(Gravity.CENTER);
        aquosZlLiveBadge.setPadding(dp(3), 0, dp(3), 0);
        aquosZlLiveBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams lvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(16));
        lvlp.leftMargin = dp(2);
        aquosStatus.addView(aquosZlLiveBadge, lvlp);
        aquosStatus.addView(aquosSeparator(t), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(20)));
        aquosShiftBadge = aquosBadge(12, t);
        aquosShiftBadge.setGravity(Gravity.CENTER);
        aquosShiftBadge.setTextColor(t.accent);
        aquosStatus.addView(aquosShiftBadge, new LinearLayout.LayoutParams(dp(16), dp(20)));
        aquosNoteBadge = aquosBadge(11, t);
        aquosNoteBadge.setSingleLine(true);
        // Long status notes scroll left-right instead of stopping at "…".
        aquosNoteBadge.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        aquosNoteBadge.setMarqueeRepeatLimit(-1);
        aquosNoteBadge.setSelected(true);
        aquosNoteBadge.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        aquosNoteBadge.setPadding(dp(4), 0, dp(2), 0);
        aquosStatus.addView(aquosNoteBadge, new LinearLayout.LayoutParams(0, dp(20), 1));
        aquosPanel.addView(aquosStatus, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(24)));

        // ---- Scrollable wrapping candidate flow (authentic variable-width chips) ----
        aquosScroll = new ScrollView(this);
        aquosScroll.setFillViewport(false);
        aquosScroll.setVerticalScrollBarEnabled(true);
        aquosGrid = new LinearLayout(this);
        aquosGrid.setOrientation(LinearLayout.VERTICAL);
        aquosGrid.setBackgroundColor(t.background);
        aquosScroll.addView(aquosGrid, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        aquosPanel.addView(aquosScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 1-line bottom 3-softkey guide bar (fallback only; hidden when the
        //      real OS NfpSoftkeyGuide bar is available) ----
        aquosSoftRule = new View(this);
        aquosSoftRule.setBackgroundColor(aquosBorderColor(t));
        aquosPanel.addView(aquosSoftRule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        aquosSoftBar = new LinearLayout(this);
        aquosSoftBar.setOrientation(LinearLayout.HORIZONTAL);
        aquosSoftBar.setGravity(Gravity.CENTER_VERTICAL);
        aquosSoftBar.setBackgroundColor(t.specialKey);
        aquosSoftLeft = aquosSoftKey(t, Gravity.START);
        aquosSoftCenter = aquosSoftKey(t, Gravity.CENTER);
        aquosSoftRight = aquosSoftKey(t, Gravity.END);
        aquosSoftBar.addView(aquosSoftLeft, new LinearLayout.LayoutParams(0, dp(20), 1));
        aquosSoftBar.addView(aquosSoftCenter, new LinearLayout.LayoutParams(0, dp(20), 1));
        aquosSoftBar.addView(aquosSoftRight, new LinearLayout.LayoutParams(0, dp(20), 1));
        aquosPanel.addView(aquosSoftBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(20)));

        root.addView(aquosPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderAquosPanel();
    }

    private TextView aquosSeparator(Theme t) {
        TextView v = new TextView(this);
        v.setText("|");
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        v.setIncludeFontPadding(false);
        v.setSingleLine(true);
        v.setTextColor(t.subText);
        return v;
    }

    private TextView aquosSoftKey(Theme t, int gravity) {
        TextView v = new TextView(this);
        v.setGravity(gravity | Gravity.CENTER_VERTICAL);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setIncludeFontPadding(false);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        v.setTextColor(t.text);
        v.setPadding(dp(4), 0, dp(4), 0);
        return v;
    }

    private TextView aquosBadge(int sp, Theme t) {
        TextView v = new TextView(this);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(t.text);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setIncludeFontPadding(false);
        v.setSingleLine(true);
        return v;
    }

    /** Updates the 1-line status bar: あ漢 | ケータイ | [ZL] | ZL稼働 | ⇧ and the soft-key guide. */
    private void updateAquosStatus() {
        if (aquosStatus == null) return;
        Theme t = currentTheme();
        aquosModeBadge.setText(aquosModeText(aquosMode));
        aquosStyleBadge.setText(" " + Prefs.aquosKeypadLabel(aquosLayout));
        // ZL logo pill: enabled = accent fill, disabled = muted gray.
        boolean zlActive = zlEnabled;
        aquosZlBadge.setText("ZL");
        GradientDrawable zb = new GradientDrawable();
        zb.setCornerRadius(dp(8));
        if (zlActive) {
            zb.setColor(t.accent);
            aquosZlBadge.setTextColor(t.onAccent);
        } else {
            zb.setColor(t.dark ? 0xFF374151 : 0xFFE5E7EB);
            zb.setStroke(Math.max(1, dp(1) / 2), aquosBorderColor(t));
            aquosZlBadge.setTextColor(t.subText);
        }
        aquosZlBadge.setBackground(zb);
        // Separate live indicator: highlighted while ZenzLite is running (from the
        // start of the model request) and while its result made the current candidates.
        if (zlActive && (zlRunning || zlLive)) {
            aquosZlLiveBadge.setVisibility(View.VISIBLE);
            aquosZlLiveBadge.setText("ZL稼働");
            GradientDrawable lb = new GradientDrawable();
            lb.setCornerRadius(dp(8));
            lb.setColor(t.accent);
            aquosZlLiveBadge.setBackground(lb);
            aquosZlLiveBadge.setTextColor(t.onAccent);
            aquosZlLiveBadge.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            aquosZlLiveBadge.setVisibility(View.GONE);
        }
        aquosShiftBadge.setText(aquosShift ? "⇧" : "");
        aquosShiftBadge.setTextColor(t.accent);
        String note = "";
        if (aquosQuickOpen) {
            note = "クイックメニュー";
        } else if (aquosMenuOpen) {
            note = "文字種メニュー";
        } else if (emojiOpen) {
            note = "絵文字 左:前タブ 右:次タブ 長押し:閉じる";
        } else if (aquosKeycodeLog && !aquosLastKey.isEmpty()) {
            note = aquosLastKey;
        } else if (!aquosPending.isEmpty()) {
            note = aquosPending;
        }
        aquosNoteBadge.setText(note);
        updateAquosSoftGuide();
    }

    /**
     * True when the D-pad moves the highlight across the candidate grid:
     * multiple candidates, no pending ケータイ/ポケベル character, and the flow
     * grid has been laid out (see {@code handleAquosGridKey}).
     */
    private boolean aquosGridNavigable() {
        int n = candidateItems.length;
        return aquosLayout != 2 && aquosPending.isEmpty() && aquosSel >= 0 && n > 1
                && aquosCellRow != null && aquosCellRow.length == n && !aquosFlowRows.isEmpty();
    }

    /** Center label while idle: what Enter does in the current field (改行 / 検索 / 送信 / 完了 / 決定). */
    private String idleEnterLabel() {
        EditorInfo ei = getCurrentInputEditorInfo();
        switch (enterAction()) {
            case EditorInfo.IME_ACTION_SEARCH: return "検索";
            case EditorInfo.IME_ACTION_SEND: return "送信";
            case EditorInfo.IME_ACTION_DONE: return "完了";
            case EditorInfo.IME_ACTION_GO: return "移動";
            case EditorInfo.IME_ACTION_NEXT: return "次へ";
            case EditorInfo.IME_ACTION_PREVIOUS: return "前へ";
            default: break;
        }
        boolean noEnterAction = ei != null
                && (ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        boolean multiLine = ei != null
                && (ei.inputType & EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        if (noEnterAction || multiLine) return "改行";
        return "決定";
    }

    /**
     * Updates the real OS bottom softkey bar (NfpSoftkeyGuide) and the
     * 1-line fallback guide. Coexistence: only the IME that owns the active
     * text target (or has an overlay open) writes the bar; while releasing /
     * idle on a non-text screen (SettingsActivity's 12-key menu, launcher,
     * dialogs) the foreground Activity's labels are never clobbered.
     *
     * <p>Center rule (verified on SG805SH): the native round 決定
     * ("@SK_AUTO_SELECT") is used while the D-pad moves a selection highlight
     * — emoji grid, character-type menu, quick menu, clipboard list, or the
     * candidate grid. Typing / composing / idle text field (no D-pad
     * navigation) shows a clear text label instead (確定 / 改行 / 検索 / 送信 /
     * 完了 ...). The center slot is NEVER blank: "" makes the whole bar
     * transparent on this ROM.</p>
     * Idle text field: 文字種 / 改行 (or the field's Enter action) / 記号;
     * composing: 文字種(disabled) / 確定 / 変換;
     * candidates (D-pad movable): 文字種 (disabled while composing) / native round / 変換 or 記号;
     * emoji picker: 前タブ / native round / 次タブ (long press either soft key: 閉じる);
     * mode menu / quick menu / clipboard: 閉じる / native round / 閉じる.
     */
    private void updateAquosSoftGuide() {
        if (aquosSoftLeft == null) return;
        if (imeReleasing) return;
        if (!isActiveTextTarget() && !aquosOverlayOpen()) return;
        String left;
        String center;
        String right;
        boolean leftEnabled = true;
        boolean centerEnabled = true;
        boolean rightEnabled = true;
        boolean nativeCenter = false; // D-pad selection navigation -> native round 決定
        boolean holding = composing || !aquosPending.isEmpty() || !aquosPreview.isEmpty();
        if (emojiOpen) {
            // D-pad moves the highlight across the emoji grid.
            left = "前タブ";
            center = "決定";
            right = "次タブ";
            nativeCenter = true;
        } else if (aquosQuickOpen || aquosMenuOpen || clipboardOpen) {
            // D-pad moves across the 4x3 character menu / quick menu / clipboard list.
            left = "閉じる";
            center = "決定";
            right = "閉じる";
            nativeCenter = true;
        } else if (aquosGridNavigable()) {
            // Candidate grid with 2+ items and nothing pending: D-pad moves across candidates.
            nativeCenter = true;
            center = "決定";
            left = "文字種";
            if (holding) {
                leftEnabled = false; // native left soft is neutral while composing
                right = "変換";
            } else {
                right = "記号";
            }
        } else if (holding) {
            // Typing / composing without D-pad navigation: a text label is clearer.
            left = "文字種";
            leftEnabled = false; // native left soft is neutral while composing
            center = "確定";
            right = "変換";
        } else if (candidateItems.length > 0) {
            // Single candidate: Center commits it; the D-pad does not move a grid.
            left = "文字種";
            center = "確定";
            right = "記号";
        } else {
            // Idle text field: Center passes through to the app (改行 / 検索 / 送信 / 完了 ...).
            left = "文字種";
            center = idleEnterLabel();
            right = "記号";
        }
        boolean nativeBar = softkeyBar != null && softkeyBar.isNativeSupported();
        if (aquosSoftRule != null) aquosSoftRule.setVisibility(nativeBar ? View.GONE : View.VISIBLE);
        if (aquosSoftBar != null) aquosSoftBar.setVisibility(nativeBar ? View.GONE : View.VISIBLE);
        if (softkeyBar != null) {
            if (nativeCenter) {
                softkeyBar.setButtonsNativeCenter(left, right, leftEnabled, rightEnabled);
            } else {
                softkeyBar.setButtons(left, center, right, leftEnabled, centerEnabled, rightEnabled);
            }
            String mode = softkeyBar.mode();
            if (!mode.equals(lastSoftkeyMode)) {
                lastSoftkeyMode = mode;
                Prefs.keyboard(this).edit()
                        .putString(Prefs.DIAG_SOFTKEY_IME, softkeyBar.diagnostic()).apply();
            }
        }
        aquosSoftLeft.setText("左:" + left + (leftEnabled ? "" : "(無効)"));
        aquosSoftCenter.setText("中:" + center);
        aquosSoftRight.setText("右:" + right + (rightEnabled ? "" : "(無効)"));
    }

    /** Rebuilds the lower area: the quick menu, the 12-key mode menu, or the candidate grid. */
    private void renderAquosPanel() {
        if (aquosGrid == null) return;
        if (aquosQuickOpen) {
            renderAquosQuickMenu();
        } else if (aquosMenuOpen) {
            renderAquosMenu();
        } else {
            renderAquosGrid();
        }
        updateAquosStatus();
    }

    /** Tap on a candidate cell (commit), menu cell (pick mode) or quick menu cell. */
    private final View.OnClickListener aquosCellClick = v -> {
        Object tag = v.getTag();
        if (!(tag instanceof Integer)) return;
        int idx = (Integer) tag;
        if (aquosQuickOpen) {
            aquosQuickActivate(idx);
            return;
        }
        if (aquosMenuOpen) {
            aquosMenuTap(idx);
            return;
        }
        cancelCloud();
        if (ctx != 0) apply(Native.select(ctx, idx));
    };

    /** Reuses the cell views; rebuilds only when the row×column shape changes. */
    private void ensureAquosGrid(int rows, int cols, int rowH) {
        boolean same = aquosGrid.getChildCount() == rows;
        if (same && rows > 0) {
            View first = aquosGrid.getChildAt(0);
            same = first instanceof LinearLayout
                    && ((LinearLayout) first).getChildCount() == cols
                    && first.getLayoutParams().height == rowH;
        }
        if (same) {
            for (int r = 0; r < rows; r++) {
                LinearLayout line = (LinearLayout) aquosGrid.getChildAt(r);
                ViewGroup.LayoutParams lineLp = line.getLayoutParams();
                lineLp.height = rowH;
                line.setLayoutParams(lineLp);
                for (int c = 0; c < cols; c++) {
                    View cell = line.getChildAt(c);
                    ViewGroup.LayoutParams lp = cell.getLayoutParams();
                    lp.height = rowH;
                    cell.setLayoutParams(lp);
                }
            }
            return;
        }
        aquosGrid.removeAllViews();
        for (int r = 0; r < rows; r++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                TextView cell = new TextView(this);
                cell.setGravity(Gravity.CENTER);
                cell.setSingleLine(true);
                cell.setEllipsize(android.text.TextUtils.TruncateAt.END);
                cell.setIncludeFontPadding(false);
                cell.setPadding(dp(2), 0, dp(2), 0);
                cell.setOnClickListener(aquosCellClick);
                line.addView(cell, new LinearLayout.LayoutParams(0, rowH, 1));
            }
            aquosGrid.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowH));
        }
    }

    /** One grid cell: crisp 1px border, solid inverted highlight on the selection. */
    private void styleAquosCell(TextView cell, String text, int idx, boolean selected,
                                int sp, Theme t) {
        boolean empty = text == null || text.isEmpty();
        cell.setText(empty ? "" : text);
        cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        cell.setTypeface(displayFont, selected ? Typeface.BOLD : Typeface.NORMAL);
        GradientDrawable bg = new GradientDrawable();
        if (selected) {
            // Unmistakable inverted highlight: solid accent + high-contrast bold text.
            bg.setColor(t.accent);
            bg.setStroke(Math.max(2, dp(1)), t.accent);
            cell.setTextColor(t.onAccent);
        } else {
            bg.setColor(t.key);
            bg.setStroke(Math.max(1, dp(1) / 2), aquosBorderColor(t));
            cell.setTextColor(t.text);
        }
        bg.setCornerRadius(0);
        cell.setBackground(bg);
        if (empty) {
            cell.setTag(null);
            cell.setClickable(false);
        } else {
            cell.setTag(idx);
            cell.setClickable(true);
        }
    }

    /**
     * Renders the candidate list as authentic variable-width wrapping flow
     * rows inside a height-clamped ScrollView (S-Shoin style). Short
     * candidates pack side-by-side, long ones wrap inside their own chip,
     * and the highlighted candidate is auto-scrolled into view. Each cell shows
     * a compact ZL chip when it is the surface ZenzLite produced.
     */
    private void renderAquosGrid() {
        Theme t = currentTheme();
        aquosRows = Prefs.aquosCandidateRows(this);
        int visible = aquosVisibleRows();
        int sp = aquosFontSp();
        int rowH = aquosRowHeight(sp);
        String[] items = candidateItems;
        if (items.length == 0) {
            aquosSel = -1;
        } else if (aquosSel >= items.length) {
            aquosSel = items.length - 1;
        } else if (aquosSel < 0) {
            aquosSel = 0;
        }
        aquosPageStart = 0;
        aquosGrid.removeAllViews();
        aquosFlowRows.clear();
        aquosCellRow = new int[items.length];
        aquosCellCol = new int[items.length];
        aquosCandidateViews.clear();
        for (int i = 0; i < items.length; i++) aquosCandidateViews.add(null);

        int avail = getResources().getDisplayMetrics().widthPixels;
        if (aquosScroll != null && aquosScroll.getWidth() > 0) avail = aquosScroll.getWidth();
        avail = Math.max(dp(40), avail - dp(2));
        float textPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                getResources().getDisplayMetrics());
        android.graphics.Paint measure =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        measure.setTypeface(displayFont);
        measure.setTextSize(textPx);
        int gap = Math.max(1, dp(1));
        int padH = dp(5);
        int chipW = dp(20);
        LinearLayout row = null;
        int rowIndex = -1;
        int col = 0;
        int used = 0;
        for (int i = 0; i < items.length; i++) {
            String text = items[i] == null ? "" : items[i];
            boolean zl = zlLive && !zlSurface.isEmpty() && !text.isEmpty() && text.equals(zlSurface);
            int measured = (int) Math.ceil(measure.measureText(text)) + padH * 2
                    + (zl ? chipW + dp(2) : 0) + dp(2);
            int cellW = Math.max(dp(24), Math.min(avail, measured));
            boolean newRow = row == null || (used > 0 && used + gap + cellW > avail);
            if (newRow) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setBaselineAligned(false);
                aquosGrid.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                rowIndex = aquosFlowRows.size();
                aquosFlowRows.add(new int[] {i, i});
                col = 0;
                used = 0;
            } else {
                used += gap;
            }
            View cell = buildAquosCandidateCell(text, i, i == aquosSel, zl, sp, t, cellW,
                    padH, chipW);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    cellW, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = col == 0 ? 0 : gap;
            cell.setMinimumHeight(rowH);
            row.addView(cell, lp);
            used += cellW;
            aquosCellRow[i] = rowIndex;
            aquosCellCol[i] = col++;
            aquosCandidateViews.set(i, cell);
            aquosFlowRows.get(rowIndex)[1] = i + 1;
        }
        // Clamp the scrollable candidate area to the compact panel's max rows;
        // overflow stays reachable by D-pad auto-scroll and by touch scrolling.
        if (aquosScroll != null) {
            ViewGroup.LayoutParams slp = aquosScroll.getLayoutParams();
            int rowsBuilt = Math.max(1, aquosFlowRows.size());
            int wantH = rowsBuilt <= visible
                    ? ViewGroup.LayoutParams.WRAP_CONTENT : rowH * visible;
            if (slp != null && slp.height != wantH) {
                slp.height = wantH;
                aquosScroll.setLayoutParams(slp);
            } else {
                aquosScroll.requestLayout();
            }
        }
        // Auto-scroll so the highlighted candidate is always visible.
        if (aquosScroll != null && aquosSel >= 0 && aquosSel < aquosCandidateViews.size()) {
            final View selView = aquosCandidateViews.get(aquosSel);
            if (selView != null) {
                aquosScroll.post(() -> {
                    if (selView.getParent() == null || aquosScroll == null) return;
                    int top = 0;
                    View v = selView;
                    while (v != null && v != aquosGrid) {
                        top += v.getTop();
                        v = v.getParent() instanceof View ? (View) v.getParent() : null;
                    }
                    int bottom = top + selView.getHeight();
                    int viewH = aquosScroll.getHeight();
                    if (viewH <= 0) return;
                    int cur = aquosScroll.getScrollY();
                    if (top < cur) {
                        aquosScroll.smoothScrollTo(0, Math.max(0, top));
                    } else if (bottom > cur + viewH) {
                        aquosScroll.smoothScrollTo(0, Math.max(0, bottom - viewH));
                    }
                });
            }
        }
    }

    /** One variable-width candidate chip (wrapping TextView + optional tiny ZL badge). */
    private View buildAquosCandidateCell(String text, int idx, boolean selected, boolean zl,
                                         int sp, Theme t, int cellW, int padH, int chipW) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(padH, dp(2), padH, dp(2));
        GradientDrawable bg = new GradientDrawable();
        if (selected) {
            bg.setColor(t.accent);
            bg.setStroke(Math.max(2, dp(1)), t.accent);
        } else {
            bg.setColor(t.key);
            bg.setStroke(Math.max(1, dp(1) / 2), aquosBorderColor(t));
        }
        bg.setCornerRadius(dp(2));
        cell.setBackground(bg);

        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        label.setTypeface(displayFont, selected ? Typeface.BOLD : Typeface.NORMAL);
        label.setTextColor(selected ? t.onAccent : t.text);
        label.setIncludeFontPadding(false);
        label.setSingleLine(false);
        label.setEllipsize(null);
        label.setMaxLines(AQUOS_CANDIDATE_MAX_LINES);
        label.setGravity(Gravity.CENTER);
        int textW = Math.max(dp(12), cellW - padH * 2 - (zl ? chipW + dp(2) : 0));
        cell.addView(label, new LinearLayout.LayoutParams(
                textW, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (zl) {
            TextView chip = new TextView(this);
            chip.setText("ZL");
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setIncludeFontPadding(false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(2), dp(1), dp(2), dp(1));
            GradientDrawable cb = new GradientDrawable();
            cb.setCornerRadius(dp(4));
            cb.setColor(selected ? t.onAccent : t.accent);
            chip.setBackground(cb);
            chip.setTextColor(selected ? t.accent : t.onAccent);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dp(2);
            cell.addView(chip, clp);
        }
        cell.setTag(idx);
        cell.setClickable(true);
        cell.setOnClickListener(aquosCellClick);
        cell.setContentDescription(zl ? text + " ZL" : text);
        return cell;
    }

    private void resetAquosScrollForFixedGrid() {
        if (aquosScroll == null) return;
        ViewGroup.LayoutParams lp = aquosScroll.getLayoutParams();
        if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            aquosScroll.setLayoutParams(lp);
        }
        aquosScroll.scrollTo(0, 0);
    }

    /** 4×3 character-type menu matching the physical keypad:
     *  1 あいう / 2 アイウ / 3 ｱｲｳ / 4 あ漢 / 5 abc / 6 ａｂｃ /
     *  7 123 / 8 １２３ / 9 記号 / * ABC / 0 ＡＢＣ / # 閉じる. */
    private void renderAquosMenu() {
        Theme t = currentTheme();
        int sp = 13;
        int rowH = landscape() ? dp(22) : dp(26);
        resetAquosScrollForFixedGrid();
        ensureAquosGrid(4, 3, rowH);
        for (int r = 0; r < 4; r++) {
            LinearLayout line = (LinearLayout) aquosGrid.getChildAt(r);
            for (int c = 0; c < 3; c++) {
                int idx = r * 3 + c;
                TextView cell = (TextView) line.getChildAt(c);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(dp(2), 0, dp(2), 0);
                String text = idx < AQUOS_MENU_LABELS.length ? AQUOS_MENU_LABELS[idx] : null;
                styleAquosCell(cell, text, idx, idx == aquosMenuIndex, sp, t);
            }
        }
    }

    /** Tap on a 12-key menu entry: the state machine handles that key. */
    private void aquosMenuTap(int idx) {
        if (aquos == 0 || idx < 0 || idx >= AQUOS_MENU_KEYS.length) return;
        String snap = Native.aquosKey(aquos, AQUOS_MENU_KEYS[idx], SystemClock.uptimeMillis());
        if (snap == null) return;
        Native.Aquos o = Native.Aquos.parse(snap);
        if (o.consumed) applyAquos(o);
    }

    /** IME quick menu: 入力方式 / ZenzLite v2 / 候補の行数 / クリップボード / 設定を開く / IMEを閉じる. */
    private String aquosQuickText(int idx) {
        switch (idx) {
            case 0: return "1 入力方式: " + Prefs.aquosKeypadLabel(Prefs.aquosKeypad(this));
            case 1: return "2 ZenzLite v2: " + (zlOn ? "ON" : "OFF");
            case 2: return "3 候補の行数: " + Prefs.aquosCandidateRows(this) + " 行";
            case 3: return "4 クリップボード";
            case 4: return "5 設定を開く";
            default: return "6 IMEを閉じる";
        }
    }

    private void renderAquosQuickMenu() {
        Theme t = currentTheme();
        int sp = 13;
        int rowH = landscape() ? dp(22) : dp(26);
        int rows = AQUOS_QUICK_LABELS.length;
        resetAquosScrollForFixedGrid();
        ensureAquosGrid(rows, 1, rowH);
        for (int r = 0; r < rows; r++) {
            LinearLayout line = (LinearLayout) aquosGrid.getChildAt(r);
            TextView cell = (TextView) line.getChildAt(0);
            cell.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            cell.setPadding(dp(10), 0, dp(8), 0);
            styleAquosCell(cell, aquosQuickText(r), r, r == aquosQuickIndex, sp, t);
        }
    }

    /** Key-code inspector: logs and toasts the hardware key the phone really sent. */
    private void logAquosKey(int keyCode, KeyEvent event) {
        String name = KeyEvent.keyCodeToString(keyCode);
        aquosLastKey = name.replace("KEYCODE_", "") + "(" + keyCode + ")";
        if (event.getRepeatCount() == 0) {
            Log.i(TAG, "AQUOS key: " + name + " keyCode=" + keyCode + " action=" + event.getAction()
                    + " scan=" + event.getScanCode() + " device=" + event.getDeviceId());
            Toast.makeText(this, "key " + name + " (" + keyCode + ")", Toast.LENGTH_SHORT).show();
        }
        updateAquosStatus();
    }

    private boolean handleHardwareModeKey(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_ZENKAKU_HANKAKU:
                if (event.getRepeatCount() == 0) onToggleMode();
                return true;
            case KeyEvent.KEYCODE_GRAVE:
                if (event.isAltPressed() && !event.isCtrlPressed() && !event.isMetaPressed()) {
                    if (event.getRepeatCount() == 0) onToggleMode();
                    return true;
                }
                return false;
            case KeyEvent.KEYCODE_KATAKANA_HIRAGANA:
            case KeyEvent.KEYCODE_KANA:
                setJapaneseMode(true);
                return true;
            case KeyEvent.KEYCODE_EISU:
                setJapaneseMode(false);
                return true;
            case KeyEvent.KEYCODE_HENKAN:
                if (!english && composing) {
                    return handleHardwareEngineKey(Native.KEY_SPACE);
                }
                setJapaneseMode(true);
                return true;
            case KeyEvent.KEYCODE_MUHENKAN:
                if (!english && composing) {
                    return handleHardwareEngineKey(Native.KEY_TO_HIRAGANA);
                }
                setJapaneseMode(false);
                return true;
            default:
                return false;
        }
    }

    private int hardwareKeyCode(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_SPACE) {
            return event.isShiftPressed() ? Native.KEY_HALF_SPACE : Native.KEY_SPACE;
        }
        if (composing) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    return Native.KEY_ENTER;
                case KeyEvent.KEYCODE_DEL:
                    return Native.KEY_BACKSPACE;
                case KeyEvent.KEYCODE_FORWARD_DEL:
                    return Native.KEY_DELETE;
                case KeyEvent.KEYCODE_ESCAPE:
                    return Native.KEY_ESCAPE;
                case KeyEvent.KEYCODE_TAB:
                    return Native.KEY_TAB;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    return event.isShiftPressed() ? Native.KEY_SHRINK_SEGMENT : Native.KEY_LEFT;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    return event.isShiftPressed() ? Native.KEY_EXTEND_SEGMENT : Native.KEY_RIGHT;
                case KeyEvent.KEYCODE_DPAD_UP:
                    return Native.KEY_UP;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    return Native.KEY_DOWN;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                    // Center / 決定: confirm.
                    return Native.KEY_ENTER;
                case KeyEvent.KEYCODE_MOVE_HOME:
                    return Native.KEY_HOME;
                case KeyEvent.KEYCODE_MOVE_END:
                    return Native.KEY_END;
                case KeyEvent.KEYCODE_PAGE_UP:
                    return Native.KEY_PAGE_UP;
                case KeyEvent.KEYCODE_PAGE_DOWN:
                    return Native.KEY_PAGE_DOWN;
                case KeyEvent.KEYCODE_F6:
                    return Native.KEY_TO_HIRAGANA;
                case KeyEvent.KEYCODE_F7:
                    return Native.KEY_TO_KATAKANA;
                case KeyEvent.KEYCODE_F8:
                    return Native.KEY_TO_HALF_KATAKANA;
                case KeyEvent.KEYCODE_F10:
                    return Native.KEY_TO_HALF_ASCII;
                default:
                    break;
            }
        }
        int ch = event.getUnicodeChar();
        if (ch == 0) {
            if (keyCode == KeyEvent.KEYCODE_RO) {
                ch = event.isShiftPressed() ? '_' : '\\';
            } else if (keyCode == KeyEvent.KEYCODE_YEN) {
                ch = event.isShiftPressed() ? '|' : '¥';
            }
        }
        if (ch < 0x20 || ch == 0x7F
                || (ch & android.view.KeyCharacterMap.COMBINING_ACCENT) != 0) {
            return 0;
        }
        if (event.isShiftPressed() && ch >= 'A' && ch <= 'Z') {
            return ch | Native.SHIFTED;
        }
        return ch;
    }

    private boolean handleHardwareEngineKey(int code) {
        if (code != Native.KEY_SPACE) cancelCloud();
        finishEnter(pendingEnter, null);
        clearUndo();
        if (!engine()) return false;
        if (!composing) {
            syncLeftContext();
        }
        if (code == Native.KEY_ENTER && deferEnter()) return true;
        String s = Native.key(ctx, code);
        if (s != null) {
            apply(s);
            return true;
        }
        return false;
    }

    @Override
    public void onSymbol(String text) {
        cancelCloud();
        finishEnter(pendingEnter, null);
        // A colon can also start an emoji shortcode (:smile:) before anything is typed.
        boolean shortcode = !english && !composing && ":".equals(text) && engine();
        if (!english && (composing || shortcode) && ctx != 0 && text.length() == 1) {
            if (!composing) {
                syncLeftContext();
            }
            String snapshot = Native.symbol(ctx, text.charAt(0));
            if (snapshot != null) {
                apply(snapshot);
                return;
            }
        }
        onText(text);
    }

    private void onText(String text) {
        cancelCloud();
        clearUndo();
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText(text, 1);
        updateKeys();
    }

    @Override
    public void onEmoji() {
        cancelCloud();
        clearUndo();
        // What is being typed goes in first, as when tapping an emoji.
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        if (emojiPanel == null) return;
        clipboardOpen = false;
        candidatesExpanded = false;
        emojiOpen = true;
        updatePanelVisibility();
        emojiPanel.open(currentTheme(), english);
    }

    private void closeClipboard() {
        clipboardOpen = false;
        emojiOpen = false;
        if (emojiPanel != null) emojiPanel.close();
        updatePanelVisibility();
    }

    private void pasteSystemClipboard() {
        clearUndo();
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if ((!privateField && ClipboardImages.pasteCurrent(this, ic, getCurrentInputEditorInfo()))
                || ic.performContextMenuAction(android.R.id.paste)) {
            closeClipboard();
            updateKeys();
        } else {
            android.widget.Toast.makeText(this, "貼り付けられませんでした", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Pastes an image from the clipboard history: straight into editors
     * that take images, otherwise through the system clipboard.
     */
    private void pasteSavedImage(Uri uri, String mime) {
        InputConnection ic = getCurrentInputConnection();
        EditorInfo editor = getCurrentInputEditorInfo();
        if (ic == null || privateField) return;
        clearUndo();
        if (composing && ctx != 0) apply(Native.commitAll(ctx));
        if (ClipboardImages.pasteSaved(this, ic, editor, uri, mime)) {
            closeClipboard();
            return;
        }
        android.widget.Toast.makeText(this, "この入力欄には画像を貼り付けられません",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    /** The action Enter performs in this field, or IME_ACTION_NONE for a new line. */
    private int enterAction() {
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ei == null) return EditorInfo.IME_ACTION_NONE;
        int action = ei.imeOptions & EditorInfo.IME_MASK_ACTION;
        // Multi-line text views set IME_FLAG_NO_ENTER_ACTION themselves; a
        // multi-line web field can still ask for an action (enterkeyhint).
        boolean noEnterAction = (ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        if (noEnterAction || action == EditorInfo.IME_ACTION_UNSPECIFIED) {
            return EditorInfo.IME_ACTION_NONE;
        }
        return action;
    }

    /** Space and Enter labels, and Shift at the start of an English sentence. */
    private void updateKeys() {
        if (keyboard == null) return;
        boolean converting = composing && ctx != 0 && Native.converting(ctx);
        keyboard.setState(composing, converting, enterAction());
        boolean caps = false;
        EditorInfo ei = getCurrentInputEditorInfo();
        InputConnection ic = getCurrentInputConnection();
        if (english && !composing && ei != null && ic != null
                && (ei.inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT
                && (ei.inputType & (EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
                        | EditorInfo.TYPE_TEXT_FLAG_CAP_WORDS
                        | EditorInfo.TYPE_TEXT_FLAG_CAP_CHARACTERS)) != 0) {
            caps = ic.getCursorCapsMode(ei.inputType) != 0;
        }
        keyboard.setAutoShift(caps);
        updateAquosStatus();
    }

    @Override
    public void onKey(int code) {
        if (code != Native.KEY_SPACE) cancelCloud();
        finishEnter(pendingEnter, null);
        // Right after committing a reading with letters left in it (とーkん):
        // edit the reading again instead of deleting ん.
        if (code == Native.KEY_BACKSPACE && !english && !composing && undoTarget != null && ctx != 0
                && Native.backspaceReopens(ctx) && takeBack(true)) {
            updateKeys();
            return;
        }
        clearUndo();
        if (!english && engine()) {
            // A new reading: the text before it is the model's context
            // (it changes with every commit and caret move).
            if (!composing) {
                syncLeftContext();
            }
            if (code == Native.KEY_ENTER && deferEnter()) return;
            String s = Native.key(ctx, code);
            if (s != null) {
                apply(s);
                return;
            }
        }
        direct(code);
        updateKeys();
    }

    private static final class UndoTarget {
        final String text;
        final int end;

        UndoTarget(String text, int end) {
            this.text = text;
            this.end = end;
        }
    }

    private void clearUndo() {
        undoTarget = null;
        if (keyboard != null) keyboard.setUndoAvailable(false);
        setUndoButtonVisible(false);
    }

    /** Returns the absolute UTF-16 caret offset if this exact text precedes it. */
    private static int commitEnd(InputConnection ic, String text) {
        if (ic == null) return -1;
        ExtractedTextRequest request = new ExtractedTextRequest();
        request.hintMaxChars = Math.max(256, text.length());
        ExtractedText extracted = ic.getExtractedText(request, 0);
        if (extracted == null || extracted.text == null || extracted.startOffset < 0) return -1;
        int end = extracted.selectionEnd;
        if (extracted.selectionStart != end || end < text.length()
                || end > extracted.text.length()) return -1;
        return android.text.TextUtils.equals(
                extracted.text.subSequence(end - text.length(), end), text)
                ? extracted.startOffset + end : -1;
    }

    @Override
    public void onUndo() {
        takeBack(false);
    }

    /**
     * Replaces the last commit with its reading, if the editor still has it
     * before the caret: as it was, or without its last key (`reopen`).
     */
    private boolean takeBack(boolean reopen) {
        UndoTarget target = undoTarget;
        clearUndo();
        InputConnection ic = getCurrentInputConnection();
        if (target == null || ctx == 0 || privateField || composing
                || commitEnd(ic, target.text) != target.end) return false;
        String snapshot = reopen ? Native.reopenCommit(ctx, target.text) : Native.undoCommit(ctx, target.text);
        return snapshot != null && apply(Native.State.parse(snapshot), ic, target);
    }

    /** What the key does without the IME. */
    private void direct(int code) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        switch (code) {
            case Native.KEY_BACKSPACE:
                CharSequence sel = ic.getSelectedText(0);
                if (sel != null && sel.length() > 0) {
                    ic.commitText("", 1);
                } else {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
                }
                break;
            case Native.KEY_ENTER:
                int action = enterAction();
                if (action != EditorInfo.IME_ACTION_NONE) {
                    ic.performEditorAction(action);
                } else {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
                }
                break;
            case Native.KEY_HALF_SPACE:
                ic.commitText(" ", 1);
                lastSpace = 0;
                break;
            case Native.KEY_SPACE: {
                // English: a second space right after a word ends the
                // sentence (". "), as on common keyboards.
                long now = android.os.SystemClock.uptimeMillis();
                CharSequence before = english && now - lastSpace < 700
                        ? ic.getTextBeforeCursor(2, 0) : null;
                if (before != null && before.length() == 2 && before.charAt(1) == ' '
                        && Character.isLetterOrDigit(before.charAt(0))) {
                    ic.beginBatchEdit();
                    ic.deleteSurroundingText(1, 0);
                    ic.commitText(". ", 1);
                    ic.endBatchEdit();
                    lastSpace = 0;
                } else {
                    ic.commitText(" ", 1);
                    lastSpace = now;
                }
                break;
            }
            case Native.KEY_LEFT:
            case Native.KEY_RIGHT:
                moveCaret(ic, code == Native.KEY_RIGHT);
                break;
            case Native.KEY_UP:
            case Native.KEY_DOWN:
                moveCaretVertically(ic, code == Native.KEY_DOWN);
                break;
            case Native.KEY_ESCAPE:
                break;
            default:
                if (code >= 0) ic.commitText(new String(Character.toChars(code & ~Native.SHIFTED)), 1);
        }
    }

    /**
     * Moves the caret one character. Arrow key events would move the focus
     * to another view at either end of the text, so the caret is set
     * directly when the editor reports its text.
     */
    private void moveCaret(InputConnection ic, boolean right) {
        ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
        if (et == null || et.text == null || et.selectionStart < 0) {
            sendDownUpKeyEvents(right ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
            return;
        }
        CharSequence t = et.text;
        int start = Math.min(et.selectionStart, et.selectionEnd);
        int end = Math.max(et.selectionStart, et.selectionEnd);
        int pos;
        if (start != end) {
            // A selection collapses to the side of the arrow.
            pos = right ? end : start;
        } else if (right) {
            if (end >= t.length()) return;
            pos = end + Character.charCount(Character.codePointAt(t, end));
        } else {
            if (start <= 0) return;
            pos = start - Character.charCount(Character.codePointBefore(t, start));
        }
        pos += et.startOffset;
        ic.setSelection(pos, pos);
    }

    /**
     * Moves the caret one line in a multi-line editor, which knows its line
     * layout. Single-line fields and the text ends get nothing: there a DPAD
     * key would jump to the start or end, or move the focus to another view.
     */
    private void moveCaretVertically(InputConnection ic, boolean down) {
        EditorInfo info = getCurrentInputEditorInfo();
        if (info == null || (info.inputType & EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE) == 0) return;
        ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
        if (et == null || et.text == null || et.selectionStart < 0) return;
        int caret = et.selectionEnd;
        if (down ? caret >= et.text.length() : et.startOffset + caret <= 0) return;
        sendDownUpKeyEvents(down ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP);
    }

    /** Shows a snapshot from the engine. */
    private void apply(String snapshot) {
        if (snapshot == null) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) apply(Native.State.parse(snapshot), ic, null);
    }

    /** Returns false when the editor refused to replace `replace`, changing nothing. */
    private boolean apply(Native.State st, InputConnection ic, UndoTarget replace) {
        zlLive = st.zlLive;
        zlSurface = st.zlSurface == null ? "" : st.zlSurface;
        lastPreedit = st.preedit == null ? "" : st.preedit;
        ic.beginBatchEdit();
        if (replace != null && !ic.setComposingRegion(replace.end - replace.text.length(), replace.end)) {
            Native.reset(ctx);
            ic.endBatchEdit();
            return false;
        }
        boolean committed = !st.commit.isEmpty() && ic.commitText(st.commit, 1);
        if (st.preedit.isEmpty()) {
            if (composing && st.commit.isEmpty()) ic.commitText("", 1);
            composing = false;
        } else {
            if (!composing) compositionSeen = false;
            SpannableString text = new SpannableString(st.preedit);
            for (int[] span : st.spans) {
                int a = Math.max(0, Math.min(span[0], st.preedit.length()));
                int b = Math.max(a, Math.min(span[1], st.preedit.length()));
                if (a == b) continue;
                text.setSpan(new UnderlineSpan(), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (span[2] == 2) {
                    text.setSpan(new BackgroundColorSpan(currentTheme().focus), a, b,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            if (st.spans.length == 0) {
                text.setSpan(new UnderlineSpan(), 0, st.preedit.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (!ic.setComposingText(text, 1) && replace != null) {
                ic.finishComposingText();
                Native.reset(ctx);
                ic.endBatchEdit();
                return false;
            }
            composing = true;
            // The caret inside the reading (moved with the arrow keys).
            int back = st.preedit.length() - Math.max(0, Math.min(st.caret, st.preedit.length()));
            if (back > 0) {
                ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
                if (et != null && et.selectionEnd >= 0) {
                    int pos = et.startOffset + et.selectionEnd - back;
                    ic.setSelection(pos, pos);
                }
            }
        }
        composingLength = st.preedit.length();
        if (composing) {
            long state = ((long) composingLength << 32)
                    | Math.max(0, Math.min(st.caret, composingLength));
            shown.addLast(state);
            // setComposingText leaves the caret at the end first.
            shown.addLast(((long) composingLength << 32) | composingLength);
            while (shown.size() > 32) shown.removeFirst();
        }
        ic.endBatchEdit();
        if (committed && st.undoable && !effectivePrivate()) {
            int end = commitEnd(ic, st.commit);
            if (end >= 0) {
                undoTarget = new UndoTarget(st.commit, end);
                if (keyboard != null) keyboard.setUndoAvailable(true);
            }
        }
        showCandidates(st.candidates, st.selected, st.suggestions);
        updateKeys();
        requestLive();
        return true;
    }

    private String cloudReading() {
        return cloudEnabled && !privateField && !english && composing && ctx != 0
                && pendingEnter == null && !clipboardOpen && !emojiOpen
                ? Native.cloudReading(ctx) : null;
    }

    private void updateCloudButton() {
        if (cloudButton == null) return;
        boolean visible = cloudReading() != null;
        int visibility = visible ? View.VISIBLE : View.GONE;
        if (cloudButton.getVisibility() != visibility) {
            cloudButton.setVisibility(visibility);
            int adjacentWidth = dp(visible ? 36 : 48);
            for (View neighbor : new View[]{expandButton, clipboardButton}) {
                ViewGroup.LayoutParams params = neighbor.getLayoutParams();
                params.width = adjacentWidth;
                neighbor.setLayoutParams(params);
            }
        }
        boolean searching = cloudLookup != null;
        cloudButton.setEnabled(!searching);
        cloudButton.setAlpha(searching ? 0.5f : 1f);
        cloudButton.setContentDescription(searching ? "クラウド候補を検索中" : "クラウド候補を検索");
    }

    private void cancelCloud() {
        cloudRequestId++;
        if (cloudLookup != null) {
            cloudLookup.cancel(true);
            cloudLookup = null;
            updateCloudButton();
        }
    }

    private void requestCloud() {
        String reading = cloudReading();
        if (reading == null || cloudLookup != null || getCurrentInputConnection() == null) return;
        long requestId = ++cloudRequestId;
        boolean google = Prefs.flag(this, Prefs.GOOGLE_CLOUD, false);
        boolean simeji = Prefs.flag(this, Prefs.SIMEJI_CLOUD, false);
        cloudLookup = cloudWorker.submit(() -> {
            if (requestId != cloudRequestId) return;
            // Conversions first, then kaomoji. A lookup that fails leaves
            // the other's candidates; null means every lookup failed.
            java.util.LinkedHashSet<String> words = new java.util.LinkedHashSet<>();
            boolean answered = false;
            if (google) {
                try {
                    addItems(words, CloudCandidates.GOOGLE.lookup(reading));
                    answered = true;
                } catch (java.io.IOException | org.json.JSONException error) {
                    Log.d(TAG, "Google lookup failed: " + error.getClass().getSimpleName());
                }
            }
            if (requestId != cloudRequestId) return;
            if (simeji) {
                try {
                    addItems(words, CloudCandidates.SIMEJI.lookup(reading));
                    answered = true;
                } catch (java.io.IOException | org.json.JSONException error) {
                    Log.d(TAG, "Simeji lookup failed: " + error.getClass().getSimpleName());
                }
            }
            String result = answered ? String.join(CLOUD_SEPARATOR, words) : null;
            main.post(() -> publishCloud(requestId, reading, result));
        });
        updateCloudButton();
    }

    /** Separates the candidates a cloud lookup returns (U+001E). */
    private static final String CLOUD_SEPARATOR = "\u001e";

    private static void addItems(java.util.Set<String> words, String items) {
        if (items == null || items.isEmpty()) return;
        for (String item : items.split(CLOUD_SEPARATOR)) {
            if (!item.isEmpty()) words.add(item);
        }
    }

    private void publishCloud(long requestId, String reading, String result) {
        if (requestId != cloudRequestId) return;
        cloudLookup = null;
        updateCloudButton();
        if (!reading.equals(cloudReading())) return;
        if (result == null || result.isEmpty()) {
            Toast.makeText(this, result == null ? "クラウド候補を取得できませんでした"
                    : "クラウド候補が見つかりませんでした", Toast.LENGTH_SHORT).show();
            return;
        }
        String snapshot = Native.applyCloud(ctx, reading, result);
        if (snapshot != null) {
            Native.State state = Native.State.parse(snapshot);
            candidatesExpanded = true;
            showCandidates(state.candidates, state.selected, state.suggestions);
        }
    }

    private View iconButton(java.util.function.IntSupplier icon, String label, Runnable action) {
        Icons icons = new Icons();
        android.graphics.RectF bounds = new android.graphics.RectF();
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        View button = new View(this) {
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                bounds.set(0, 0, getWidth(), getHeight());
                int glyph = icon.getAsInt();
                if (glyph == Icons.CLOUD) {
                    paint.setColor(theme.specialKey);
                    canvas.drawRoundRect(bounds.centerX() - dp(14), bounds.centerY() - dp(18),
                            bounds.centerX() + dp(14), bounds.centerY() + dp(18), dp(12), dp(12), paint);
                }
                icons.draw(canvas, glyph, bounds, dp(22), glyph == Icons.CLOUD ? theme.text : theme.subText);
            }

            @Override public CharSequence getAccessibilityClassName() {
                return android.widget.Button.class.getName();
            }
        };
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setFocusable(true);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void updatePanelVisibility() {
        if (aquosUi()) {
            updateAquosOverlay();
            return;
        }
        if (keyboard == null) return;
        boolean panel = clipboardOpen || candidatesExpanded || emojiOpen;
        updateCloudButton();
        keyboard.setVisibility(panel ? View.INVISIBLE : View.VISIBLE);
        candidateScroll.setVisibility(panel ? View.GONE : View.VISIBLE);
        expandedScroll.setVisibility(candidatesExpanded ? View.VISIBLE : View.GONE);
        if (!clipboardOpen && clipboardPanel.getVisibility() == View.VISIBLE) clipboardPanel.close();
        clipboardPanel.setVisibility(clipboardOpen ? View.VISIBLE : View.GONE);
        if (!emojiOpen && emojiPanel.getVisibility() == View.VISIBLE) emojiPanel.close();
        emojiPanel.setVisibility(emojiOpen ? View.VISIBLE : View.GONE);
        // The emoji panel has its own key back to the letters.
        toolbarRow.setVisibility(emojiOpen ? View.GONE : View.VISIBLE);
        panelTitle.setVisibility(panel ? View.VISIBLE : View.GONE);
        panelTitle.setText(emojiOpen ? "絵文字" : clipboardOpen ? "クリップボード" : "候補一覧");
        panelTitle.setTextColor(theme.text);
        setUndoButtonVisible(!panel && undoTarget != null);
        expandButton.setVisibility(!clipboardOpen && !emojiOpen && candidateItems.length > 1
                ? View.VISIBLE : View.GONE);
        String expandLabel = candidatesExpanded ? "候補を閉じる" : "候補を展開";
        expandButton.setContentDescription(expandLabel);
        expandButton.setTooltipText(expandLabel);
        expandButton.invalidate();
        String clipboardLabel = clipboardOpen || emojiOpen ? "キーボードに戻る" : "クリップボード";
        clipboardButton.setContentDescription(clipboardLabel);
        clipboardButton.setTooltipText(clipboardLabel);
        clipboardButton.invalidate();
    }

    /**
     * AQUOSケータイ3 fork: the emoji / symbol picker and the clipboard panel
     * replace the compact panel area (fixed height so the inner grid and its
     * weighted ScrollView lay out correctly) and are driven with D-pad +
     * Center + Back, never requiring touch.
     */
    private void updateAquosOverlay() {
        if (aquosBoard == null) return;
        boolean overlay = emojiOpen || clipboardOpen;
        ViewGroup.LayoutParams lp = aquosBoard.getLayoutParams();
        int wantH = overlay ? dp(landscape() ? 200 : 248) : ViewGroup.LayoutParams.WRAP_CONTENT;
        if (lp != null && lp.height != wantH) {
            lp.height = wantH;
            aquosBoard.setLayoutParams(lp);
        }
        aquosBoard.setVisibility(overlay ? View.VISIBLE : View.GONE);
        if (aquosPanel != null) aquosPanel.setVisibility(overlay ? View.GONE : View.VISIBLE);
        if (keyboard != null) keyboard.setVisibility(View.GONE);
        if (expandedScroll != null) expandedScroll.setVisibility(View.GONE);
        if (emojiPanel != null) emojiPanel.setVisibility(emojiOpen ? View.VISIBLE : View.GONE);
        if (clipboardPanel != null) {
            if (!clipboardOpen && clipboardPanel.getVisibility() == View.VISIBLE) clipboardPanel.close();
            clipboardPanel.setVisibility(clipboardOpen ? View.VISIBLE : View.GONE);
        }
        if (toolbarRow != null) toolbarRow.setVisibility(View.GONE);
        if (panelTitle != null) panelTitle.setVisibility(View.GONE);
        if (aquosStatus != null) updateAquosStatus();
        if (postLayoutRequest != null) postLayoutRequest.run();
    }

    /** Request a relayout after the compact panel or overlay changes height. */
    private Runnable postLayoutRequest = () -> {
        if (inputRoot != null) inputRoot.post(inputRoot::requestLayout);
    };

    private final View.OnClickListener candidateClickListener = v -> {
        Object tag = v.getTag();
        if (tag instanceof Integer) {
            cancelCloud();
            if (ctx != 0) apply(Native.select(ctx, (Integer) tag));
        }
    };

    private void renderExpandedCandidates() {
        expandedCandidates.removeAllViews();
        for (int i = 0; i < candidateItems.length; i++) {
            expandedCandidates.addView(candidateView(i, true));
        }
    }

    private void styleStripCandidate(TextView view, int index, boolean isSelected, Theme t) {
        view.setTag(index);
        view.setText(candidateItems[index]);
        view.setTextColor(t.text);
        if (isSelected) {
            view.setBackgroundColor(t.focus);
        } else {
            view.setBackground(null);
        }
        view.setTypeface(displayFont, isSelected ? Typeface.BOLD : Typeface.NORMAL);
    }

    private TextView candidateView(int index, boolean expanded) {
        Theme t = currentTheme();
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(dp(44));
        view.setPadding(dp(12), 0, dp(12), 0);
        view.setOnClickListener(candidateClickListener);
        if (expanded) {
            view.setTag(index);
            view.setText(candidateItems[index]);
            view.setTextColor(t.text);
            view.setMinHeight(dp(44));
            view.setMaxLines(2);
            view.setEllipsize(android.text.TextUtils.TruncateAt.END);
            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(dp(8));
            background.setColor(index == selectedCandidate ? t.focus : t.key);
            view.setBackground(background);
            view.setTypeface(displayFont, index == selectedCandidate ? Typeface.BOLD : Typeface.NORMAL);
        } else {
            styleStripCandidate(view, index, index == selectedCandidate, t);
        }
        return view;
    }

    private static void detach(View view) {
        if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
    }

    private void setUndoButtonVisible(boolean visible) {
        if (undoButton == null) return;
        undoButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        centerClipSlot();
    }

    private void centerClipSlot() {
        if (clipSlot == null) return;
        // Balance the settings button against the clipboard and optional undo buttons.
        int endWidth = dp(TOOLBAR_BUTTON_DP) * (undoButton.getVisibility() == View.VISIBLE ? 2 : 1);
        int difference = endWidth - dp(SETTINGS_BUTTON_DP);
        clipSlot.setPaddingRelative(Math.max(0, difference), 0, Math.max(0, -difference), 0);
    }

    /** Shows the settings button and the clip chip again while nothing is typed. */
    private void refreshIdleToolbar() {
        if (aquosUi()) {
            renderAquosPanel();
            return;
        }
        if (hidingInput || candidateRow == null || candidateItems.length != 0) return;
        populateCandidateRow(candidateRow, candidateScroll, candidateItems, -1, true, false, -1);
    }

    private void populateCandidateRow(LinearLayout row, HorizontalScrollView scroll,
                                      String[] items, int selected, boolean showSettingsWhenEmpty,
                                      boolean newItems, int prevSelected) {
        if (row == null || scroll == null) return;
        Theme t = currentTheme();
        if (items.length == 0) {
            if (showSettingsWhenEmpty) {
                if (settingsGearButton == null) {
                    settingsGearButton = iconButton(() -> Icons.SETTINGS, "設定", () -> {
                        android.content.Intent i = new android.content.Intent(this, SettingsActivity.class);
                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    });
                }
                View chip = clipChip == null || composing ? null : clipChip.view(t);
                if (row.getChildCount() != (chip == null ? 1 : 2) || row.getChildAt(0) != settingsGearButton) {
                    row.removeAllViews();
                    detach(settingsGearButton);
                    row.addView(settingsGearButton, new LinearLayout.LayoutParams(
                            dp(SETTINGS_BUTTON_DP), ViewGroup.LayoutParams.MATCH_PARENT));
                    if (chip != null) {
                        if (clipSlot == null) {
                            clipSlot = new FrameLayout(this);
                            centerClipSlot();
                        }
                        detach(clipSlot);
                        // Between the settings and clipboard buttons, centered.
                        row.addView(clipSlot, new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
                    }
                }
                if (chip != null && chip.getParent() != clipSlot) {
                    detach(chip);
                    clipSlot.addView(chip, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT,
                            Gravity.CENTER));
                }
            } else if (row.getChildCount() > 0) {
                row.removeAllViews();
            }
            scroll.scrollTo(0, 0);
            return;
        }
        int wantedChildren = items.length * 2 - 1;
        if (!newItems && row.getChildCount() == wantedChildren) {
            if (prevSelected >= 0 && prevSelected < items.length && prevSelected != selected) {
                View prevView = row.getChildAt(prevSelected * 2);
                if (prevView instanceof TextView) {
                    prevView.setBackground(null);
                    ((TextView) prevView).setTypeface(displayFont, Typeface.NORMAL);
                }
            }
            if (selected >= 0 && selected < items.length && selected != prevSelected) {
                View selView = row.getChildAt(selected * 2);
                if (selView instanceof TextView) {
                    selView.setBackgroundColor(t.focus);
                    ((TextView) selView).setTypeface(displayFont, Typeface.BOLD);
                }
            }
        } else {
            // The settings button and the clip chip give way to candidates.
            if (row.getChildCount() > 0 && row.getChildAt(0) == settingsGearButton) {
                row.removeAllViews();
            }
            int currentCount = row.getChildCount();
            if (currentCount > wantedChildren) {
                row.removeViews(wantedChildren, currentCount - wantedChildren);
            }
            for (int i = 0; i < items.length; i++) {
                int viewIdx = i * 2;
                if (viewIdx < row.getChildCount() && row.getChildAt(viewIdx) instanceof TextView) {
                    styleStripCandidate((TextView) row.getChildAt(viewIdx), i, i == selected, t);
                } else {
                    row.addView(candidateView(i, false), new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                if (i + 1 < items.length) {
                    int sepIdx = viewIdx + 1;
                    if (sepIdx < row.getChildCount()) {
                        row.getChildAt(sepIdx).setBackgroundColor(t.specialKey);
                    } else {
                        View sep = new View(this);
                        sep.setBackgroundColor(t.specialKey);
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(1), dp(20));
                        lp.gravity = Gravity.CENTER_VERTICAL;
                        row.addView(sep, lp);
                    }
                }
            }
        }
        if (selected >= 0) {
            final int target = selected * 2;
            main.post(() -> {
                if (target < row.getChildCount()) {
                    View v = row.getChildAt(target);
                    scroll.smoothScrollTo(Math.max(0, v.getLeft() - dp(40)), 0);
                }
            });
        } else {
            scroll.scrollTo(0, 0);
        }
    }

    private void showCandidates(String[] items, int selected, boolean suggestions) {
        boolean newItems = !java.util.Arrays.equals(candidateItems, items);
        int prevSelected = selectedCandidate;
        candidateItems = items;
        selectedCandidate = selected;
        if (hidingInput) return;
        if (newItems) {
            aquosSel = selected >= 0 ? selected : (items.length > 0 ? 0 : -1);
        } else if (selected >= 0 && selected != prevSelected) {
            aquosSel = selected;
        } else if (aquosSel >= items.length) {
            aquosSel = items.length > 0 ? items.length - 1 : -1;
        }
        if (items.length == 0) {
            aquosSel = -1;
            aquosPageStart = 0;
        }
        if (items.length <= 1) candidatesExpanded = false;
        if (aquosUi()) {
            // Compact flip-phone panel: N-row candidate area at the bottom.
            renderAquosPanel();
            return;
        }
        if (candidateRow != null) {
            updatePanelVisibility();
            if (candidatesExpanded) {
                renderExpandedCandidates();
                if (newItems) expandedScroll.scrollTo(0, 0);
            }
            populateCandidateRow(candidateRow, candidateScroll, items, selected, true, newItems, prevSelected);
        }
        if (hardwareCandidates) {
            showFloatingCandidates();
            // Without soft keys, hiding the list keeps the window, so the
            // navigation bar and the app's layout stay as they are while words
            // are committed. When the soft keys can show (after Back, or set to
            // show with a hardware keyboard), close it: the app does not ask
            // again for a window it counts as shown, so tapping the field
            // would not bring the keys back.
            if (items.length == 0 && softKeysShown()) closeFloatingWindow();
        } else if (items.length > 0 && (!isShowInputRequested() || !softKeysShown())) {
            // Float the candidates next to the text in the input window, so
            // Android's IME insets controller shows its surface even with no
            // soft keys. With a hardware keyboard the window may already be up
            // and empty (onShowInputRequested): show them in it.
            hardwareCandidates = true;
            setInputLayout();
            requestCursorPosition();
            if (!isShowInputRequested()) {
                floatingShowRequested = true;
                requestShowSelfCompat();
            }
            updateInputViewShown();
            showFloatingCandidates();
        }
    }
}
