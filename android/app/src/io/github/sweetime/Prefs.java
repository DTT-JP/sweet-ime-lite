package io.github.sweetime;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Settings: the keyboard's own (SharedPreferences) and the engine's
 * (config.toml under the app's files, the same format as on the desktop).
 */
final class Prefs {
    static final String HAPTIC = "haptic";
    static final String SOUND = "sound";
    static final String KANA_FLICK = "kana_flick";
    static final String KANA_FLICK_BRACKETS = "kana_flick_brackets";
    static final String ENGLISH_FLICK = "english_flick";
    static final String NUMBER_ROW = "number_row";
    static final String KEY_SYMBOLS = "key_symbols";
    static final String NUMBER_PAD = "number_pad";
    static final String KEY_PREVIEW = "key_preview";
    /** Whether keys are drawn on a filled, shadowed background (#341). */
    static final String KEY_BORDERS = "key_borders";
    static final String SIMEJI_CLOUD = "simeji_cloud";
    static final String GOOGLE_CLOUD = "google_cloud";
    /** The old height choice (0 low, 1 standard, 2 high), read for the defaults below. */
    static final String KEY_HEIGHT = "key_height";
    /** Row height in dp of the QWERTY and other non-flick pages. */
    static final String KEY_HEIGHT_DP = "key_height_dp";
    /** Row height in dp of the 12-key flick pages. */
    static final String FLICK_KEY_HEIGHT_DP = "flick_key_height_dp";
    /** Keep the total keyboard height constant across layouts and pages (#395). */
    static final String FIXED_HEIGHT = "fixed_keyboard_height";
    /** Total keyboard height in dp when {@link #FIXED_HEIGHT} is enabled. */
    static final String TOTAL_HEIGHT_DP = "total_keyboard_height_dp";
    static final int MIN_KEY_HEIGHT_DP = 40;
    static final int MAX_KEY_HEIGHT_DP = 96;
    static final int MIN_TOTAL_HEIGHT_DP = MIN_KEY_HEIGHT_DP * 4 + 8;
    static final int MAX_TOTAL_HEIGHT_DP = MAX_KEY_HEIGHT_DP * 4 + 8;
    static final String PUNCTUATION_WIDTH = "punctuation_width";
    /** 0 system, 1 light, 2 dark. */
    static final String THEME = "theme";
    static final String FONT = "font";
    static final String FONT_FILE_NAME = "font_file_name";
    /**
     * AQUOSケータイ3 keypad input: 0 = ケータイ入力 (multi-tap), 1 = ポベル入力
     * (2-touch), 2 = normal hardware keys. Same codes as crates/android
     * Layout (0 Keta, 1 Pager, 2 Off). Default 0 (ケータイ入力) on this fork.
     */
    static final String AQUOS_KEYPAD = "aquos_keypad";
    /** Candidate rows shown in the flip-phone panel: 1..4 (default 3). */
    static final String AQUOS_ROWS = "aquos_candidate_rows";
    /** Input mode a field starts in: 0 あ漢, 1 あいう, 2 アイウ, 3 ｱｲｳ, 4 abc, 5 ａｂｃ, 6 123, 7 １２３, 8 記号, 9 ABC, 10 ＡＢＣ. */
    static final String AQUOS_DEFAULT_MODE = "aquos_default_mode";
    /** Long press on the clear key clears the whole composing text (default off: continuous repeat delete). */
    static final String AQUOS_CLEAR_LONG_ALL = "aquos_clear_long_all";
    /** Key-code inspector: show/toast every hardware key code (default off). */
    static final String AQUOS_KEYCODE_LOG = "aquos_keycode_log";
    /** Extra key code treated as the 「文字」 key (0 = automatic). */
    static final String AQUOS_LANG_KEY = "aquos_lang_keycode";
    /** Candidate text size in the panel: 0 small, 1 medium, 2 large. */
    static final String AQUOS_FONT_SIZE = "aquos_candidate_font_size";
    /** Diagnostics shown on Settings [#] このアプリについて・診断. */
    static final String DIAG_SOFTKEY_SETTINGS = "diag_softkey_settings";
    static final String DIAG_SOFTKEY_IME = "diag_softkey_ime";
    static final String DIAG_LAST_KEY_SETTINGS = "diag_last_key_settings";
    static final String DIAG_LAST_KEY_IME = "diag_last_key_ime";
    /** Active dictionary profile id (see AssetCatalog; default "d7000"). */
    static final String ASSET_DICT_ID = "asset_dict_id";
    /** Active model profile id: "none", "xsmall192", "w3apf", "q8wte", "sweetzenz384" or "imported:<file>". */
    static final String ASSET_MODEL_ID = "asset_model_id";

    private Prefs() {}

    static SharedPreferences keyboard(Context c) {
        return c.getSharedPreferences("keyboard", Context.MODE_PRIVATE);
    }

    static boolean flag(Context c, String key, boolean def) {
        return keyboard(c).getBoolean(key, def);
    }

    static int number(Context c, String key, int def) {
        return keyboard(c).getInt(key, def);
    }

    /** 0 ケータイ入力, 1 ポベル入力, 2 通常. */
    static int aquosKeypad(Context c) {
        return Math.max(0, Math.min(2, number(c, AQUOS_KEYPAD, 0)));
    }

    static String aquosKeypadLabel(int layout) {
        return layout == 0 ? "ケータイ" : layout == 1 ? "ポケベル" : "通常";
    }

    /** Candidate rows of the bottom panel: default 3, allowed 1..4. */
    static int aquosCandidateRows(Context c) {
        return Math.max(1, Math.min(4, number(c, AQUOS_ROWS, 3)));
    }

    static int aquosDefaultMode(Context c) {
        int m = number(c, AQUOS_DEFAULT_MODE, 0);
        return m >= 0 && m <= 10 ? m : 0;
    }

    /** The mode label for the status bar / settings: あ漢, あいう, アイウ, ｱｲｳ, abc, ａｂｃ, 123, １２３, 記号, ABC, ＡＢＣ. */
    static String aquosModeLabel(int mode) {
        switch (mode) {
            case 1: return "あいう";
            case 2: return "アイウ";
            case 3: return "ｱｲｳ";
            case 4: return "abc";
            case 5: return "ａｂｃ";
            case 6: return "123";
            case 7: return "１２３";
            case 8: return "記号";
            case 9: return "ABC";
            case 10: return "ＡＢＣ";
            default: return "あ漢";
        }
    }

    static boolean aquosClearLongAll(Context c) {
        return flag(c, AQUOS_CLEAR_LONG_ALL, false);
    }

    static boolean aquosKeycodeLog(Context c) {
        return flag(c, AQUOS_KEYCODE_LOG, false);
    }

    static int aquosFontSize(Context c) {
        return Math.max(0, Math.min(2, number(c, AQUOS_FONT_SIZE, 1)));
    }

    static String aquosFontSizeLabel(int size) {
        return size == 0 ? "小" : size == 2 ? "大" : "中";
    }

    /** The row height the old three-way choice gave (Gboard-sized by default). */
    private static int legacyKeyHeightDp(Context c) {
        int choice = number(c, KEY_HEIGHT, 1);
        return choice == 0 ? 53 : choice == 2 ? 64 : 58;
    }

    static int keyHeightDp(Context c) {
        return clampKeyHeight(number(c, KEY_HEIGHT_DP, legacyKeyHeightDp(c)));
    }

    static int flickKeyHeightDp(Context c) {
        return clampKeyHeight(number(c, FLICK_KEY_HEIGHT_DP, legacyKeyHeightDp(c)));
    }

    static boolean fixedHeight(Context c) {
        return flag(c, FIXED_HEIGHT, false);
    }

    static int totalHeightDp(Context c) {
        int def = flickKeyHeightDp(c) * 4 + 8;
        return Math.max(MIN_TOTAL_HEIGHT_DP, Math.min(MAX_TOTAL_HEIGHT_DP, number(c, TOTAL_HEIGHT_DP, def)));
    }

    private static int clampKeyHeight(int dp) {
        return Math.max(MIN_KEY_HEIGHT_DP, Math.min(MAX_KEY_HEIGHT_DP, dp));
    }

    /** The comma and period the punctuation keys enter ("、。"). */
    static String punctuation(Context c) {
        String style = new Engine(c).value("punctuation_style");
        if ("fullwidth".equals(style)) return "，．";
        if ("japanese_comma".equals(style)) return "、．";
        if ("japanese_period".equals(style)) return "，。";
        return "、。";
    }

    /** Engine switches with values resolved by the Rust engine. */
    static final class Engine {
        static final String[][] SWITCHES = {
            {"zenzlite", "ZenzLite v2 文脈補正（軽量ニューラル）",
                "端末内の軽量ニューラルモデル（zenz-v3.1-xsmall を IQ4_XS 圧縮した約12.8MB）で、左の文脈から同音異義語や漢字の候補を並べ替えます。フルのAI変換モデルが入っているときはそちらを優先します。"},
            {"live_conversion", "ライブ変換", "打ちながら変換結果を表示します。確定は Enter。"},
            {"suggestions", "予測変換", "入力中に続きの候補を表示します。タップで確定。"},
            {"halfwidth_space", "常に半角スペースを入力", "空白を入力するときに半角にします。変換キーとしての動作は変わりません。"},
            {"learning", "学習", "選んだ候補を覚えて、次から優先します。"},
            {"private_mode", "プライベートモード",
                "学習・ユーザー辞書・クラウド候補・レポートを使わず、入力内容を保存しません。"},
            {"private_fields", "シークレット入力では学習しない",
                "パスワード欄やブラウザのシークレットタブでは、何も覚えません。"},
            {"english_words", "英単語の認識", "github や test のようにつづりで打った英単語を変換します。"},
            {"english_katakana", "英単語をカタカナで出す", "best → ベスト のように、外来語を先に出します。"},
            {"shift_one_word", "Shift の英字入力を1単語で戻す",
                "Shift で始めた英単語のあとに日本語が続くと、日本語入力に戻ります。"},
            {"dates", "日付と時刻", "きょう、いま などで日付や時刻を候補に出します。"},
            {"emoji", "絵文字と顔文字", "えがお、かお、:smile: などで絵文字や顔文字を候補に出します。"},
            {"calculator", "計算", "1+2= のように打つと計算結果を候補に出します。"},
        };

        private final File file;
        private Map<String, String> resolved;

        Engine(Context c) {
            file = new File(new File(c.getFilesDir(), "sweet-ime"), "config.toml");
            resolved = settings(Native.resolveEngineOptions(file.getPath()));
        }

        boolean get(String key) {
            return "on".equals(resolved.get(key));
        }

        String value(String key) {
            return resolved.get(key);
        }

        private static Map<String, String> settings(String text) {
            Map<String, String> values = new LinkedHashMap<>();
            if (text == null) return values;
            for (String line : text.split("\n")) {
                String setting = line.split("#", 2)[0].trim();
                int eq = setting.indexOf('=');
                if (eq >= 0) {
                    values.put(setting.substring(0, eq).trim(), setting.substring(eq + 1).trim());
                }
            }
            return values;
        }

        void save(String key, boolean on) throws IOException {
            save(key, on ? "on" : "off");
        }

        void save(String key, String value) throws IOException {
            if (!Native.setEngineOption(file.getPath(), key, value)) {
                throw new IOException("Could not save " + file.getName());
            }
            resolved = settings(Native.resolveEngineOptions(file.getPath()));
        }
    }
}

