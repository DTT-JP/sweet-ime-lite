package io.github.sweetime;

/** JNI bindings over the Rust engine (crates/android). */
final class Native {
    static {
        System.loadLibrary("sweet_android");
    }

    static final int KEY_BACKSPACE = -1;
    static final int KEY_ENTER = -2;
    static final int KEY_SPACE = -3;
    static final int KEY_LEFT = -4;
    static final int KEY_RIGHT = -5;
    static final int KEY_ESCAPE = -6;
    static final int KEY_EXPAND = -7;
    static final int KEY_KANA_VARIANT = -8;
    static final int KEY_HALF_SPACE = -9;
    static final int KEY_UP = -10;
    static final int KEY_DOWN = -11;
    static final int KEY_DELETE = -12;
    static final int KEY_TAB = -13;
    static final int KEY_HOME = -14;
    static final int KEY_END = -15;
    static final int KEY_PAGE_UP = -16;
    static final int KEY_PAGE_DOWN = -17;
    static final int KEY_SHRINK_SEGMENT = -18;
    static final int KEY_EXTEND_SEGMENT = -19;
    static final int KEY_TO_HIRAGANA = -20;
    static final int KEY_TO_KATAKANA = -21;
    static final int KEY_TO_HALF_KATAKANA = -22;
    static final int KEY_TO_FULL_ASCII = -23;
    static final int KEY_TO_HALF_ASCII = -24;
    static final int KEY_KANA_SMALL = -25;
    static final int KEY_KANA_VOICED = -26;
    static final int KEY_KANA_SEMI_VOICED = -27;
    /** Added to a letter typed with Shift. */
    static final int SHIFTED = 0x40000000;

    private Native() {}

    /** Loads the dictionary; per-user files go under filesDir. */
    static native boolean init(String dictPath, String filesDir);

    /** Resolves config.toml values using the engine defaults (migrating legacy config.txt). */
    static native String resolveEngineOptions(String path);

    /** Updates one engine option in config.toml. */
    static native boolean setEngineOption(String path, String key, String value);

    static native long create();

    static native void free(long ctx);

    /** Handles a key; null when the app should get it. Returns a snapshot. */
    static native String key(long ctx, int code);

    static native String symbol(long ctx, int code);

    static native String select(long ctx, int index);

    static native String undoCommit(long ctx, String committedText);
    /** Whether Backspace should take back the last commit without its last key (とーkん). */
    static native boolean backspaceReopens(long ctx);
    /** Backspace on such a commit, once the editor shows it before the caret. */
    static native String reopenCommit(long ctx, String committedText);

    static native String commitAll(long ctx);

    static native void reset(long ctx);

    static native void setLeftContext(long ctx, String text);

    /** Frees the converter's caches while the keyboard is hidden. */
    static native void releaseMemory();

    /** Reads the settings file again. */
    static native void reloadOptions(long ctx);

    /** Whether conversion candidates are shown. */
    static native boolean converting(long ctx);

    /** The live conversion to refine with zenz ("reading\u001fleft"), or null. */
    static native String liveRequest(long ctx);

    /** True while auto_low_load is switching live refinement off (busy system). */
    static native boolean liveLowLoadBlocked(long ctx);

    static native String cloudReading(long ctx);

    /** Adds cloud candidates for the same reading, separated by U+001E. */
    static native String applyCloud(long ctx, String reading, String items);

    /** Reading and context for a live conversion being confirmed with Enter. */
    static native String liveCommitRequest(long ctx);

    static native String commitRefinedLive(long ctx, String reading, String leftContext, String surface);

    /** The best conversion with the model; slow, for a background thread. */
    static native String refine(String reading, String leftContext);

    /** Stops a running {@link #refine}, which then returns null. */
    static native void cancelRefine();

    /** Shows a refined live conversion; null when nothing changed. */
    static native String applyLive(long ctx, String reading, String surface);

    /**
     * Converts a downloaded Hugging Face zenz model (its directory, or a .gguf
     * file); null on success, else the error.
     */
    static native String packZenz(String hfDir, String out);

    /** Whether conversion uses the zenz model now (loads or drops it as needed). */
    static native boolean zenzActive();
    /** Learn nothing in this field (a password or a private tab). */
    static native void setPrivate(long ctx, boolean on);
    /** Whether private mode is turned on in config.txt. */
    static native boolean privateMode(long ctx);
    /** Whether the field may contribute Alpha feedback (an ordinary text field). */
    static native void setFeedbackField(long ctx, boolean on, int inputType);
    /** Sends pending Alpha feedback without waiting for the batch window. */
    static native void feedbackFlush();
    /** The compiled-in Alpha feedback destination, or null when this build cannot send. */
    static native String feedbackEndpoint();
    static native boolean feedbackConsented(String path);
    /** Records consent to the current privacy policy; false if it cannot be saved. */
    static native boolean feedbackEnable(String path);
    /** The privacy policy version that consent covers. */
    static native int feedbackPolicyVersion();
    /** The URL of the privacy policy the consent screen links to. */
    static native String feedbackPolicyUrl();
    static native boolean feedbackDisable(String path);

    /** The Alpha feedback state for the debug menu, as lines of text. */
    static native String feedbackDebug(String consentPath);
    /** Sends the fixed test record (そうしんてすと → 送信テスト); false without consent. */
    static native boolean feedbackSendTest(String consentPath);

    /**
     * Posts one feedback batch and returns the HTTP status, or -1 if it
     * could not connect. Called by the engine on its worker thread, never on
     * the main thread.
     */
    @SuppressWarnings("unused")
    static int upload(String url, String body) {
        java.net.HttpURLConnection connection = null;
        try {
            java.net.URL target = new java.net.URL(url);
            if (!"https".equals(target.getProtocol())) return -1;
            connection = (java.net.HttpURLConnection) target.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            byte[] data = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(data.length);
            try (java.io.OutputStream out = connection.getOutputStream()) {
                out.write(data);
            }
            return connection.getResponseCode();
        } catch (Exception e) {
            android.util.Log.w("SweetIME", "Feedback upload failed: " + e.getClass().getSimpleName());
            return -1;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
    /** Registered readings and words, as tab-separated rows. */
    static native String userWords(String path);
    /** Adds, replaces or deletes a word. Returns null on success. */
    static native String updateUserWord(String path, String oldReading, String oldSurface,
                                        String reading, String surface, boolean remove);
    /** How many words the conversion history file holds. */
    static native int learnedCount(String path);
    /** Forgets the last {@code secs} seconds of learning, or all of it if 0; -1 on failure. */
    static native int forgetLearned(String path, long secs);

    /** Whether conversion currently uses the compact ZenzLite v2 neural reranker. */
    static native boolean zenzliteActive();

    // ---- v3 「辞書・モデル切替」 (SWDICT02 dictionaries + model profiles) ----
    /**
     * Applies a dictionary file (SWDICT01/SWDICT02) and a model file (.swz)
     * right away; {@code modelPath} empty means 「モデルなし」 (dictionary only).
     * Returns U+001F-separated fields: OK|FALLBACK|ERROR, dict path, model path,
     * zl|none, message.
     */
    static native String switchAssets(String dictPath, String modelPath, String filesDir);
    /** Active asset state: dict path, model path, zl|none, neural, zenzlite. */
    static native String assetsInfo();

    // ---- AQUOSケータイ3 keypad (ケータイ入力 / ポベル入力) ----
    static native long aquosCreate(int layout, int mode);
    static native void aquosFree(long handle);
    static native void aquosConfigure(long handle, int layout, int mode);
    /** Tells the keypad state machine whether the engine has composing text. */
    static native void aquosSetComposing(long handle, boolean on);
    static native String aquosKey(long handle, int key, long nowMs);
    static native String aquosTick(long handle, long nowMs);
    static native String aquosFlush(long handle);
    /** 12-key settings jump index (0..11 for 1 2 3 4 5 6 7 8 9 * 0 #), or -1. */
    static native int aquosJumpIndex(int keyCode);
    /** Phone keys (camera, TV, call, end call, volume, power) the IME must pass through. */
    static native boolean aquosPassThrough(int keyCode);
    /**
     * Cycles the voiced / semi-voiced / small / letter-case variant of one
     * character unit (は, ば, ﾊ, ﾊ\uFF9E, a ...). Returns
     * "index\u001fkind\u001ftext" (kind = kana / latin), or null when the
     * character has no variant. Used for `*` / `#` after the auto-commit
     * timeout fixed the pending character.
     */
    static native String aquosCycleVariant(String last, boolean forward);
    /** Whether an Android keycode acts as the 「文字」 (Shift) key (F3, SWITCH_CHARSET=95, LANGUAGE_SWITCH=204, or custom). */
    static native boolean aquosIsShiftKey(int keyCode, int custom);
    /** The kana reading being composed, or null when idle. */
    static native String readingKana(long handle);

    /** One keypad outcome (see crates/android/src/aquos.rs Outcome). */
    static final class Aquos {
        String action = "pass";
        String text = "";
        String finalize = "";
        String pending = "";
        int mode;
        int layout;
        boolean consumed;
        /** 12-key character-type menu selection 0..11, or -1 while closed. */
        int menu = -1;
        /** One-shot Shift armed (⇧ badge). */
        boolean shift;

        static Aquos parse(String s) {
            Aquos a = new Aquos();
            if (s == null) return a;
            String[] f = s.split("\u001f", -1);
            if (f.length < 7) return a;
            a.action = f[0];
            a.text = f[1];
            a.finalize = f[2];
            a.pending = f[3];
            a.mode = modeCode(f[4]);
            a.layout = layoutCode(f[5]);
            a.consumed = f[6].equals("1");
            if (f.length >= 8 && !f[7].isEmpty()) {
                try {
                    a.menu = Integer.parseInt(f[7]);
                } catch (NumberFormatException ignored) {
                    a.menu = -1;
                }
            }
            a.shift = f.length >= 9 && f[8].equals("1");
            return a;
        }

        static int modeCode(String id) {
            switch (id) {
                case "hiragana": return 1;
                case "katakana": return 2;
                case "half_katakana": return 3;
                case "alpha": return 4;
                case "full_alpha": return 5;
                case "digit": return 6;
                case "full_digit": return 7;
                case "symbol": return 8;
                case "alpha_upper": return 9;
                case "full_alpha_upper": return 10;
                default: return 0; // "kanji" (あ漢)
            }
        }

        static int layoutCode(String id) {
            switch (id) {
                case "pager": return 1;
                case "off": return 2;
                default: return 0;
            }
        }
    }

    /** Parses a snapshot (see Context::snapshot in crates/android). */
    static final class State {
        String commit = "";
        String preedit = "";
        int caret;
        int[][] spans = new int[0][];
        boolean suggestions;
        int selected = -1;
        String[] candidates = new String[0];
        boolean undoable;
        /** ZenzLite actually refined the current live conversion (from apply_live). */
        boolean zlLive;
        /** The surface ZenzLite produced for that live conversion. */
        String zlSurface = "";

        static State parse(String s) {
            State st = new State();
            if (s == null) return st;
            String[] f = s.split("\u001f", -1);
            if (f.length < 7) return st;
            try {
                st.commit = f[0];
                st.preedit = f[1];
                st.caret = Integer.parseInt(f[2]);
                if (!f[3].isEmpty()) {
                    String[] parts = f[3].split(";");
                    st.spans = new int[parts.length][];
                    for (int i = 0; i < parts.length; i++) {
                        String[] n = parts[i].split(",");
                        st.spans[i] = new int[] {
                            Integer.parseInt(n[0]), Integer.parseInt(n[1]), Integer.parseInt(n[2])
                        };
                    }
                }
                st.suggestions = f[4].equals("1");
                st.selected = Integer.parseInt(f[5]);
                st.candidates = f[6].isEmpty() ? new String[0] : f[6].split("\u001e", -1);
                st.undoable = f.length >= 8 && f[7].equals("1");
                st.zlLive = f.length >= 9 && f[8].equals("1");
                st.zlSurface = f.length >= 10 ? f[9] : "";
            } catch (RuntimeException ignored) {
                // A malformed snapshot (never produced by the current native
                // code) must not crash the IME: fall back to the empty state.
                return new State();
            }
            return st;
        }
    }
}
