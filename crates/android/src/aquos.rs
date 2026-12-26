//! AQUOSケータイ3 physical keypad input: ケータイ入力 (multi-tap) and
//! ポベル入力 (2-touch pager), with the finalized conflict-free keymap.
//!
//! The Java side owns the Android key events and feeds the keys here as small
//! integer codes. This module is a pure state machine (no engine, no Android),
//! so every rule is covered by host unit tests. The returned [`Outcome`]
//! tells the Java side what to do with the engine's composing reading or the
//! editor's direct (non-あ漢) preview:
//!
//! * In あ漢 mode (the default, code 0) every finalized character lives in the
//!   Sweet IME engine reading, so cycling a pending character means "replace
//!   the last character of the reading" (Backspace + the new character), and
//!   the engine handles kanji conversion.
//! * In every other mode (あいう / アイウ / ｱｲｳ / abc / ａｂｃ / 123 / １２３ /
//!   記号 / ABC / ＡＢＣ) the character is shown as an editor composing preview
//!   and committed as-is when it is finalized.
//!
//! # AQUOSケータイ3 (805SH/806SH) measured keycode table (#1061)
//!
//! * **Left soft = メール (F1=131)**; Right soft = インターネット (F2=132);
//!   文字 (Shift) = F3 (133); 決定 = DPAD_CENTER (23); 戻る/クリア = BACK (4);
//!   dial 0..9 = 7..16 (KEYCODE_0 is 7), * = 17, # = 18.
//! * **Camera / TV = F4 (134)**, **external display light = F9 (139)**, and
//!   **CALL = 5** (plus end call / volume / power / headset / TV / voice assist)
//!   belong to the phone OS: the IME must never consume them.
//!
//! # Finalized keymap
//!
//! * **`1 2 3 4 5 6 7 8 9 * 0 #` are 100 % text input while the 12-key
//!   character-type menu is closed.** S-Shoin measured rules (2026-12-25):
//!   - `*` cycles voiced/semi-voiced/small variants (and letter case):
//!     `は → ば → ぱ → は`, `つ → っ → づ → つ`. With nothing pending in
//!     ケータイ入力 it is 改行 (Enter) when there is no convertible character
//!     before the cursor; in ポケベル入力 a leading `*` does nothing. When the
//!     auto-commit timeout has already fixed the character, the Java side
//!     falls back to [`cycle_char_variant`] on the character before the cursor
//!     (`は` … pause … `*` → `ば` → `ぱ` → `は`), and the same helper cycles
//!     half-width kana with combining marks (`ﾊ` → `ﾊ\u{ff9e}` → `ﾊ\u{ff9f}` → `ﾊ`).
//!   - `#` is the punctuation loop of the current character type
//!     ([`punct_cycle`]; continuous taps advance and loop back to the first
//!     entry; a pending character of another kind is finalised first):
//!     - 全角かな系 (あ漢 / あいう / アイウ): `、` `。` `？` `！` `・` `　`
//!       ([`PUNCT_CYCLE`])
//!     - ｱｲｳ (half-width katakana): `､` `｡` `?` `!` `･` ` `
//!       ([`PUNCT_CYCLE_HALF_KANA`]; `?` `!` and the space are half-width too)
//!     - abc / ABC / 123 / 記号: `.` `,` `?` `!` `-` `_` ` `
//!       ([`PUNCT_CYCLE_HALF_ASCII`], all half-width)
//!     - ａｂｃ / ＡＢＣ / １２３: `．` `，` `？` `！` `－` `＿` `　`
//!       ([`PUNCT_CYCLE_FULL_ASCII`])
//!     In ポケベル入力 `#` is the same half-width loop in the half-width modes
//!     (ｱｲｳ / abc / ABC / 123 / 記号), and does nothing in the full-width modes
//!     (あ漢 / あいう / アイウ / ａｂｃ / ＡＢＣ / １２３) — the S-Shoin rule
//!     (`*` / `#` are never symbols in the full-width ポケベル matrix).
//!   Neither key is ever stolen for Shift or menus.
//! * **ポケベル入力 (2-touch)** uses the exact S-Shoin measured 10×10 matrix
//!   ([`PAGER_ROWS`]): rows 1〜5 / 7 / 9 → kana, row 6 / 7 / 8 → full-width
//!   Latin, symbols and emoji, rows 9 / 0 → full-width digits, `04` → `゛`,
//!   `05` → `゜` (the spacing voiced / semi-voiced marks emitted directly as
//!   characters, not combined with the previous kana), and `80` emits nothing.
//!   In the full-width modes (あ漢 / あいう / アイウ / ａｂｃ / ＡＢＣ) every
//!   ASCII-looking letter, digit or symbol is FULL-WIDTH. In the half-width
//!   modes (ｱｲｳ / abc / ABC / 123 / 記号) the matrix output is converted to
//!   half-width ([`pager_cell_output`]): ｱｲｳ yields half-width katakana with
//!   the combining `ﾞ` / `ﾟ` (か → ｶ, ゛ → ﾞ, so 21 04 → ｶﾞ), abc respects
//!   one-shot Shift (Ａ → a / A), ABC is always upper case, 123 yields ASCII
//!   digits and 記号 joins the ASCII symbols (`?` `!` `(` `)` `#` `_` …).
//! * **ケータイ入力 (multi-tap)** digit loops follow S-Shoin: `4` loops
//!   `たちつてとっ`, `8` loops `やゆよゃゅょ`, `0` loops `わをんゎー〜　`;
//!   `1 2 3 5 6 7 9` keep their plain kana rows.
//! * **Idle (no pending character, not composing):**
//!   - Left soft (メール / F1=131) short press → open the 12-key character-type menu.
//!     Long press (>= 600 ms) → open the IME quick menu (Java side).
//!   - Right soft (インターネット / F2=132) → emoji / symbol picker.
//!   - Center / Enter (DPAD_CENTER=23) → confirm (the Java side passes it on to the editor).
//!   - 「文字」 key (F3=133) → one-shot Shift toggle (`⇧` in the status bar; the next
//!     character in abc / ａｂｃ is upper case, then it clears).
//!   - Clear / Back (BACK=4) short press → delete 1 character; long press → continuous
//!     repeat delete (Java side; full clear only when the setting is on).
//!   - F4 (カメラ／テレビ), F9 (外画面点灯), CALL, EndCall, Volume, Power → OS pass-through.
//! * **Composing / Converting:**
//!   - Left soft key → neutral (no action, prevents accidental cancels).
//!   - Right soft key → 変換 (start conversion / next candidate, Java side).
//!   - Center → 確定 (commit the selected candidate / pending text).
//!   - D-pad → navigate the candidate grid / segments (Java side).
//!
//! # 12-key character-type menu (4×3, matching the physical keypad)
//!
//! ```text
//! [1] あいう   [2] アイウ   [3] ｱｲｳ
//! [4] あ漢     [5] abc      [6] ａｂｃ
//! [7] 123      [8] １２３   [9] 記号
//! [*] ABC      [0] ＡＢＣ   [#] 閉じる
//! ```
//!
//! While the menu is open the 12 keys pick an entry directly (`#` closes) and
//! the D-pad moves through the 4×3 grid; Center selects, Clear / Back / right
//! soft key close the menu without changing the mode.
//!
//! No heap allocations happen in the steady state: all groups are static
//! tables and the pending slot is a fixed-size enum.

/// Key codes sent from Java (`Native.aquosKey`).
pub const KEY_DIGIT_0: i32 = 0;
// 1..=9 are the digit keys themselves.
pub const KEY_STAR: i32 = 10;
pub const KEY_POUND: i32 = 11;
pub const KEY_RIGHT: i32 = 12;
pub const KEY_LEFT: i32 = 13;
pub const KEY_CENTER: i32 = 14;
pub const KEY_CLEAR: i32 = 15;
/// Cycles ケータイ → ポベル → 通常 (diagnostic / settings).
pub const KEY_LAYOUT: i32 = 16;
/// The 「文字」 key: one-shot Shift toggle.
pub const KEY_MODE: i32 = 17;
/// D-pad up/down inside the 12-key menu and quick menu.
pub const KEY_UP: i32 = 18;
pub const KEY_DOWN: i32 = 19;
/// Clear key held down when the "full clear on long press" setting is on.
pub const KEY_CLEAR_LONG: i32 = 20;
/// Left soft key, short press: open/close the 12-key character-type menu.
pub const KEY_SOFT_LEFT: i32 = 21;
/// Left soft key, long press: open the IME quick menu (Java side).
pub const KEY_SOFT_LEFT_LONG: i32 = 22;
/// Right soft key: emoji/symbol picker (idle) or 変換 (composing).
pub const KEY_SOFT_RIGHT: i32 = 23;

/// Auto-commit timeout after the last digit press (milliseconds).
/// 1200 ms matches the natural physical-keypad rhythm (は … *): with the
/// earlier 700 ms a short pause dropped the pending character before `*`.
pub const DEFAULT_TIMEOUT_MS: u64 = 1200;

/// Left soft key: holding it at least this long opens the quick menu instead
/// of the 12-key character-type menu.
pub const SOFT_LONG_MS: u64 = 600;

/// Left soft key press classification (short = character-type menu, long =
/// quick menu).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LeftSoftPress {
    Short,
    Long,
}

/// Classifies a left soft key press held for `held_ms` milliseconds.
pub fn left_soft_press(held_ms: u64) -> LeftSoftPress {
    if held_ms >= SOFT_LONG_MS {
        LeftSoftPress::Long
    } else {
        LeftSoftPress::Short
    }
}

/// One entry of the 12-key character-type menu, in physical keypad order
/// `1 2 3 4 5 6 7 8 9 * 0 #` (4 rows × 3 columns).
///
/// The tuple is `(key code, label, mode)`; `None` is the `#` 閉じる entry.
pub const MODE_MENU: [(i32, &str, Option<InputMode>); 12] = [
    (1, "あいう", Some(InputMode::Hiragana)),
    (2, "アイウ", Some(InputMode::Katakana)),
    (3, "ｱｲｳ", Some(InputMode::HalfKatakana)),
    (4, "あ漢", Some(InputMode::Kanji)),
    (5, "abc", Some(InputMode::Alpha)),
    (6, "ａｂｃ", Some(InputMode::FullAlpha)),
    (7, "123", Some(InputMode::Digit)),
    (8, "１２３", Some(InputMode::FullDigit)),
    (9, "記号", Some(InputMode::Symbol)),
    (KEY_STAR, "ABC", Some(InputMode::AlphaUpper)),
    (0, "ＡＢＣ", Some(InputMode::FullAlphaUpper)),
    (KEY_POUND, "閉じる", None),
];

/// Columns of the 12-key menu grid (4 rows × 3 columns).
pub const MODE_MENU_COLS: usize = 3;

/// Index of the menu entry selected by physical key `key`, if any.
pub fn menu_index_for_key(key: i32) -> Option<usize> {
    MODE_MENU.iter().position(|entry| entry.0 == key)
}

/// The authentic phone keypad jump badges used by the settings list, in
/// exact keypad order: `1 2 3 4 5 6 7 8 9 * 0 #`.
pub const JUMP_LABELS: [&str; 12] =
    ["1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"];

/// Maps an Android `KeyEvent.KEYCODE_*` to the 12-key settings jump index
/// (0..11 in [`JUMP_LABELS`] order), or -1 when the key is not one of the 12.
///
/// Android codes: KEYCODE_0 = 7, KEYCODE_1 = 8 .. KEYCODE_9 = 16,
/// KEYCODE_STAR = 17, KEYCODE_POUND = 18.
pub fn jump_index(android_keycode: i32) -> i32 {
    match android_keycode {
        8..=16 => android_keycode - 8,
        17 => 9,
        7 => 10,
        18 => 11,
        _ => -1,
    }
}

/// Keys that belong to the phone itself (AQUOSケータイ3 measured table:
/// F4=134 camera/TV, F9=139 external display light, CALL=5; plus end call,
/// volume, power, camera, headset, TV, voice assist). The IME must never
/// consume these: they pass straight through to Android.
pub fn os_passthrough_key(android_keycode: i32) -> bool {
    matches!(
        android_keycode,
        5   // KEYCODE_CALL (電話を繋ぐ／かける)
        | 6 // KEYCODE_ENDCALL
        | 24 // KEYCODE_VOLUME_UP
        | 25 // KEYCODE_VOLUME_DOWN
        | 26 // KEYCODE_POWER
        | 27 // KEYCODE_CAMERA
        | 79 // KEYCODE_HEADSETHOOK
        | 134 // KEYCODE_F4 (カメラ／テレビ)
        | 139 // KEYCODE_F9 (外画面点灯)
        | 170 // KEYCODE_TV
        | 177 // KEYCODE_TV_POWER
        | 178 // KEYCODE_TV_INPUT
        | 231 // KEYCODE_VOICE_ASSIST
    )
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum Layout {
    Keta = 0,
    Pager = 1,
    Off = 2,
}

impl Layout {
    pub fn id(self) -> &'static str {
        match self {
            Layout::Keta => "keta",
            Layout::Pager => "pager",
            Layout::Off => "off",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Layout::Keta => "ケータイ",
            Layout::Pager => "ポベル",
            Layout::Off => "通常",
        }
    }

    pub fn from_code(code: i32) -> Layout {
        match code {
            0 => Layout::Keta,
            1 => Layout::Pager,
            _ => Layout::Off,
        }
    }

    fn next(self) -> Layout {
        match self {
            Layout::Keta => Layout::Pager,
            Layout::Pager => Layout::Off,
            Layout::Off => Layout::Keta,
        }
    }
}

/// Character types of the 12-key menu. Codes match `Prefs.AQUOS_DEFAULT_MODE`
/// and `Native.Aquos.modeCode` on the Java side.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum InputMode {
    /// あ漢 (default): hiragana reading fed to the engine, kanji conversion.
    Kanji = 0,
    /// あいう: direct hiragana (no kanji conversion).
    Hiragana = 1,
    /// アイウ: direct full-width katakana.
    Katakana = 2,
    /// ｱｲｳ: direct half-width katakana (voiced `ｶﾞ` / semi-voiced `ﾊﾟ`).
    HalfKatakana = 3,
    /// abc: half-width Latin, respects one-shot Shift.
    Alpha = 4,
    /// ａｂｃ: full-width Latin, respects one-shot Shift.
    FullAlpha = 5,
    /// 123: half-width digits.
    Digit = 6,
    /// １２３: full-width digits.
    FullDigit = 7,
    /// 記号: symbols.
    Symbol = 8,
    /// ABC: half-width upper-case (caps lock style).
    AlphaUpper = 9,
    /// ＡＢＣ: full-width upper-case (caps lock style).
    FullAlphaUpper = 10,
}

impl InputMode {
    /// The default mode on this fork: あ漢 (kanji conversion).
    pub fn default_mode() -> InputMode {
        InputMode::Kanji
    }

    pub fn code(self) -> i32 {
        self as i32
    }

    pub fn id(self) -> &'static str {
        match self {
            InputMode::Kanji => "kanji",
            InputMode::Hiragana => "hiragana",
            InputMode::Katakana => "katakana",
            InputMode::HalfKatakana => "half_katakana",
            InputMode::Alpha => "alpha",
            InputMode::FullAlpha => "full_alpha",
            InputMode::Digit => "digit",
            InputMode::FullDigit => "full_digit",
            InputMode::Symbol => "symbol",
            InputMode::AlphaUpper => "alpha_upper",
            InputMode::FullAlphaUpper => "full_alpha_upper",
        }
    }

    /// Full name shown in menus and settings.
    pub fn label(self) -> &'static str {
        match self {
            InputMode::Kanji => "あ漢",
            InputMode::Hiragana => "あいう",
            InputMode::Katakana => "アイウ",
            InputMode::HalfKatakana => "ｱｲｳ",
            InputMode::Alpha => "abc",
            InputMode::FullAlpha => "ａｂｃ",
            InputMode::Digit => "123",
            InputMode::FullDigit => "１２３",
            InputMode::Symbol => "記号",
            InputMode::AlphaUpper => "ABC",
            InputMode::FullAlphaUpper => "ＡＢＣ",
        }
    }

    /// The short badge shown in the 1-line status bar.
    pub fn badge(self) -> &'static str {
        match self {
            InputMode::Kanji => "あ漢",
            InputMode::Hiragana => "あ",
            InputMode::Katakana => "ア",
            InputMode::HalfKatakana => "ｱ",
            InputMode::Alpha => "abc",
            InputMode::FullAlpha => "ａｂｃ",
            InputMode::Digit => "123",
            InputMode::FullDigit => "１２３",
            InputMode::Symbol => "記",
            InputMode::AlphaUpper => "ABC",
            InputMode::FullAlphaUpper => "ＡＢＣ",
        }
    }

    pub fn from_code(code: i32) -> InputMode {
        match code {
            1 => InputMode::Hiragana,
            2 => InputMode::Katakana,
            3 => InputMode::HalfKatakana,
            4 => InputMode::Alpha,
            5 => InputMode::FullAlpha,
            6 => InputMode::Digit,
            7 => InputMode::FullDigit,
            8 => InputMode::Symbol,
            9 => InputMode::AlphaUpper,
            10 => InputMode::FullAlphaUpper,
            _ => InputMode::Kanji,
        }
    }

    /// Whether the one-shot Shift key turns the next character upper case in
    /// this mode (abc and ａｂｃ; ABC / ＡＢＣ are always upper case).
    pub fn uses_shift(self) -> bool {
        matches!(self, InputMode::Alpha | InputMode::FullAlpha)
    }

    /// Index of this mode's entry in [`MODE_MENU`].
    pub fn menu_index(self) -> usize {
        MODE_MENU
            .iter()
            .position(|entry| entry.2 == Some(self))
            .unwrap_or(3)
    }
}

/// ケータイ入力 (multi-tap) hiragana rows, key 0..9 in phone order.
/// S-Shoin measured loops (2026-12-25):
/// - `4`: たちつてとっ
/// - `8`: やゆよゃゅょ
/// - `0`: わをんゎー〜　 (full-width space last)
/// - `1 2 3 5 6 7 9`: plain rows (あいうえお, かきくけこ, ...).
static HIRAGANA_ROWS: [&str; 10] = [
    "わをんゎー〜　", "あいうえお", "かきくけこ", "さしすせそ", "たちつてとっ", "なにぬねの",
    "はひふへほ", "まみむめも", "やゆよゃゅょ", "らりるれろ",
];

/// ケータイ入力 `#` punctuation loop (continuous taps, then loops back to `、`):
/// `#` → 、, `##` → 。, `###` → ？, `####` → ！, `#####` → ・,
/// `######` → 　 (full-width space), `#######` → 、 …
pub const PUNCT_CYCLE: [&str; 6] = ["、", "。", "？", "！", "・", "　"];

/// `#` punctuation loop for ｱｲｳ (half-width katakana): everything is
/// half-width, including `?` `!` and the space.
pub const PUNCT_CYCLE_HALF_KANA: [&str; 6] = ["､", "｡", "?", "!", "･", " "];

/// `#` punctuation loop for abc / ABC / 123 / 記号 (half-width ASCII set).
pub const PUNCT_CYCLE_HALF_ASCII: [&str; 7] = [".", ",", "?", "!", "-", "_", " "];

/// `#` punctuation loop for ａｂｃ / ＡＢＣ / １２３ (full-width ASCII set).
pub const PUNCT_CYCLE_FULL_ASCII: [&str; 7] = ["．", "，", "？", "！", "－", "＿", "　"];

/// The `#` punctuation loop of `mode` (see the constants above).
pub fn punct_cycle(mode: InputMode) -> &'static [&'static str] {
    match mode {
        InputMode::Kanji | InputMode::Hiragana | InputMode::Katakana => &PUNCT_CYCLE,
        InputMode::HalfKatakana => &PUNCT_CYCLE_HALF_KANA,
        InputMode::FullAlpha | InputMode::FullAlphaUpper | InputMode::FullDigit => {
            &PUNCT_CYCLE_FULL_ASCII
        }
        InputMode::Alpha | InputMode::AlphaUpper | InputMode::Digit | InputMode::Symbol => {
            &PUNCT_CYCLE_HALF_ASCII
        }
    }
}

/// Whether this character type asks for half-width output: in ポケベル入力 the
/// S-Shoin matrix cells are converted to half-width ([`pager_cell_output`])
/// and `#` is the half-width punctuation loop.
pub fn is_halfwidth_mode(mode: InputMode) -> bool {
    matches!(
        mode,
        InputMode::HalfKatakana
            | InputMode::Alpha
            | InputMode::AlphaUpper
            | InputMode::Digit
            | InputMode::Symbol
    )
}

/// S-Shoin measured ポケベル (2-touch) 10×10 matrix.
///
/// Row = first digit, and every row lists its ten columns in phone order
/// `1 2 3 4 5 6 7 8 9 0` (the same order as [`JUMP_LABELS`]). Every
/// ASCII-looking letter, digit and symbol is FULL-WIDTH.
///
/// |   | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 0 |
/// |---|---|---|---|---|---|---|---|---|---|---|
/// | 0 | わ | を | ん | ゛ | ゜ | ６ | ７ | ８ | ９ | ０ |
/// | 1 | あ | い | う | え | お | Ａ | Ｂ | Ｃ | Ｄ | Ｅ |
/// | 2 | か | き | く | け | こ | Ｆ | Ｇ | Ｈ | Ｉ | Ｊ |
/// | 3 | さ | し | す | せ | そ | Ｋ | Ｌ | Ｍ | Ｎ | Ｏ |
/// | 4 | た | ち | つ | て | と | Ｐ | Ｑ | Ｒ | Ｓ | Ｔ |
/// | 5 | な | に | ぬ | ね | の | Ｕ | Ｖ | Ｗ | Ｘ | Ｙ |
/// | 6 | は | ひ | ふ | へ | ほ | Ｚ | ？ | ！ | ー | ／ |
/// | 7 | ま | み | む | め | も | ￥ | ＆ | ⌚ | ☎ | ☕ |
/// | 8 | や | （ | ゆ | ） | よ | ＊ | ＃ | ＿ | ♥ | （無） |
/// | 9 | ら | り | る | れ | ろ | １ | ２ | ３ | ４ | ５ |
///
/// `'\0'` marks an empty cell: `80` emits nothing. `04` / `05` emit the
/// spacing marks `゛` (U+309B) / `゜` (U+309C) directly as characters (they are
/// not combined with the previous kana).
pub static PAGER_ROWS: [&str; 10] = [
    "わをん゛゜６７８９０",
    "あいうえおＡＢＣＤＥ",
    "かきくけこＦＧＨＩＪ",
    "さしすせそＫＬＭＮＯ",
    "たちつてとＰＱＲＳＴ",
    "なにぬねのＵＶＷＸＹ",
    "はひふへほＺ？！ー／",
    "まみむめも￥＆⌚☎☕",
    "や（ゆ）よ＊＃＿♥\0",
    "らりるれろ１２３４５",
];

/// Cell of the S-Shoin ポケベル matrix for the two-touch code `first` →
/// `second` (digits 1..=9, 0). `None` for the empty `80` cell.
fn pager_cell(first: u8, second: u8) -> Option<char> {
    let row = PAGER_ROWS[(first % 10) as usize];
    // Stored in phone order 1..9, 0: digit 0 is the 10th column (index 9).
    let col = if second == 0 { 9 } else { (second % 10) as usize - 1 };
    let ch = row.chars().nth(col)?;
    if ch == '\0' { None } else { Some(ch) }
}

/// One character of full-width ASCII (Ａ, ０, ？, ＿, …, U+FF01..U+FF5E) to its
/// half-width ASCII counterpart. The full-width space becomes an ASCII space,
/// `￥` (U+FFE5) becomes `¥` (U+00A5) and the spacing voiced / semi-voiced
/// marks `゛` / `゜` become the half-width combining `ﾞ` (U+FF9E) / `ﾟ` (U+FF9F).
/// Anything else is left as it is.
fn to_halfwidth_char(c: char) -> char {
    match c {
        '\u{3000}' => ' ',
        '\u{ff01}'..='\u{ff5e}' => char::from_u32(c as u32 - 0xfee0).unwrap_or(c),
        '￥' => '¥',
        '゛' => '\u{ff9e}',
        '゜' => '\u{ff9f}',
        _ => c,
    }
}

/// Hiragana / full-width katakana to the matching half-width katakana
/// (`あ` → `ｱ`, `カ` → `ｶ`, `ー` → `ｰ`). The spacing voiced marks `゛` / `゜`
/// become the half-width combining marks `ﾞ` (U+FF9E) / `ﾟ` (U+FF9F), so
/// `21` `04` on the ポケベル matrix yields `ｶﾞ` and `61` `05` yields `ﾊﾟ`.
fn halfwidth_katakana(c: char) -> Option<char> {
    Some(match c {
        'あ' | 'ア' => 'ｱ',
        'い' | 'イ' => 'ｲ',
        'う' | 'ウ' => 'ｳ',
        'え' | 'エ' => 'ｴ',
        'お' | 'オ' => 'ｵ',
        'か' | 'カ' => 'ｶ',
        'き' | 'キ' => 'ｷ',
        'く' | 'ク' => 'ｸ',
        'け' | 'ケ' => 'ｹ',
        'こ' | 'コ' => 'ｺ',
        'さ' | 'サ' => 'ｻ',
        'し' | 'シ' => 'ｼ',
        'す' | 'ス' => 'ｽ',
        'せ' | 'セ' => 'ｾ',
        'そ' | 'ソ' => 'ｿ',
        'た' | 'タ' => 'ﾀ',
        'ち' | 'チ' => 'ﾁ',
        'つ' | 'ツ' => 'ﾂ',
        'て' | 'テ' => 'ﾃ',
        'と' | 'ト' => 'ﾄ',
        'な' | 'ナ' => 'ﾅ',
        'に' | 'ニ' => 'ﾆ',
        'ぬ' | 'ヌ' => 'ﾇ',
        'ね' | 'ネ' => 'ﾈ',
        'の' | 'ノ' => 'ﾉ',
        'は' | 'ハ' => 'ﾊ',
        'ひ' | 'ヒ' => 'ﾋ',
        'ふ' | 'フ' => 'ﾌ',
        'へ' | 'ヘ' => 'ﾍ',
        'ほ' | 'ホ' => 'ﾎ',
        'ま' | 'マ' => 'ﾏ',
        'み' | 'ミ' => 'ﾐ',
        'む' | 'ム' => 'ﾑ',
        'め' | 'メ' => 'ﾒ',
        'も' | 'モ' => 'ﾓ',
        'や' | 'ヤ' => 'ﾔ',
        'ゆ' | 'ユ' => 'ﾕ',
        'よ' | 'ヨ' => 'ﾖ',
        'ら' | 'ラ' => 'ﾗ',
        'り' | 'リ' => 'ﾘ',
        'る' | 'ル' => 'ﾙ',
        'れ' | 'レ' => 'ﾚ',
        'ろ' | 'ロ' => 'ﾛ',
        'わ' | 'ワ' => 'ﾜ',
        'を' | 'ヲ' => 'ｦ',
        'ん' | 'ン' => 'ﾝ',
        'ー' => 'ｰ',
        '゛' => '\u{ff9e}',
        '゜' => '\u{ff9f}',
        _ => return None,
    })
}

/// The character a ポケベル matrix cell emits in `mode`.
///
/// Full-width modes (あ漢 / あいう / アイウ / ａｂｃ / ＡＢＣ) and the direct-digit
/// １２３ mode keep the S-Shoin measured matrix cell as it is. The half-width
/// modes convert it:
/// - ｱｲｳ: kana → half-width katakana (`か` → `ｶ`, `は` → `ﾊ`, `ー` → `ｰ`),
///   `゛` / `゜` → combining `ﾞ` / `ﾟ` (so 21 04 → `ｶﾞ`), full-width letters,
///   digits and symbols → ASCII (`Ａ` → `A`, `？` → `?`, `￥` → `¥`).
/// - abc: full-width Latin → ASCII lower case, or upper case when the
///   one-shot Shift is armed for this character; digits and symbols → ASCII.
/// - ABC: full-width Latin → ASCII upper case; digits and symbols → ASCII.
/// - 123 / 記号: full-width digits, Latin and ASCII-looking symbols → ASCII
///   and the spacing `゛` / `゜` → combining `ﾞ` / `ﾟ` (kana cells are left as
///   they are).
fn pager_cell_output(mode: InputMode, c: char, shifted: bool) -> char {
    match mode {
        InputMode::HalfKatakana => to_halfwidth_char(halfwidth_katakana(c).unwrap_or(c)),
        InputMode::Alpha => {
            let h = to_halfwidth_char(c);
            if h.is_ascii_uppercase() && !shifted { h.to_ascii_lowercase() } else { h }
        }
        InputMode::AlphaUpper => to_halfwidth_char(c).to_ascii_uppercase(),
        InputMode::Digit | InputMode::Symbol => to_halfwidth_char(c),
        _ => c,
    }
}
/// ケータイ入力 katakana rows (アイウ mode; unchanged by the 2026-12-25 S-Shoin
/// measurement, which covered かな/あ漢 hiragana only).
static KATAKANA_ROWS: [&str; 10] = [
    "ワヲンー", "アイウエオ", "カキクケコ", "サシスセソ", "タチツテト", "ナニヌネノ",
    "ハヒフヘホ", "マミムメモ", "ヤユヨ", "ラリルレロ",
];
/// Half-width katakana rows for ｱｲｳ mode (voiced forms come from `*`).
static HALF_KATAKANA_ROWS: [&str; 10] = [
    "ﾜｦﾝｰ", "ｱｲｳｴｵ", "ｶｷｸｹｺ", "ｻｼｽｾｿ", "ﾀﾁﾂﾃﾄ", "ﾅﾆﾇﾈﾉ", "ﾊﾋﾌﾍﾎ", "ﾏﾐﾑﾒﾓ",
    "ﾔﾕﾖ", "ﾗﾘﾙﾚﾛ",
];
/// Multi-tap letter groups for abc mode (key 0..9).
///
/// Key `1` starts with `.` and `,` (1–2 taps) and adds the symbols that
/// URLs, mail addresses, paths and English need most: `@ - _ / : ' " ! ?`.
/// (`#` opens the half-width punctuation loop `. , ? ! - _` as well.)
static ALPHA_GROUPS: [&str; 10] = [
    " 0", ".,@-_/:'\"!?", "abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz",
];
/// Multi-tap letter groups for ABC (half-width upper-case) mode.
static ALPHA_UPPER_GROUPS: [&str; 10] = [
    " 0", ".,@-_/:'\"!?", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ",
];
/// Multi-tap letter groups for ａｂｃ (full-width lower-case) mode.
/// The `1` key mirrors `ALPHA_GROUPS[1]` with full-width symbols.
static FULL_ALPHA_GROUPS: [&str; 10] = [
    "　０", "．，＠－＿／：’”！？", "ａｂｃ", "ｄｅｆ", "ｇｈｉ", "ｊｋｌ", "ｍｎｏ", "ｐｑｒｓ",
    "ｔｕｖ", "ｗｘｙｚ",
];
/// Multi-tap letter groups for ＡＢＣ (full-width upper-case) mode.
static FULL_ALPHA_UPPER_GROUPS: [&str; 10] = [
    "　０", "．，＠－＿／：’”！？", "ＡＢＣ", "ＤＥＦ", "ＧＨＩ", "ＪＫＬ", "ＭＮＯ", "ＰＱＲＳ",
    "ＴＵＶ", "ＷＸＹＺ",
];
/// Multi-tap symbol groups for 記号 mode (key 0..9): the main half-width
/// ASCII symbols on `1`–`5`, and the main full-width symbols / punctuation on
/// `6`–`0`, so every common symbol of both widths is reachable in one mode.
static SYMBOL_GROUPS: [&str; 10] = [
    "＠＃＄％＆＊＾＿｜￥",
    ".,!?-_'\"",
    "@/:;#&",
    "()[]{}<>",
    "+-*/=%^",
    "~|\\$¥",
    "。、．，・…",
    "「」『』（）【】",
    "？！：；／＼",
    "＋－×÷＝ー〜",
];
static DIGIT_ROWS: [&str; 10] = ["0", "1", "2", "3", "4", "5", "6", "7", "8", "9"];
static FULL_DIGIT_ROWS: [&str; 10] = [
    "０", "１", "２", "３", "４", "５", "６", "７", "８", "９",
];

fn row_chars(mode: InputMode, key: u8) -> &'static str {
    match mode {
        InputMode::Kanji | InputMode::Hiragana => HIRAGANA_ROWS[key as usize],
        InputMode::Katakana => KATAKANA_ROWS[key as usize],
        InputMode::HalfKatakana => HALF_KATAKANA_ROWS[key as usize],
        InputMode::Alpha => ALPHA_GROUPS[key as usize],
        InputMode::FullAlpha => FULL_ALPHA_GROUPS[key as usize],
        InputMode::AlphaUpper => ALPHA_UPPER_GROUPS[key as usize],
        InputMode::FullAlphaUpper => FULL_ALPHA_UPPER_GROUPS[key as usize],
        InputMode::Symbol => SYMBOL_GROUPS[key as usize],
        InputMode::Digit => DIGIT_ROWS[key as usize],
        InputMode::FullDigit => FULL_DIGIT_ROWS[key as usize],
    }
}

/// The variant cycle (via `*` / `#`) of a kana character: voiced,
/// semi-voiced and small forms. The first entry is always the base itself.
/// Half-width voiced forms are two code points (`ｶ` + U+FF9E etc.).
fn variants_of(base: char) -> Option<&'static [&'static str]> {
    Some(match base {
        // ---- hiragana ----
        'あ' => &["あ", "ぁ"],
        'い' => &["い", "ぃ"],
        'う' => &["う", "ゔ", "ぅ"],
        'え' => &["え", "ぇ"],
        'お' => &["お", "ぉ"],
        'か' => &["か", "が"],
        'き' => &["き", "ぎ"],
        'く' => &["く", "ぐ"],
        'け' => &["け", "げ"],
        'こ' => &["こ", "ご"],
        'さ' => &["さ", "ざ"],
        'し' => &["し", "じ"],
        'す' => &["す", "ず"],
        'せ' => &["せ", "ぜ"],
        'そ' => &["そ", "ぞ"],
        'た' => &["た", "だ"],
        'ち' => &["ち", "ぢ"],
        'つ' => &["つ", "っ", "づ"],
        // S-Shoin `*` order for つ: つ → っ → づ → つ. The variant spellings
        // also continue the cycle when they are the pending base.
        'っ' => &["っ", "づ", "つ"],
        'づ' => &["づ", "つ", "っ"],
        'て' => &["て", "で"],
        'と' => &["と", "ど"],
        'は' => &["は", "ば", "ぱ"],
        'ひ' => &["ひ", "び", "ぴ"],
        'ふ' => &["ふ", "ぶ", "ぷ"],
        'へ' => &["へ", "べ", "ぺ"],
        'ほ' => &["ほ", "ぼ", "ぽ"],
        'や' => &["や", "ゃ"],
        'ゆ' => &["ゆ", "ゅ"],
        'よ' => &["よ", "ょ"],
        'わ' => &["わ", "ゎ"],
        // ---- full-width katakana ----
        'ア' => &["ア", "ァ"],
        'イ' => &["イ", "ィ"],
        'ウ' => &["ウ", "ヴ", "ゥ"],
        'エ' => &["エ", "ェ"],
        'オ' => &["オ", "ォ"],
        'カ' => &["カ", "ガ"],
        'キ' => &["キ", "ギ"],
        'ク' => &["ク", "グ"],
        'ケ' => &["ケ", "ゲ"],
        'コ' => &["コ", "ゴ"],
        'サ' => &["サ", "ザ"],
        'シ' => &["シ", "ジ"],
        'ス' => &["ス", "ズ"],
        'セ' => &["セ", "ゼ"],
        'ソ' => &["ソ", "ゾ"],
        'タ' => &["タ", "ダ"],
        'チ' => &["チ", "ヂ"],
        'ツ' => &["ツ", "ッ", "ヅ"],
        'ッ' => &["ッ", "ヅ", "ツ"],
        'ヅ' => &["ヅ", "ツ", "ッ"],
        'テ' => &["テ", "デ"],
        'ト' => &["ト", "ド"],
        'ハ' => &["ハ", "バ", "パ"],
        'ヒ' => &["ヒ", "ビ", "ピ"],
        'フ' => &["フ", "ブ", "プ"],
        'ヘ' => &["ヘ", "ベ", "ペ"],
        'ホ' => &["ホ", "ボ", "ポ"],
        'ヤ' => &["ヤ", "ャ"],
        'ユ' => &["ユ", "ュ"],
        'ヨ' => &["ヨ", "ョ"],
        'ワ' => &["ワ", "ヮ"],
        // ---- half-width katakana (voiced = base + U+FF9E, semi = base + U+FF9F) ----
        'ｱ' => &["ｱ", "ｧ"],
        'ｲ' => &["ｲ", "ｨ"],
        'ｳ' => &["ｳ", "ｳ\u{ff9e}", "ｩ"],
        'ｴ' => &["ｴ", "ｪ"],
        'ｵ' => &["ｵ", "ｫ"],
        'ｶ' => &["ｶ", "ｶ\u{ff9e}"],
        'ｷ' => &["ｷ", "ｷ\u{ff9e}"],
        'ｸ' => &["ｸ", "ｸ\u{ff9e}"],
        'ｹ' => &["ｹ", "ｹ\u{ff9e}"],
        'ｺ' => &["ｺ", "ｺ\u{ff9e}"],
        'ｻ' => &["ｻ", "ｻ\u{ff9e}"],
        'ｼ' => &["ｼ", "ｼ\u{ff9e}"],
        'ｽ' => &["ｽ", "ｽ\u{ff9e}"],
        'ｾ' => &["ｾ", "ｾ\u{ff9e}"],
        'ｿ' => &["ｿ", "ｿ\u{ff9e}"],
        'ﾀ' => &["ﾀ", "ﾀ\u{ff9e}"],
        'ﾁ' => &["ﾁ", "ﾁ\u{ff9e}"],
        'ﾂ' => &["ﾂ", "ｯ", "ﾂ\u{ff9e}"],
        'ｯ' => &["ｯ", "ﾂ\u{ff9e}", "ﾂ"],
        'ﾃ' => &["ﾃ", "ﾃ\u{ff9e}"],
        'ﾄ' => &["ﾄ", "ﾄ\u{ff9e}"],
        'ﾊ' => &["ﾊ", "ﾊ\u{ff9e}", "ﾊ\u{ff9f}"],
        'ﾋ' => &["ﾋ", "ﾋ\u{ff9e}", "ﾋ\u{ff9f}"],
        'ﾌ' => &["ﾌ", "ﾌ\u{ff9e}", "ﾌ\u{ff9f}"],
        'ﾍ' => &["ﾍ", "ﾍ\u{ff9e}", "ﾍ\u{ff9f}"],
        'ﾎ' => &["ﾎ", "ﾎ\u{ff9e}", "ﾎ\u{ff9f}"],
        'ﾔ' => &["ﾔ", "ｬ"],
        'ﾕ' => &["ﾕ", "ｭ"],
        'ﾖ' => &["ﾖ", "ｮ"],
        _ => return None,
    })
}

fn is_latin_char(c: char) -> bool {
    c.is_ascii_alphabetic() || ('ａ'..='ｚ').contains(&c) || ('Ａ'..='Ｚ').contains(&c)
}

/// First (base) character of every variant family in [`variants_of`], used to
/// look up the family of a character that is already a voiced / semi-voiced /
/// small variant (ば, ぱ, が, っ, ﾊ\u{ff9e} …).
const VARIANT_BASE_CHARS: &str = "あいうえおかきくけこさしすせそたちつてとはひふへほやゆよわ\
アイウエオカキクケコサシスセソタチツテトハヒフヘホヤユヨワ\
ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾔﾕﾖ";

/// What kind of variant cycle a character belongs to.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum VariantKind {
    /// Kana: voiced, semi-voiced and small forms.
    Kana,
    /// Latin letter: upper and lower case.
    Latin,
}

impl VariantKind {
    pub fn id(self) -> &'static str {
        match self {
            VariantKind::Kana => "kana",
            VariantKind::Latin => "latin",
        }
    }
}

/// Result of cycling the variant of one character unit.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VariantCycle {
    /// Position of the current spelling in its family (0 = base form).
    pub index: usize,
    pub kind: VariantKind,
    /// The spelling after stepping (forward or backward).
    pub text: String,
}

/// The variant family (`は → ば → ぱ → は`, `ﾊ → ﾊ\u{ff9e} → ﾊ\u{ff9f} → ﾊ`)
/// that contains `unit`, or `None` when the unit has no variants.
fn variant_family(unit: &str) -> Option<&'static [&'static str]> {
    if let Some(first) = unit.chars().next()
        && let Some(list) = variants_of(first)
        && list.iter().any(|spelling| *spelling == unit)
    {
        return Some(list);
    }
    for base in VARIANT_BASE_CHARS.chars() {
        if let Some(list) = variants_of(base)
            && list.iter().any(|spelling| *spelling == unit)
        {
            return Some(list);
        }
    }
    None
}

/// Cycles the voiced / semi-voiced / small / letter-case variant of the single
/// character unit `last`.
///
/// `last` is one character or a half-width kana with its combining mark
/// (`ﾊ\u{ff9e}` / `ﾊ\u{ff9f}`). `forward` steps `*`-style (`は → ば → ぱ → は`),
/// `forward = false` steps backwards (`は → ぱ → ば → は`).
///
/// Returns `None` when the unit has no variant (ん, ー, 漢字, digits, …).
pub fn cycle_char_variant(last: &str, forward: bool) -> Option<VariantCycle> {
    if last.is_empty() {
        return None;
    }
    let mut chars = last.chars();
    let first = chars.next()?;
    if chars.next().is_none() && is_latin_char(first) {
        let upper = to_upper_latin(first);
        let index = usize::from(first == upper);
        let text = swap_latin_case(first).to_string();
        return Some(VariantCycle { index, kind: VariantKind::Latin, text });
    }
    let list = variant_family(last)?;
    let index = list.iter().position(|spelling| *spelling == last)?;
    let len = list.len();
    let next = if forward {
        (index + 1) % len
    } else {
        (index + len - 1) % len
    };
    Some(VariantCycle {
        index,
        kind: VariantKind::Kana,
        text: list[next].to_string(),
    })
}

/// Android keycodes that always act as the 「文字」 (Shift) key:
/// `KEYCODE_SWITCH_CHARSET` (95), `KEYCODE_LANGUAGE_SWITCH` (204) and
/// `KEYCODE_F3` (133), which is what the AQUOSケータイ3 文字 key sends.
/// `custom_keycode` is the extra key chosen in the settings (0 = none).
pub fn is_shift_key(android_keycode: i32, custom_keycode: i32) -> bool {
    matches!(android_keycode, 95 | 204 | 133)
        || (custom_keycode != 0 && android_keycode == custom_keycode)
}

/// Toggles the case of a half-width or full-width Latin letter.
fn swap_latin_case(c: char) -> char {
    match c {
        'a'..='z' => c.to_ascii_uppercase(),
        'A'..='Z' => c.to_ascii_lowercase(),
        'ａ'..='ｚ' => char::from_u32(c as u32 - 0x20).unwrap_or(c),
        'Ａ'..='Ｚ' => char::from_u32(c as u32 + 0x20).unwrap_or(c),
        _ => c,
    }
}

fn to_upper_latin(c: char) -> char {
    match c {
        'a'..='z' => c.to_ascii_uppercase(),
        'ａ'..='ｚ' => char::from_u32(c as u32 - 0x20).unwrap_or(c),
        _ => c,
    }
}

/// Upper-cases the first letter of `text` (one-shot Shift).
fn shift_text(text: &str) -> String {
    let mut chars = text.chars();
    match chars.next() {
        Some(c) if is_latin_char(c) => {
            let mut out = String::with_capacity(text.len() + 1);
            out.push(to_upper_latin(c));
            out.push_str(chars.as_str());
            out
        }
        _ => text.to_string(),
    }
}

/// Cycle of variant spellings for a character: voiced, semi-voiced, small or
/// letter case. Starts with the base itself; a count of 1 means `*` has no
/// variant to offer.
fn variant_count(base: char) -> usize {
    if let Some(v) = variants_of(base) {
        v.len()
    } else if is_latin_char(base) {
        2
    } else {
        1
    }
}

/// The spelling at step `variant` of `base`'s cycle.
fn variant_text(base: char, variant: usize) -> String {
    if let Some(v) = variants_of(base) {
        return v[variant % v.len()].to_string();
    }
    if is_latin_char(base) {
        return if variant % 2 == 0 { base } else { swap_latin_case(base) }.to_string();
    }
    base.to_string()
}

/// The direct digit typed in 123 / １２３ modes.
fn digit_char(mode: InputMode, digit: u8) -> char {
    match mode {
        InputMode::FullDigit => char::from_u32(0xff10 + digit as u32).unwrap_or('0'),
        _ => (b'0' + digit) as char,
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Pending {
    /// ケータイ入力: multiple presses of `digit` cycle the group; `variant`
    /// walks the `*` cycle of the base character; `shifted` marks a
    /// character typed with one-shot Shift.
    Keta { digit: u8, index: usize, variant: usize, shifted: bool },
    /// ポベル入力: first digit stored, waiting for the second.
    PagerFirst { first: u8 },
    /// ポベル入力: a character resolved; `*` can still cycle its
    /// variant.
    PagerChar { base: char, variant: usize, shifted: bool },
    /// ケータイ入力 `#`: punctuation loop character
    /// ([`PUNCT_CYCLE`] at `index`), replaced by further `#` taps.
    Punct { index: usize },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Action {
    /// A new pending character was added (engine append / direct preview).
    Append,
    /// The pending character changed (cycle or variant).
    Replace,
    /// The pending character was finalized.
    Commit,
    /// The pending character was removed.
    Cancel,
    /// A pager first digit was stored (nothing typed yet).
    PendingFirst,
    /// A pending pager first digit was dropped (nothing was typed yet).
    Drop,
    /// Only the input mode changed (picked from the character-type menu).
    Mode,
    /// The character-type menu opened, moved or closed; `menu` says where.
    Menu,
    /// The Shift state was toggled (`text` is "on" or "off").
    Shift,
    /// The left soft key was held: open the IME quick menu (Java side).
    QuickMenu,
    /// Right soft key while composing: start conversion / next candidate.
    Convert,
    /// Right soft key while idle: open the emoji/symbol picker.
    EmojiPicker,
    /// The clear key was held: the whole composing text is cleared.
    ClearAll,
    /// The key layout changed (or was cycled to Off).
    Layout,
    /// ケータイ入力 `*` with no convertible target: newline / Enter.
    Enter,
    /// The auto-commit timer fired.
    Tick,
    /// Consumed without another effect (e.g. `*` with nothing pending).
    Noop,
    /// Not consumed; let the normal hardware handling see the key.
    Pass,
}

impl Action {
    pub fn id(self) -> &'static str {
        match self {
            Action::Append => "append",
            Action::Replace => "replace",
            Action::Commit => "commit",
            Action::Cancel => "cancel",
            Action::PendingFirst => "pending",
            Action::Drop => "drop",
            Action::Mode => "mode",
            Action::Menu => "menu",
            Action::Shift => "shift",
            Action::QuickMenu => "quick_menu",
            Action::Convert => "convert",
            Action::EmojiPicker => "emoji",
            Action::ClearAll => "clear_all",
            Action::Layout => "layout",
            Action::Enter => "enter",
            Action::Tick => "tick",
            Action::Noop => "noop",
            Action::Pass => "pass",
        }
    }
}

/// Result of one key press or timer tick.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Outcome {
    pub action: Action,
    /// New character for append/replace, or an id/label for other actions.
    pub text: String,
    /// Text the Java side must commit before applying `action` (direct
    /// preview of a previous pending character). Empty in あ漢 mode, where
    /// the engine reading already holds it.
    pub finalize: String,
    /// What is pending now, for the on-screen status ("" when nothing).
    pub pending: String,
    pub mode: InputMode,
    pub layout: Layout,
    pub consumed: bool,
    /// Selected entry of the 12-key character-type menu (0..11), or -1 when
    /// the menu is closed.
    pub menu: i32,
    /// Whether one-shot Shift is armed (`⇧` badge).
    pub shift: bool,
}

impl Outcome {
    /// U+001F-separated snapshot read by Java.
    pub fn snapshot(&self) -> String {
        let mut out = String::with_capacity(60);
        out.push_str(self.action.id());
        out.push('\u{1f}');
        out.push_str(&self.text);
        out.push('\u{1f}');
        out.push_str(&self.finalize);
        out.push('\u{1f}');
        out.push_str(&self.pending);
        out.push('\u{1f}');
        out.push_str(self.mode.id());
        out.push('\u{1f}');
        out.push_str(self.layout.id());
        out.push('\u{1f}');
        out.push(if self.consumed { '1' } else { '0' });
        out.push('\u{1f}');
        let _ = std::fmt::Write::write_fmt(&mut out, format_args!("{}", self.menu));
        out.push('\u{1f}');
        out.push(if self.shift { '1' } else { '0' });
        out
    }
}

#[derive(Clone, Debug)]
pub struct AquosKeypad {
    layout: Layout,
    mode: InputMode,
    pending: Option<Pending>,
    /// Selected entry of the 12-key menu while it is open.
    menu: Option<usize>,
    /// One-shot Shift armed (`⇧`).
    shift: bool,
    /// Whether the engine has composing text (set by the Java side).
    composing: bool,
    /// Last digit press time (milliseconds, from `SystemClock.uptimeMillis`).
    last_ms: u64,
    pub timeout_ms: u64,
}

impl Default for AquosKeypad {
    fn default() -> Self {
        Self::new(Layout::Keta, InputMode::Kanji)
    }
}

impl AquosKeypad {
    pub fn new(layout: Layout, mode: InputMode) -> Self {
        Self {
            layout,
            mode,
            pending: None,
            menu: None,
            shift: false,
            composing: false,
            last_ms: 0,
            timeout_ms: DEFAULT_TIMEOUT_MS,
        }
    }

    pub fn layout(&self) -> Layout {
        self.layout
    }

    pub fn mode(&self) -> InputMode {
        self.mode
    }

    /// Selected entry of the 12-key character-type menu, or `None` while closed.
    pub fn menu(&self) -> Option<usize> {
        self.menu
    }

    /// Whether one-shot Shift is armed.
    pub fn shift(&self) -> bool {
        self.shift
    }

    /// Tells the state machine whether the engine has composing text, so the
    /// right soft key can choose 変換 (composing) or the emoji picker (idle).
    pub fn set_composing(&mut self, on: bool) {
        self.composing = on;
    }

    /// Sets the layout/mode from the settings (clears any pending state).
    pub fn configure(&mut self, layout: Layout, mode: InputMode) {
        self.layout = layout;
        self.mode = mode;
        self.pending = None;
        self.menu = None;
        self.shift = false;
        self.composing = false;
    }

    fn current_text(&self, p: Pending) -> Option<String> {
        match p {
            Pending::Keta { digit, index, variant, shifted } => {
                let base = row_chars(self.mode, digit).chars().nth(index)?;
                let text = variant_text(base, variant);
                Some(if shifted { shift_text(&text) } else { text })
            }
            Pending::PagerChar { base, variant, shifted } => {
                let text = variant_text(base, variant);
                Some(if shifted { shift_text(&text) } else { text })
            }
            Pending::Punct { index } => {
                let cycle = punct_cycle(self.mode);
                Some(cycle[index % cycle.len()].to_string())
            }
            Pending::PagerFirst { .. } => None,
        }
    }

    fn pending_display(&self) -> String {
        match self.pending {
            None => String::new(),
            Some(p @ Pending::Keta { .. })
            | Some(p @ Pending::PagerChar { .. })
            | Some(p @ Pending::Punct { .. }) => {
                self.current_text(p).unwrap_or_default()
            }
            Some(Pending::PagerFirst { first }) => format!("{first}…"),
        }
    }

    fn outcome(&self, action: Action, text: String, finalize: String, consumed: bool) -> Outcome {
        Outcome {
            action,
            text,
            finalize,
            pending: self.pending_display(),
            mode: self.mode,
            layout: self.layout,
            consumed,
            menu: self.menu.map_or(-1, |i| i as i32),
            shift: self.shift,
        }
    }

    fn pass(&self) -> Outcome {
        self.outcome(Action::Pass, String::new(), String::new(), false)
    }

    /// Consumes a key without another effect.
    fn swallow(&self) -> Outcome {
        self.outcome(Action::Noop, String::new(), String::new(), true)
    }

    /// Finalizes the pending character. Returns the text to commit directly
    /// in non-あ漢 modes; in あ漢 mode the engine already holds it, so the
    /// returned text is empty.
    fn take_pending(&mut self) -> String {
        let Some(p) = self.pending.take() else {
            return String::new();
        };
        let text = self.current_text(p);
        match (text, self.mode) {
            // あ漢 mode: the engine reading already holds the character.
            (Some(_), InputMode::Kanji) => String::new(),
            (Some(t), _) => t,
            (None, _) => String::new(),
        }
    }

    /// One-shot Shift: the next character typed consumes it, in every mode.
    /// Returns whether this character is shifted (only abc / ａｂｃ use case).
    /// Consuming it in the other modes too means the ⇧ badge can never stay
    /// stuck on after the next character (e.g. 文字 → あ).
    fn begin_char_shift(&mut self) -> bool {
        if self.shift {
            self.shift = false;
            self.mode.uses_shift()
        } else {
            false
        }
    }

    /// Handles one physical key. `now_ms` is `SystemClock.uptimeMillis()`.
    pub fn key(&mut self, key: i32, now_ms: u64) -> Outcome {
        // 「文字」 key: one-shot Shift toggle, usable anytime. It does not
        // finalize a pending multi-tap character (a modifier key, like Shift
        // on a PC); while the character-type menu is open it closes the menu.
        if key == KEY_MODE {
            self.menu = None;
            self.shift = !self.shift;
            let text = if self.shift { "on" } else { "off" }.to_string();
            return self.outcome(Action::Shift, text, String::new(), true);
        }
        // Layout cycle (diagnostic / settings F1).
        if key == KEY_LAYOUT {
            let finalize = self.take_pending();
            self.menu = None;
            self.layout = self.layout.next();
            return self.outcome(
                Action::Layout,
                self.layout.id().to_string(),
                finalize,
                true,
            );
        }
        // Left soft key, short press: toggle the 12-key character-type menu.
        // While composing/converting it is neutral (never cancels by accident).
        if key == KEY_SOFT_LEFT {
            if self.menu.is_some() {
                self.menu = None;
                return self.outcome(Action::Menu, String::new(), String::new(), true);
            }
            if self.composing || self.pending.is_some() {
                return self.swallow();
            }
            let idx = self.mode.menu_index();
            self.menu = Some(idx);
            return self.outcome(Action::Menu, MODE_MENU[idx].1.to_string(), String::new(), true);
        }
        // Left soft key, long press: open the IME quick menu (also neutral
        // while composing).
        if key == KEY_SOFT_LEFT_LONG {
            if self.menu.is_none() && (self.composing || self.pending.is_some()) {
                return self.swallow();
            }
            self.menu = None;
            return self.outcome(Action::QuickMenu, String::new(), String::new(), true);
        }
        // 12-key character-type menu open: every key belongs to the menu.
        if self.menu.is_some() {
            return self.menu_key(key);
        }
        // Right soft key: 変換 while composing, emoji/symbol picker while idle.
        if key == KEY_SOFT_RIGHT {
            let had_pending = self.pending.is_some();
            let finalize = self.take_pending();
            if had_pending || self.composing {
                return self.outcome(Action::Convert, String::new(), finalize, true);
            }
            return self.outcome(Action::EmojiPicker, String::new(), String::new(), true);
        }
        if self.layout == Layout::Off {
            return self.pass();
        }
        if key == KEY_CLEAR_LONG {
            // Long clear (only when the "full clear on long press" setting is
            // on; the default long press repeats single-character deletes).
            if self.pending.is_some() {
                self.pending = None;
                return self.outcome(Action::ClearAll, String::new(), String::new(), true);
            }
            return self.pass();
        }
        // The auto-commit timer may have elapsed since the last press.
        let carry = self.expire(now_ms).unwrap_or_default();
        let mut out = if key == KEY_POUND {
            self.last_ms = now_ms;
            self.pound()
        } else if key == KEY_STAR {
            self.last_ms = now_ms;
            self.star()
        } else if (KEY_DIGIT_0..=9).contains(&key) {
            self.last_ms = now_ms;
            self.digit(key as u8)
        } else {
            match key {
                KEY_RIGHT | KEY_CENTER => self.finalize_key(),
                KEY_LEFT | KEY_CLEAR => self.cancel_key(),
                _ => self.pass(),
            }
        };
        if !carry.is_empty() {
            out.finalize = if out.finalize.is_empty() {
                carry
            } else {
                format!("{carry}{}", out.finalize)
            };
        }
        out
    }

    /// One key while the 12-key character-type menu is open. The D-pad moves
    /// through the 4×3 grid, the 12 keys pick their entry directly (`#`
    /// closes), Center selects, and Clear / Back / right soft key close the
    /// menu without changing the mode.
    fn menu_key(&mut self, key: i32) -> Outcome {
        let len = MODE_MENU.len();
        let cur = self.menu.unwrap_or(0).min(len - 1);
        let label = |i: usize| MODE_MENU[i].1.to_string();
        match key {
            KEY_UP => {
                let next = if cur >= MODE_MENU_COLS {
                    cur - MODE_MENU_COLS
                } else {
                    cur + len - MODE_MENU_COLS
                };
                self.menu = Some(next);
                self.outcome(Action::Menu, label(next), String::new(), true)
            }
            KEY_DOWN => {
                let next = if cur + MODE_MENU_COLS < len {
                    cur + MODE_MENU_COLS
                } else {
                    cur + MODE_MENU_COLS - len
                };
                self.menu = Some(next);
                self.outcome(Action::Menu, label(next), String::new(), true)
            }
            KEY_LEFT => {
                let base = cur - cur % MODE_MENU_COLS;
                let next = if cur % MODE_MENU_COLS == 0 {
                    base + MODE_MENU_COLS - 1
                } else {
                    cur - 1
                };
                self.menu = Some(next);
                self.outcome(Action::Menu, label(next), String::new(), true)
            }
            KEY_RIGHT => {
                let base = cur - cur % MODE_MENU_COLS;
                let next = if cur % MODE_MENU_COLS == MODE_MENU_COLS - 1 {
                    base
                } else {
                    cur + 1
                };
                self.menu = Some(next);
                self.outcome(Action::Menu, label(next), String::new(), true)
            }
            KEY_CENTER => self.choose_menu(cur),
            KEY_CLEAR | KEY_CLEAR_LONG | KEY_SOFT_RIGHT => {
                self.menu = None;
                self.outcome(Action::Menu, String::new(), String::new(), true)
            }
            _ => match menu_index_for_key(key) {
                Some(idx) => match MODE_MENU[idx].2 {
                    Some(_) => self.choose_menu(idx),
                    None => {
                        self.menu = None;
                        self.outcome(Action::Menu, String::new(), String::new(), true)
                    }
                },
                None => self.outcome(Action::Noop, label(cur), String::new(), true),
            },
        }
    }

    fn choose_menu(&mut self, idx: usize) -> Outcome {
        self.menu = None;
        // A Shift armed for the old mode does not carry into the new one.
        self.shift = false;
        // A pending character belongs to the mode it was typed in: finalize
        // it (direct modes return the preview text to commit) before the new
        // mode takes over, so it is neither lost nor cycled in the new mode.
        let finalize = self.take_pending();
        match MODE_MENU[idx].2 {
            Some(mode) => {
                self.mode = mode;
                self.outcome(
                    Action::Mode,
                    self.mode.id().to_string(),
                    finalize,
                    true,
                )
            }
            None => self.outcome(Action::Menu, String::new(), finalize, true),
        }
    }

    /// Advances the clock: if the auto-commit timeout passed, the pending
    /// character becomes fixed so the next press starts a new character.
    /// `finalize` carries the direct-mode preview text to commit.
    pub fn tick(&mut self, now_ms: u64) -> Outcome {
        match self.expire(now_ms) {
            Some(text) => self.outcome(Action::Tick, String::new(), text, true),
            None => self.pass(),
        }
    }

    /// Clears the transient keypad state (pending character, open character
    /// menu, one-shot Shift) when the field / input view ends or the window
    /// is hidden. Returns the direct-mode text that should be committed, if
    /// any. The Java side resets the same mirrors everywhere it calls this,
    /// so no stale menu or Shift can survive a hide / field change.
    pub fn flush(&mut self) -> String {
        self.menu = None;
        self.shift = false;
        self.take_pending()
    }

    /// Returns the direct-mode preview text when the auto-commit timer
    /// expired (None if nothing expired).
    fn expire(&mut self, now_ms: u64) -> Option<String> {
        let p = self.pending?;
        if now_ms.saturating_sub(self.last_ms) >= self.timeout_ms {
            self.pending = None;
            if matches!(p, Pending::PagerFirst { .. }) {
                // A lone first digit is simply dropped; nothing was typed.
                return Some(String::new());
            }
            let text = self.current_text(p);
            return match (text, self.mode) {
                (Some(_), InputMode::Kanji) => Some(String::new()),
                (Some(t), _) => Some(t),
                (None, _) => Some(String::new()),
            };
        }
        None
    }

    fn finalize_key(&mut self) -> Outcome {
        match self.pending {
            None | Some(Pending::PagerFirst { .. }) => self.pass(),
            Some(_) => {
                let finalize = self.take_pending();
                self.outcome(Action::Commit, String::new(), finalize, true)
            }
        }
    }

    fn cancel_key(&mut self) -> Outcome {
        match self.pending {
            None => self.pass(),
            Some(Pending::PagerFirst { .. }) => {
                // Nothing was typed yet: just drop the stored first digit.
                self.pending = None;
                self.outcome(Action::Drop, String::new(), String::new(), true)
            }
            Some(_) => {
                self.pending = None;
                // Caller removes the character: in あ漢 mode by sending
                // Backspace to the engine, in direct modes by clearing the
                // editor preview.
                self.outcome(Action::Cancel, String::new(), String::new(), true)
            }
        }
    }

    /// `*`: cycle voiced / semi-voiced / small variants (or letter case).
    ///
    /// S-Shoin measured rules:
    /// - Pending convertible character: `は → ば → ぱ → は`, `つ → っ → づ → つ`.
    /// - Nothing pending in ケータイ入力: 改行 (Enter) (`Action::Enter`); the
    ///   Java side still tries a committed convertible character before the
    ///   cursor first.
    /// - Nothing pending (or only a `#` punctuation pending) in ポケベル入力:
    ///   consumed no-op (leading `*` does nothing in ポケベル).
    fn star(&mut self) -> Outcome {
        match self.pending {
            None | Some(Pending::PagerFirst { .. }) => self.star_idle(),
            Some(Pending::Keta { digit, index, variant, shifted }) => {
                let Some(base) = row_chars(self.mode, digit).chars().nth(index) else {
                    return self.swallow();
                };
                let count = variant_count(base);
                let next_variant = (variant + 1) % count;
                self.pending = Some(Pending::Keta { digit, index, variant: next_variant, shifted });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Replace, text, String::new(), true)
            }
            Some(Pending::PagerChar { base, variant, shifted }) => {
                let count = variant_count(base);
                let next_variant = (variant + 1) % count;
                self.pending = Some(Pending::PagerChar { base, variant: next_variant, shifted });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Replace, text, String::new(), true)
            }
            // Punctuation is not a convertible target.
            Some(Pending::Punct { .. }) => self.star_idle(),
        }
    }

    /// `*` with no convertible pending character.
    fn star_idle(&mut self) -> Outcome {
        match self.layout {
            Layout::Keta => {
                // ケータイ入力: 待機中（直前変換対象なし）→ 改行 (Enter).
                // A pending non-convertible char (e.g. `#` punctuation) is
                // finalised first (in あ漢 its kana is already in the reading).
                let finalize = self.take_pending();
                self.outcome(Action::Enter, "\n".to_string(), finalize, true)
            }
            // ポケベル入力: 先頭の `*` は何も起きない.
            Layout::Pager => self.swallow(),
            Layout::Off => self.pass(),
        }
    }

    /// `#`: the punctuation loop of the current character type
    /// ([`punct_cycle`]).
    ///
    /// - ケータイ入力: the loop of the mode — 全角かな系 `、` `。` `？` `！` `・` `　`,
    ///   ｱｲｳ `､` `｡` `?` `!` `･` ` `, abc / ABC / 123 / 記号 `.` `,` `?` `!` `-` `_` ` `,
    ///   ａｂｃ / ＡＢＣ / １２３ `．` `，` `？` `！` `－` `＿` `　`. Continuous taps
    ///   advance and loop back to the first entry. A pending character of
    ///   another kind is finalised first.
    /// - ポケベル入力: the same half-width loop in the half-width modes
    ///   (ｱｲｳ / abc / ABC / 123 / 記号). In the full-width modes (あ漢 / あいう /
    ///   アイウ / ａｂｃ / ＡＢＣ / １２３) `#` does nothing — the S-Shoin rule
    ///   (`#` is never a symbol in the full-width ポケベル matrix).
    /// Never changes modes.
    fn pound(&mut self) -> Outcome {
        match self.layout {
            Layout::Keta => self.pound_loop(),
            Layout::Pager if is_halfwidth_mode(self.mode) => self.pound_loop(),
            Layout::Pager => self.swallow(),
            Layout::Off => self.pass(),
        }
    }

    /// The `#` punctuation loop of the current mode ([`punct_cycle`]).
    fn pound_loop(&mut self) -> Outcome {
        match self.pending {
            Some(Pending::Punct { index }) => {
                let cycle = punct_cycle(self.mode);
                let next = (index + 1) % cycle.len();
                self.pending = Some(Pending::Punct { index: next });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Replace, text, String::new(), true)
            }
            _ => {
                let finalize = self.take_pending();
                self.pending = Some(Pending::Punct { index: 0 });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Append, text, finalize, true)
            }
        }
    }

    fn digit(&mut self, digit: u8) -> Outcome {
        match self.layout {
            Layout::Keta => self.digit_keta(digit),
            Layout::Pager => self.digit_pager(digit),
            Layout::Off => self.pass(),
        }
    }

    fn digit_keta(&mut self, digit: u8) -> Outcome {
        if matches!(self.mode, InputMode::Digit | InputMode::FullDigit) {
            // In 123 / １２３ mode each key is the digit itself; a different
            // key finalizes the previous digit.
            let finalize = self.take_pending();
            self.pending = Some(Pending::Keta { digit, index: 0, variant: 0, shifted: false });
            let ch = digit_char(self.mode, digit);
            return self.outcome(Action::Append, ch.to_string(), finalize, true);
        }
        let group = row_chars(self.mode, digit);
        if group.is_empty() {
            return self.pass();
        }
        match self.pending {
            Some(Pending::Keta { digit: prev, index, shifted, .. }) if prev == digit => {
                let len = group.chars().count();
                let next_index = (index + 1) % len;
                self.pending = Some(Pending::Keta {
                    digit,
                    index: next_index,
                    variant: 0,
                    shifted,
                });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Replace, text, String::new(), true)
            }
            Some(Pending::Keta { .. })
            | Some(Pending::PagerChar { .. })
            | Some(Pending::Punct { .. }) => {
                let finalize = self.take_pending();
                let shifted = self.begin_char_shift();
                self.pending = Some(Pending::Keta { digit, index: 0, variant: 0, shifted });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Append, text, finalize, true)
            }
            Some(Pending::PagerFirst { .. }) | None => {
                let shifted = self.begin_char_shift();
                self.pending = Some(Pending::Keta { digit, index: 0, variant: 0, shifted });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Append, text, String::new(), true)
            }
        }
    }

    fn digit_pager(&mut self, digit: u8) -> Outcome {
        if matches!(self.mode, InputMode::Digit | InputMode::FullDigit) {
            let finalize = self.take_pending();
            self.pending = Some(Pending::Keta { digit, index: 0, variant: 0, shifted: false });
            let ch = digit_char(self.mode, digit);
            return self.outcome(Action::Append, ch.to_string(), finalize, true);
        }
        match self.pending {
            Some(Pending::PagerFirst { first }) => {
                // S-Shoin measured ポケベル matrix (rows 1..9, 0 × columns
                // 1..9, 0); `80` is empty and emits nothing. The half-width
                // modes convert the cell to half-width ([`pager_cell_output`]).
                let Some(raw) = pager_cell(first, digit) else {
                    self.pending = None;
                    return self.swallow();
                };
                let shifted = self.begin_char_shift();
                let ch = pager_cell_output(self.mode, raw, shifted);
                self.pending = Some(Pending::PagerChar { base: ch, variant: 0, shifted });
                let text = self.current_text(self.pending.unwrap()).unwrap_or_default();
                self.outcome(Action::Append, text, String::new(), true)
            }
            Some(Pending::Keta { .. })
            | Some(Pending::PagerChar { .. })
            | Some(Pending::Punct { .. }) => {
                // Finalize the previous character and store the new first
                // digit: the new character arrives on the next digit.
                let finalize = self.take_pending();
                self.pending = Some(Pending::PagerFirst { first: digit });
                self.outcome(Action::PendingFirst, String::new(), finalize, true)
            }
            None => {
                self.pending = Some(Pending::PagerFirst { first: digit });
                self.outcome(Action::PendingFirst, String::new(), String::new(), true)
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kp() -> AquosKeypad {
        AquosKeypad::new(Layout::Keta, InputMode::Kanji)
    }

    #[test]
    fn keta_multitap_cycles_and_variants() {
        let mut k = kp();
        // 1 → あ, 1 → い, 1 → う
        let o = k.key(1, 100);
        assert_eq!((o.action, o.text.as_str(), o.consumed), (Action::Append, "あ", true));
        let o = k.key(1, 200);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "い"));
        let o = k.key(1, 300);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "う"));
        // * → ゔ → ぅ → う
        let o = k.key(KEY_STAR, 350);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ゔ"));
        let o = k.key(KEY_STAR, 360);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ぅ"));
        let o = k.key(KEY_STAR, 370);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "う"));
        // A different digit finalizes the pending char (already in the
        // engine reading in あ漢 mode, so finalize is empty).
        let o = k.key(2, 400);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "か", "")
        );
        // Same key again cycles か → き.
        let o = k.key(2, 500);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "き"));
        // * → ぎ.
        let o = k.key(KEY_STAR, 550);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ぎ"));
        // Right finalizes.
        let o = k.key(KEY_RIGHT, 600);
        assert_eq!((o.action, o.consumed, o.finalize.as_str()), (Action::Commit, true, ""));
        assert_eq!(o.pending, "");
        // With nothing pending, right passes through.
        let o = k.key(KEY_RIGHT, 700);
        assert_eq!((o.action, o.consumed), (Action::Pass, false));
    }

    #[test]
    fn keta_timeout_starts_a_new_character() {
        let mut k = kp();
        k.key(1, 1_000);
        k.key(1, 1_100);
        // After the timeout the pending char (い) is fixed: next 1 is あ again.
        let o = k.tick(1_100 + DEFAULT_TIMEOUT_MS);
        assert_eq!((o.action, o.consumed, o.finalize.as_str()), (Action::Tick, true, ""));
        let o = k.key(1, 2_400);
        assert_eq!((o.action, o.text.as_str()), (Action::Append, "あ"));
        // A tick before the timeout is a pass.
        let o = k.tick(2_450);
        assert_eq!(o.action, Action::Pass);
    }

    #[test]
    fn timeout_is_1200ms_and_star_after_it_follows_the_sshoin_rules() {
        assert_eq!(DEFAULT_TIMEOUT_MS, 1200);
        let mut k = kp();
        k.key(6, 1_000); // は
        // 1.1 s later the character is still pending (the old 700 ms timeout
        // had already dropped it, so `*` silently swallowed).
        let o = k.key(KEY_STAR, 2_100);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ば"));
        let o = k.key(KEY_STAR, 2_150);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ぱ"));
        let o = k.key(KEY_STAR, 2_200);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "は"));
        // After the auto-commit timeout nothing is pending: in ケータイ入力
        // `*` is 改行 (Enter); Java still cycles a committed convertible
        // character before the cursor first.
        let o = k.tick(2_200 + DEFAULT_TIMEOUT_MS);
        assert_eq!(o.action, Action::Tick);
        let o = k.key(KEY_STAR, 2_200 + DEFAULT_TIMEOUT_MS + 10);
        assert_eq!(
            (o.action, o.consumed, o.pending.as_str(), o.text.as_str()),
            (Action::Enter, true, "", "\n")
        );
        // In ポケベル入力 the same situation is a consumed no-op: a leading
        // `*` does nothing (Java still tries committed-before-cursor).
        let mut p = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        p.key(6, 1_000);
        p.key(1, 1_050); // は
        let o = p.tick(1_050 + DEFAULT_TIMEOUT_MS);
        assert_eq!(o.action, Action::Tick);
        let o = p.key(KEY_STAR, 1_050 + DEFAULT_TIMEOUT_MS + 10);
        assert_eq!(
            (o.action, o.consumed, o.pending.as_str(), o.text.as_str()),
            (Action::Noop, true, "", "")
        );
    }

    #[test]
    fn cycle_char_variant_cycles_hiragana_and_katakana_rows() {
        // はひふへほ → ばびぶべぼ → ぱぴぷぺぽ → はひふへほ (forward) and back.
        for (base, voiced, semi) in [
            ("は", "ば", "ぱ"),
            ("ひ", "び", "ぴ"),
            ("ふ", "ぶ", "ぷ"),
            ("へ", "べ", "ぺ"),
            ("ほ", "ぼ", "ぽ"),
            ("ハ", "バ", "パ"),
            ("ヒ", "ビ", "ピ"),
            ("フ", "ブ", "プ"),
            ("ヘ", "ベ", "ペ"),
            ("ホ", "ボ", "ポ"),
            ("ﾊ", "ﾊ\u{ff9e}", "ﾊ\u{ff9f}"),
            ("ﾋ", "ﾋ\u{ff9e}", "ﾋ\u{ff9f}"),
            ("ﾌ", "ﾌ\u{ff9e}", "ﾌ\u{ff9f}"),
            ("ﾍ", "ﾍ\u{ff9e}", "ﾍ\u{ff9f}"),
            ("ﾎ", "ﾎ\u{ff9e}", "ﾎ\u{ff9f}"),
        ] {
            let c = cycle_char_variant(base, true).unwrap();
            assert_eq!((c.index, c.kind, c.text.as_str()), (0, VariantKind::Kana, voiced), "{base}");
            let c = cycle_char_variant(voiced, true).unwrap();
            assert_eq!((c.index, c.text.as_str()), (1, semi), "{voiced}");
            let c = cycle_char_variant(semi, true).unwrap();
            assert_eq!((c.index, c.text.as_str()), (2, base), "{semi}");
            // Backwards: ぱ → ば → は → ぱ.
            let c = cycle_char_variant(semi, false).unwrap();
            assert_eq!((c.index, c.text.as_str()), (2, voiced), "{semi} back");
            let c = cycle_char_variant(voiced, false).unwrap();
            assert_eq!((c.index, c.text.as_str()), (1, base), "{voiced} back");
            let c = cycle_char_variant(base, false).unwrap();
            assert_eq!((c.index, c.text.as_str()), (0, semi), "{base} back");
        }
        // Every g-row and s-row etc.: か→が→か, き→ぎ→き …
        for (base, voiced) in [
            ("か", "が"), ("き", "ぎ"), ("く", "ぐ"), ("け", "げ"), ("こ", "ご"),
            ("さ", "ざ"), ("し", "じ"), ("す", "ず"), ("せ", "ぜ"), ("そ", "ぞ"),
            ("た", "だ"), ("ち", "ぢ"), ("て", "で"), ("と", "ど"),
            ("カ", "ガ"), ("シ", "ジ"), ("ト", "ド"),
            ("ｶ", "ｶ\u{ff9e}"), ("ｼ", "ｼ\u{ff9e}"), ("ﾄ", "ﾄ\u{ff9e}"),
        ] {
            let c = cycle_char_variant(base, true).unwrap();
            assert_eq!(c.text, voiced, "{base}");
            let c = cycle_char_variant(voiced, true).unwrap();
            assert_eq!(c.text, base, "{voiced}");
            let c = cycle_char_variant(voiced, false).unwrap();
            assert_eq!(c.text, base, "{voiced} back");
        }
        // Small kana and つ (S-Shoin order): つ→っ→づ→つ, あ→ぁ→あ,
        // う→ゔ→ぅ→う, わ→ゎ→わ.
        assert_eq!(cycle_char_variant("つ", true).unwrap().text, "っ");
        assert_eq!(cycle_char_variant("っ", true).unwrap().text, "づ");
        assert_eq!(cycle_char_variant("づ", true).unwrap().text, "つ");
        assert_eq!(cycle_char_variant("つ", true).unwrap().text, "っ");
        assert_eq!(cycle_char_variant("つ", false).unwrap().text, "づ");
        assert_eq!(cycle_char_variant("っ", false).unwrap().text, "つ");
        assert_eq!(cycle_char_variant("あ", true).unwrap().text, "ぁ");
        assert_eq!(cycle_char_variant("ぁ", true).unwrap().text, "あ");
        assert_eq!(cycle_char_variant("う", true).unwrap().text, "ゔ");
        assert_eq!(cycle_char_variant("ゔ", true).unwrap().text, "ぅ");
        assert_eq!(cycle_char_variant("ぅ", true).unwrap().text, "う");
        assert_eq!(cycle_char_variant("わ", true).unwrap().text, "ゎ");
        assert_eq!(cycle_char_variant("ヤ", true).unwrap().text, "ャ");
        assert_eq!(cycle_char_variant("ｱ", true).unwrap().text, "ｧ");
        // Katakana ツ: ツ→ッ→ヅ→ツ.
        assert_eq!(cycle_char_variant("ツ", true).unwrap().text, "ッ");
        assert_eq!(cycle_char_variant("ッ", true).unwrap().text, "ヅ");
        assert_eq!(cycle_char_variant("ヅ", true).unwrap().text, "ツ");
        // Half-width ツ: ﾂ→ｯ→ﾂ\u{ff9e}→ﾂ.
        assert_eq!(cycle_char_variant("ﾂ", true).unwrap().text, "ｯ");
        assert_eq!(cycle_char_variant("ｯ", true).unwrap().text, "ﾂ\u{ff9e}");
        assert_eq!(cycle_char_variant("ﾂ\u{ff9e}", true).unwrap().text, "ﾂ");
    }

    #[test]
    fn cycle_char_variant_handles_latin_case_and_rejects_plain_chars() {
        let c = cycle_char_variant("a", true).unwrap();
        assert_eq!((c.index, c.kind, c.text.as_str()), (0, VariantKind::Latin, "A"));
        let c = cycle_char_variant("A", false).unwrap();
        assert_eq!((c.index, c.kind, c.text.as_str()), (1, VariantKind::Latin, "a"));
        assert_eq!(cycle_char_variant("ａ", true).unwrap().text, "Ａ");
        assert_eq!(cycle_char_variant("Ｚ", true).unwrap().text, "ｚ");
        assert_eq!(cycle_char_variant("z", true).unwrap().text, "Z");
        // No variant: ん, ー, を, 漢字, digits, punctuation, empty.
        for plain in ["", "ん", "ー", "を", "漢", "1", "１", "。", "｡", "=", "ﾝ", "ﾜ"] {
            assert_eq!(cycle_char_variant(plain, true), None, "{plain}");
            assert_eq!(cycle_char_variant(plain, false), None, "{plain} back");
        }
    }

    #[test]
    fn shift_key_codes_include_f3_charset_switch_and_custom() {
        // KEYCODE_F3 (133) is the AQUOSケータイ3 文字 key; the Android
        // constants are SWITCH_CHARSET=95 and LANGUAGE_SWITCH=204.
        assert!(is_shift_key(133, 0));
        assert!(is_shift_key(95, 0));  // SWITCH_CHARSET
        assert!(is_shift_key(204, 0)); // LANGUAGE_SWITCH
        assert!(is_shift_key(222, 222));
        assert!(!is_shift_key(131, 0)); // F1 left soft (メール)
        assert!(!is_shift_key(132, 0)); // F2 right soft (インターネット)
        assert!(!is_shift_key(134, 0)); // F4 camera/TV (OS pass-through)
        assert!(!is_shift_key(139, 0)); // F9 external display light (OS pass-through)
        assert!(!is_shift_key(205, 0));
        assert!(!is_shift_key(216, 0)); // ZENKAKU_HANKAKU
        assert!(!is_shift_key(17, 0));  // *
        assert!(!is_shift_key(222, 0));
    }

    #[test]
    fn mode_change_finalizes_a_pending_direct_character() {
        // アイウ: 2 → カ pending with the menu open (left soft is neutral
        // while a direct character is pending, so the menu state is forced
        // here): picking あ漢 (key 4) returns the pending カ as finalize so
        // Java commits it once before the new mode takes over.
        let mut k = AquosKeypad::new(Layout::Keta, InputMode::Katakana);
        k.key(2, 100); // カ pending
        k.menu = Some(3); // あ漢 selected in the open 4×3 menu
        let o = k.key(4, 300);
        assert_eq!(o.action, Action::Mode);
        assert_eq!(o.finalize, "カ");
        assert_eq!(o.pending, "");
        assert_eq!(o.mode, InputMode::Kanji);
        // The new mode starts cleanly: key 2 is か, not a cycle of カ.
        let o = k.key(2, 400);
        assert_eq!((o.action, o.text.as_str()), (Action::Append, "か"));
    }

    #[test]
    fn java_keypad_never_binds_zenzlite_to_a_hardware_key() {
        // The 文字 key used to be KEYCODE_F3 and toggle ZenzLite v2.
        // It is now Shift only (aquos.rs is_shift_key); ZenzLite v2 is
        // switched from Settings and the left-soft-key long-press quick menu.
        const SRC: &str = include_str!("../../../android/app/src/io/github/sweetime/SweetIme.java");
        let calls: Vec<&str> = SRC
            .lines()
            .filter(|line| line.contains("toggleZenzlite("))
            .map(str::trim)
            .collect();
        assert_eq!(calls.len(), 2, "toggleZenzlite may only be defined and called from the quick menu: {calls:?}");
        assert!(calls.iter().any(|l| l.contains("private void toggleZenzlite()")));
        assert!(calls.iter().any(|l| *l == "toggleZenzlite();"), "quick menu call: {calls:?}");
        // Only the quick menu's activate switch may call it.
        let quick = SRC.find("private void aquosQuickActivate").expect("aquosQuickActivate");
        let after_quick = SRC[quick..].find("toggleZenzlite();").expect("quick menu call");
        let end = SRC[quick..].find("\n    private ").map_or(SRC.len(), |i| quick + i);
        assert!(quick + after_quick < end, "toggleZenzlite() call must live inside aquosQuickActivate");
        assert!(!SRC.contains("KEYCODE_F3") || SRC.lines().all(|l| !l.contains("toggleZenzlite") || !l.contains("KEYCODE_F3")));
        assert!(!SRC.contains("AQUOS_TIMEOUT_MS = 700"), "Java timeout must match DEFAULT_TIMEOUT_MS");
        assert!(SRC.contains("AQUOS_TIMEOUT_MS = 1200"), "Java timeout must be 1200 ms");
    }


    #[test]
    fn pager_two_touch_codes_and_variants() {
        let mut k = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        // 1,1 → あ; 1,2 → い
        let o = k.key(1, 100);
        assert_eq!((o.action, o.consumed), (Action::PendingFirst, true));
        assert_eq!(o.pending, "1…");
        let o = k.key(1, 200);
        assert_eq!(
            (o.action, o.text.as_str(), o.pending.as_str()),
            (Action::Append, "あ", "あ")
        );
        // A new first digit finalizes the pending char then waits.
        let o = k.key(1, 300);
        assert_eq!((o.action, o.consumed), (Action::PendingFirst, true));
        let o = k.key(2, 400);
        assert_eq!((o.action, o.text.as_str()), (Action::Append, "い"));
        // 0,1 → わ, 0,2 → を, 0,3 → ん
        k.key(0, 500);
        assert_eq!(k.key(1, 600).text, "わ");
        k.key(0, 700);
        assert_eq!(k.key(2, 800).text, "を");
        k.key(0, 900);
        assert_eq!(k.key(3, 1000).text, "ん");
        // 2,1 → か, then * → が → か; 3,1 → さ → ざ.
        k.key(2, 1100);
        assert_eq!(k.key(1, 1200).text, "か");
        let o = k.key(KEY_STAR, 1250);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "が"));
        let o = k.key(KEY_STAR, 1260);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "か"));
        k.key(3, 1300);
        assert_eq!(k.key(1, 1400).text, "さ");
        assert_eq!(k.key(KEY_STAR, 1450).text, "ざ");
        // 6,1 → は, * * → ば → ぱ.
        k.key(6, 1500);
        assert_eq!(k.key(1, 1600).text, "は");
        assert_eq!(k.key(KEY_STAR, 1650).text, "ば");
        assert_eq!(k.key(KEY_STAR, 1660).text, "ぱ");
        // Right finalizes.
        let o = k.key(KEY_RIGHT, 1700);
        assert_eq!((o.action, o.consumed), (Action::Commit, true));
        // `80` is the empty cell of the S-Shoin matrix: emits nothing.
        k.key(8, 1800);
        let o = k.key(0, 1900);
        assert_eq!(
            (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
            (Action::Noop, "", true, "")
        );
        // 84 → ） is part of the S-Shoin matrix (no longer an unused column).
        k.key(8, 1950);
        assert_eq!(k.key(4, 1960).text, "）");
        // Clear on a lone first digit drops it (nothing was typed).
        k.key(8, 2000);
        let o = k.key(KEY_CLEAR, 2010);
        assert_eq!((o.action, o.consumed), (Action::Drop, true));
        assert_eq!(o.pending, "");
        // Clear on a resolved character cancels that character.
        k.key(2, 2100);
        assert_eq!(k.key(1, 2200).text, "か");
        let o = k.key(KEY_CLEAR, 2300);
        assert_eq!((o.action, o.consumed), (Action::Cancel, true));
        // A lone first digit times out and is dropped.
        k.key(3, 3000);
        let o = k.tick(3000 + DEFAULT_TIMEOUT_MS);
        assert_eq!((o.action, o.consumed, o.pending.as_str()), (Action::Tick, true, ""));
        // ポケベル half-width modes convert the S-Shoin matrix cell:
        // abc mode 2,1 → か (kana stays kana), 16 → a (half-width, lower).
        let mut k = AquosKeypad::new(Layout::Pager, InputMode::Alpha);
        k.key(2, 100);
        assert_eq!(k.key(1, 200).text, "か");
        let o = k.key(1, 300);
        assert_eq!(o.finalize, "か");
        assert_eq!(k.key(6, 400).text, "a");
    }

    #[test]
    fn hiragana_direct_mode_outputs_hiragana_without_conversion() {
        // あいう (code 1) is direct hiragana: finalize carries the preview text.
        let mut k = AquosKeypad::new(Layout::Keta, InputMode::Hiragana);
        assert_eq!(InputMode::Hiragana.code(), 1);
        let o = k.key(1, 100);
        assert_eq!((o.action, o.text.as_str(), o.finalize.as_str()), (Action::Append, "あ", ""));
        let o = k.key(1, 200);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "い"));
        let o = k.key(2, 300);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "か", "い")
        );
        let o = k.key(KEY_RIGHT, 400);
        assert_eq!((o.action, o.finalize.as_str()), (Action::Commit, "か"));
    }

    #[test]
    fn half_width_katakana_multitap_and_voices() {
        let mut k = AquosKeypad::new(Layout::Keta, InputMode::HalfKatakana);
        assert_eq!(InputMode::HalfKatakana.code(), 3);
        // 2 → ｶ, 2 → ｷ, * → ｷﾞ (U+FF9E), * → ｷ.
        let o = k.key(2, 100);
        assert_eq!((o.action, o.text.as_str()), (Action::Append, "ｶ"));
        let o = k.key(2, 200);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ｷ"));
        let o = k.key(KEY_STAR, 250);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ｷ\u{ff9e}"));
        let o = k.key(KEY_STAR, 260);
        assert_eq!((o.action, o.text.as_str()), (Action::Replace, "ｷ"));
        // 6 → ﾊ, * → ﾊﾞ (U+FF9E), * → ﾊﾟ (U+FF9F), * → ﾊ.
        let o = k.key(6, 300);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "ﾊ", "ｷ")
        );
        assert_eq!(k.key(KEY_STAR, 350).text, "ﾊ\u{ff9e}");
        assert_eq!(k.key(KEY_STAR, 360).text, "ﾊ\u{ff9f}");
        assert_eq!(k.key(KEY_STAR, 370).text, "ﾊ");
        // 1 → ｱ, * → ｧ (small); 4 → ﾀ, 4 → ﾁ, * → ﾁﾞ.
        assert_eq!(k.key(1, 400).text, "ｱ");
        assert_eq!(k.key(KEY_STAR, 450).text, "ｧ");
        assert_eq!(k.key(4, 500).text, "ﾀ");
        assert_eq!(k.key(4, 510).text, "ﾁ");
        assert_eq!(k.key(KEY_STAR, 520).text, "ﾁ\u{ff9e}");
        // Right commits the direct preview.
        let o = k.key(KEY_RIGHT, 600);
        assert_eq!((o.action, o.finalize.as_str()), (Action::Commit, "ﾁ\u{ff9e}"));
    }

    #[test]
    fn pager_sshoin_matrix_in_half_width_katakana_mode_is_halfwidth() {
        // ポケベル ｱｲｳ: the S-Shoin matrix positions stay the same, but the
        // output is converted to half-width: kana → half-width katakana,
        // ゛/゜ → combining ﾞ/ﾟ (ｶ + ﾞ = ｶﾞ), full-width Latin, digits and
        // symbols → ASCII (`?` `!` `(` `)` `#` `_` `/` `¥` `&` …).
        let cell = |first: i32, second: i32| -> String {
            let mut k = AquosKeypad::new(Layout::Pager, InputMode::HalfKatakana);
            k.key(first, 100);
            k.key(second, 110).text
        };
        // 2,1 → ｶ, * → ｶﾞ → ｶ.
        let mut k = AquosKeypad::new(Layout::Pager, InputMode::HalfKatakana);
        k.key(2, 100);
        assert_eq!(k.key(1, 200).text, "ｶ");
        assert_eq!(k.key(KEY_STAR, 250).text, "ｶ\u{ff9e}");
        assert_eq!(k.key(KEY_STAR, 260).text, "ｶ");
        // 6,1 → ﾊ, * → ﾊﾞ, * → ﾊﾟ, * → ﾊ.
        k.key(6, 300);
        assert_eq!(k.key(1, 400).text, "ﾊ");
        assert_eq!(k.key(KEY_STAR, 450).text, "ﾊ\u{ff9e}");
        assert_eq!(k.key(KEY_STAR, 460).text, "ﾊ\u{ff9f}");
        assert_eq!(k.key(KEY_STAR, 470).text, "ﾊ");
        // 4,3 → ﾂ, * → ｯ (small), * → ﾂﾞ, * → ﾂ.
        k.key(4, 500);
        assert_eq!(k.key(3, 600).text, "ﾂ");
        assert_eq!(k.key(KEY_STAR, 650).text, "ｯ");
        assert_eq!(k.key(KEY_STAR, 660).text, "ﾂ\u{ff9e}");
        assert_eq!(k.key(KEY_STAR, 670).text, "ﾂ");
        // 21 04 → ｶ + ﾞ = ｶﾞ on the editor (Sim mirrors the Java preview).
        let mut s = Sim::new(Layout::Pager, InputMode::HalfKatakana);
        s.tap(2);
        s.tap(1);
        s.tap(0);
        s.tap(4);
        assert_eq!(s.text(), "ｶ\u{ff9e}");
        s.tap(6);
        s.tap(1);
        s.tap(0);
        s.tap(5);
        assert_eq!(s.text(), "ｶ\u{ff9e}ﾊ\u{ff9f}");
        // Representative cells: digits, Latin and every symbol become half-width.
        assert_eq!(cell(0, 1), "ﾜ");
        assert_eq!(cell(0, 4), "\u{ff9e}"); // ゛ → combining ﾞ
        assert_eq!(cell(0, 5), "\u{ff9f}"); // ゜ → combining ﾟ
        assert_eq!(cell(0, 6), "6");
        assert_eq!(cell(1, 6), "A");
        assert_eq!(cell(6, 7), "?");
        assert_eq!(cell(6, 8), "!");
        assert_eq!(cell(6, 9), "ｰ");
        assert_eq!(cell(6, 0), "/");
        assert_eq!(cell(7, 6), "¥");
        assert_eq!(cell(7, 7), "&");
        assert_eq!(cell(8, 2), "(");
        assert_eq!(cell(8, 4), ")");
        assert_eq!(cell(8, 6), "*");
        assert_eq!(cell(8, 7), "#");
        assert_eq!(cell(8, 8), "_");
        assert_eq!(cell(8, 0), "");
        // Every cell of the 100-code matrix emits no full-width ASCII and no
        // hiragana in ｱｲｳ mode (kana, letters, digits and symbols are half-width;
        // the emoji cells ♥ ⌚ ☎ ☕ stay as they are, 80 emits nothing).
        for first in 0..=9u8 {
            for second in 0..=9u8 {
                let text = cell(first as i32, second as i32);
                for c in text.chars() {
                    assert!(
                        !('\u{ff01}'..='\u{ff5e}').contains(&c),
                        "{first}{second} = {text:?} must be half-width"
                    );
                    assert!(
                        !('\u{3041}'..='\u{3096}').contains(&c) && c != '゛' && c != '゜',
                        "{first}{second} = {text:?} must not be hiragana"
                    );
                }
            }
        }
    }

    #[test]
    fn pager_full_width_modes_keep_the_sshoin_matrix() {
        // The full-width modes keep the exact S-Shoin measured matrix: kana
        // and full-width Latin / symbols / digits as measured.
        for mode in [
            InputMode::Kanji, InputMode::Hiragana, InputMode::Katakana,
            InputMode::FullAlpha, InputMode::FullAlphaUpper,
        ] {
            for (first, second, want) in [
                (2, 1, "か"), (6, 1, "は"), (1, 6, "Ａ"), (6, 7, "？"), (6, 8, "！"),
                (8, 2, "（"), (8, 7, "＃"), (0, 6, "６"),
            ] {
                let mut k = AquosKeypad::new(Layout::Pager, mode);
                k.key(first, 100);
                assert_eq!(k.key(second, 200).text, want, "{mode:?} {first}{second}");
            }
        }
    }

    #[test]
    fn pager_alpha_upper_digit_symbol_modes_convert_to_halfwidth() {
        let cell = |mode: InputMode, first: i32, second: i32| -> String {
            let mut k = AquosKeypad::new(Layout::Pager, mode);
            k.key(first, 100);
            k.key(second, 110).text
        };
        // abc: full-width Latin → ASCII lower; digits and ASCII-looking
        // symbols → ASCII; kana cells stay kana.
        let mut k = AquosKeypad::new(Layout::Pager, InputMode::Alpha);
        k.key(1, 100);
        assert_eq!(k.key(6, 200).text, "a");
        // * cycles a → A → a.
        assert_eq!(k.key(KEY_STAR, 250).text, "A");
        assert_eq!(k.key(KEY_STAR, 260).text, "a");
        // 2,1 → か (kana stays kana in abc mode), finalising the previous a.
        let o = k.key(2, 300);
        assert_eq!((o.action, o.finalize.as_str()), (Action::PendingFirst, "a"));
        let o = k.key(1, 400);
        assert_eq!((o.text.as_str(), o.finalize.as_str()), ("か", ""));
        for (first, second, want) in [
            (6, 7, "?"), (6, 8, "!"), (6, 0, "/"), (7, 6, "¥"), (7, 7, "&"),
            (8, 2, "("), (8, 4, ")"), (8, 6, "*"), (8, 7, "#"), (8, 8, "_"),
            (0, 6, "6"), (9, 6, "1"), (1, 6, "a"), (1, 7, "b"), (6, 1, "は"),
        ] {
            assert_eq!(cell(InputMode::Alpha, first, second), want, "abc {first}{second}");
        }
        // One-shot Shift in abc: 16 → A, then back to lower case.
        let mut s = AquosKeypad::new(Layout::Pager, InputMode::Alpha);
        s.key(KEY_MODE, 100);
        s.key(1, 200);
        let o = s.key(6, 300);
        assert_eq!((o.action, o.text.as_str(), o.shift), (Action::Append, "A", false));
        s.key(1, 400);
        assert_eq!(s.key(6, 500).text, "a");
        // ABC: always upper case, no Shift needed.
        assert_eq!(cell(InputMode::AlphaUpper, 1, 6), "A");
        assert_eq!(cell(InputMode::AlphaUpper, 2, 6), "F");
        assert_eq!(cell(InputMode::AlphaUpper, 6, 7), "?");
        assert_eq!(cell(InputMode::AlphaUpper, 6, 0), "/");
        // 記号: symbols and punctuation come out as ASCII half-width (for
        // example `67`→?, `84`→), `04`→ﾞ, `05`→ﾟ); the full-width symbols remain
        // available in the full-width modes (Kanji etc.).
        for (first, second, want) in [
            (6, 7, "?"), (6, 8, "!"), (6, 0, "/"), (7, 6, "¥"), (7, 7, "&"),
            (8, 2, "("), (8, 4, ")"), (8, 6, "*"), (8, 7, "#"), (8, 8, "_"),
            (1, 6, "A"), (0, 6, "6"), (2, 1, "か"), (0, 4, "\u{ff9e}"), (0, 5, "\u{ff9f}"),
        ] {
            assert_eq!(cell(InputMode::Symbol, first, second), want, "記号 {first}{second}");
        }
        // 記号 mode matrix: no full-width ASCII and no spacing ゛ / ゜ in any cell.
        for first in 0..=9u8 {
            for second in 0..=9u8 {
                let text = cell(InputMode::Symbol, first as i32, second as i32);
                assert!(
                    !text.chars().any(|c| ('\u{ff01}'..='\u{ff5e}').contains(&c)
                        || c == '゛' || c == '゜'),
                    "記号 {first}{second} = {text:?} must be half-width"
                );
            }
        }
        // 123 in ポケベル is the direct half-width digit (each key is the digit).
        let mut d = AquosKeypad::new(Layout::Pager, InputMode::Digit);
        assert_eq!(d.key(7, 100).text, "7");
        assert_eq!(d.key(8, 200).text, "8");
    }

    #[test]
    fn pager_sshoin_matrix_every_two_touch_code() {
        // Exact S-Shoin measured ポケベル (2-touch) matrix, columns in phone
        // order `1 2 3 4 5 6 7 8 9 0`. Every ASCII-looking letter / digit /
        // symbol is FULL-WIDTH; `80` emits nothing.
        let expect: [[&str; 10]; 10] = [
            ["わ", "を", "ん", "゛", "゜", "６", "７", "８", "９", "０"], // 01..00
            ["あ", "い", "う", "え", "お", "Ａ", "Ｂ", "Ｃ", "Ｄ", "Ｅ"], // 11..10
            ["か", "き", "く", "け", "こ", "Ｆ", "Ｇ", "Ｈ", "Ｉ", "Ｊ"], // 21..20
            ["さ", "し", "す", "せ", "そ", "Ｋ", "Ｌ", "Ｍ", "Ｎ", "Ｏ"], // 31..30
            ["た", "ち", "つ", "て", "と", "Ｐ", "Ｑ", "Ｒ", "Ｓ", "Ｔ"], // 41..40
            ["な", "に", "ぬ", "ね", "の", "Ｕ", "Ｖ", "Ｗ", "Ｘ", "Ｙ"], // 51..50
            ["は", "ひ", "ふ", "へ", "ほ", "Ｚ", "？", "！", "ー", "／"], // 61..60
            ["ま", "み", "む", "め", "も", "￥", "＆", "⌚", "☎", "☕"], // 71..70
            ["や", "（", "ゆ", "）", "よ", "＊", "＃", "＿", "♥", ""],   // 81..80 (80 = 無)
            ["ら", "り", "る", "れ", "ろ", "１", "２", "３", "４", "５"], // 91..90
        ];
        let mut checked = 0;
        for first in 0..=9u8 {
            for second in 0..=9u8 {
                let mut k = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
                let o = k.key(first as i32, 100);
                assert_eq!(
                    (o.action, o.consumed),
                    (Action::PendingFirst, true),
                    "{first}{second} first digit"
                );
                let o = k.key(second as i32, 200);
                let col = if second == 0 { 9 } else { (second as usize) - 1 };
                let want = expect[first as usize][col];
                if want.is_empty() {
                    // 80: emits nothing, consumes the code and clears pending.
                    assert_eq!((first, second), (8, 0), "only 80 is empty");
                    assert_eq!(
                        (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
                        (Action::Noop, "", true, ""),
                        "{first}{second}"
                    );
                } else {
                    assert_eq!(
                        (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
                        (Action::Append, want, true, want),
                        "{first}{second}"
                    );
                    // Every ASCII-looking spelling in the matrix is full-width.
                    assert!(
                        !want.chars().any(|c| c.is_ascii()),
                        "{first}{second} = {want:?} must be full-width"
                    );
                }
                assert_eq!((o.mode, o.menu), (InputMode::Kanji, -1));
                checked += 1;
            }
        }
        assert_eq!(checked, 100, "every 2-touch code checked");
    }

    #[test]
    fn pager_sshoin_star_cycle_and_leading_noops() {
        // 61 → は, 61* → ば, 61** → ぱ, 61*** → は, 61**** → ば.
        let mut k = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        k.key(6, 100);
        assert_eq!(k.key(1, 200).text, "は");
        for want in ["ば", "ぱ", "は", "ば"] {
            let o = k.key(KEY_STAR, 210);
            assert_eq!((o.action, o.text.as_str()), (Action::Replace, want));
        }
        // 43 → つ, 43* → っ, 43** → づ, 43*** → つ, 43**** → っ.
        let mut k = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        k.key(4, 100);
        assert_eq!(k.key(3, 200).text, "つ");
        for want in ["っ", "づ", "つ", "っ"] {
            let o = k.key(KEY_STAR, 210);
            assert_eq!((o.action, o.text.as_str()), (Action::Replace, want));
        }
        // Leading `*` and `#` do nothing (consumed, no text, no pending).
        let mut k = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        for key in [KEY_STAR, KEY_POUND] {
            let o = k.key(key, 100);
            assert_eq!(
                (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
                (Action::Noop, "", true, "")
            );
        }
        // `#` does nothing even while a character is pending (never emits a
        // symbol and does not change the pending character).
        k.key(6, 200);
        assert_eq!(k.key(1, 210).text, "は");
        let o = k.key(KEY_POUND, 220);
        assert_eq!(
            (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
            (Action::Noop, "", true, "は")
        );
        // After that, `*` still cycles the pending は.
        assert_eq!(k.key(KEY_STAR, 230).text, "ば");
    }

    #[test]
    fn keta_sshoin_star_loop_and_idle_enter() {
        // Idle `*` in ケータイ入力 = 改行 (Enter), consumed.
        let mut k = kp();
        let o = k.key(KEY_STAR, 100);
        assert_eq!(
            (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
            (Action::Enter, "\n", true, "")
        );
        // 6 → は, 6* → ば, 6** → ぱ, 6*** → は, 6**** → ば.
        let mut k = kp();
        assert_eq!(k.key(6, 100).text, "は");
        for want in ["ば", "ぱ", "は", "ば"] {
            let o = k.key(KEY_STAR, 110);
            assert_eq!((o.action, o.text.as_str()), (Action::Replace, want));
        }
        // 444 → つ, 444* → っ, 444** → づ, 444*** → つ, 444**** → っ.
        let mut k = kp();
        k.key(4, 100);
        k.key(4, 110);
        assert_eq!(k.key(4, 120).text, "つ");
        for want in ["っ", "づ", "つ", "っ"] {
            let o = k.key(KEY_STAR, 130);
            assert_eq!((o.action, o.text.as_str()), (Action::Replace, want));
        }
        // The same loop in あいう (direct hiragana) mode.
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Hiragana);
        d.key(4, 100);
        d.key(4, 110);
        assert_eq!(d.key(4, 120).text, "つ");
        assert_eq!(d.key(KEY_STAR, 130).text, "っ");
        assert_eq!(d.key(KEY_STAR, 140).text, "づ");
        assert_eq!(d.key(KEY_STAR, 150).text, "つ");
        assert_eq!(d.key(KEY_STAR, 160).text, "っ");
        let o = d.key(KEY_RIGHT, 170);
        assert_eq!((o.action, o.finalize.as_str()), (Action::Commit, "っ"));
    }

    #[test]
    fn keta_sshoin_digit_loops_four_eight_zero() {
        // 4: たちつてとっ loop.
        let mut k = kp();
        let four = ["た", "ち", "つ", "て", "と", "っ", "た"];
        for (i, want) in four.iter().enumerate() {
            let o = k.key(4, 100 + i as u64);
            let action = if i == 0 { Action::Append } else { Action::Replace };
            assert_eq!((o.action, o.text.as_str()), (action, *want), "4 tap {}", i + 1);
        }
        // 8: やゆよゃゅょ loop.
        let mut k = kp();
        let eight = ["や", "ゆ", "よ", "ゃ", "ゅ", "ょ", "や"];
        for (i, want) in eight.iter().enumerate() {
            let o = k.key(8, 100 + i as u64);
            let action = if i == 0 { Action::Append } else { Action::Replace };
            assert_eq!((o.action, o.text.as_str()), (action, *want), "8 tap {}", i + 1);
        }
        // 0: わをんゎー〜　 (full-width space last) loop.
        let mut k = kp();
        let zero = ["わ", "を", "ん", "ゎ", "ー", "〜", "　", "わ"];
        for (i, want) in zero.iter().enumerate() {
            let o = k.key(0, 100 + i as u64);
            let action = if i == 0 { Action::Append } else { Action::Replace };
            assert_eq!((o.action, o.text.as_str()), (action, *want), "0 tap {}", i + 1);
            assert_eq!(o.text.chars().count(), 1, "one character per tap");
        }
        // 1 2 3 5 6 7 9 keep their plain kana rows and loop.
        for (key, row) in [
            (1u8, "あいうえお"),
            (2, "かきくけこ"),
            (3, "さしすせそ"),
            (5, "なにぬねの"),
            (6, "はひふへほ"),
            (7, "まみむめも"),
            (9, "らりるれろ"),
        ] {
            let mut k = kp();
            for (i, want) in row.chars().enumerate() {
                let o = k.key(key as i32, 100 + i as u64);
                assert_eq!(o.text, want.to_string(), "key {key} tap {}", i + 1);
            }
            let o = k.key(key as i32, 200);
            assert_eq!(o.text, row.chars().next().unwrap().to_string(), "key {key} loop");
        }
        // `#` punctuation loop in the あ漢 reading: 、 。 ？ ！ ・ 　 、
        let mut s = Sim::new(Layout::Keta, InputMode::Kanji);
        let mut want_reading = String::new();
        for (i, ch) in ["、", "。", "？", "！", "・", "　", "、", "。"].iter().enumerate() {
            s.tap(KEY_POUND);
            if i == 0 {
                want_reading.push_str(ch);
            } else {
                want_reading.pop();
                want_reading.push_str(ch);
            }
            assert_eq!(s.reading, want_reading, "# tap {}", i + 1);
        }
    }

    #[test]
    fn full_width_alpha_shift_toggle_and_full_width_digits() {
        let mut k = AquosKeypad::new(Layout::Keta, InputMode::FullAlpha);
        assert_eq!(InputMode::FullAlpha.code(), 5);
        // ａｂｃ: 2 → ａ, 2 → ｂ.
        assert_eq!(k.key(2, 100).text, "ａ");
        assert_eq!(k.key(2, 200).text, "ｂ");
        // Shift ON via 文字, then the next character is upper case: Ｄ.
        let o = k.key(KEY_MODE, 300);
        assert_eq!((o.action, o.text.as_str(), o.shift), (Action::Shift, "on", true));
        let o = k.key(3, 400);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str(), o.shift),
            (Action::Append, "Ｄ", "ｂ", false)
        );
        // Cycling the same key group keeps this character upper case (Ｅ).
        assert_eq!(k.key(3, 500).text, "Ｅ");
        // Shift ON, then Shift OFF (press again) before typing: stays lower.
        assert!(k.key(KEY_MODE, 600).shift);
        let o = k.key(KEY_MODE, 700);
        assert_eq!((o.action, o.text.as_str(), o.shift), (Action::Shift, "off", false));
        let o = k.key(2, 800);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str(), o.shift),
            (Action::Append, "ａ", "Ｅ", false)
        );
        // １２３: each key is the full-width digit itself.
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::FullDigit);
        let o = d.key(3, 100);
        assert_eq!((o.action, o.text.as_str()), (Action::Append, "３"));
        let o = d.key(5, 200);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "５", "３")
        );
        let o = d.key(0, 300);
        assert_eq!((o.action, o.text.as_str(), o.finalize.as_str()), (Action::Append, "０", "５"));
        // １２３ pager mode also types the full-width digit directly.
        let mut p = AquosKeypad::new(Layout::Pager, InputMode::FullDigit);
        assert_eq!(p.key(7, 100).text, "７");
        assert_eq!(p.key(8, 200).text, "８");
    }

    #[test]
    fn shift_toggle_uppercases_one_char_in_abc_and_resets() {
        let mut k = AquosKeypad::new(Layout::Keta, InputMode::Alpha);
        assert_eq!(InputMode::Alpha.code(), 4);
        let o = k.key(KEY_MODE, 100);
        assert_eq!((o.action, o.text.as_str(), o.shift), (Action::Shift, "on", true));
        let o = k.key(2, 200);
        assert_eq!((o.action, o.text.as_str(), o.shift), (Action::Append, "A", false));
        // Cycling the same group stays upper case for this character.
        let o = k.key(2, 300);
        assert_eq!((o.action, o.text.as_str(), o.shift), (Action::Replace, "B", false));
        let o = k.key(3, 400);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str(), o.shift),
            (Action::Append, "d", "B", false)
        );
        // Shift twice is OFF again.
        assert!(k.key(KEY_MODE, 500).shift);
        let o = k.key(KEY_MODE, 600);
        assert_eq!((o.action, o.shift), (Action::Shift, false));
        // ABC mode (caps lock style) is upper case without Shift.
        let mut u = AquosKeypad::new(Layout::Keta, InputMode::AlphaUpper);
        assert_eq!(u.key(2, 100).text, "A");
        assert_eq!(u.key(2, 200).text, "B");
        let mut fu = AquosKeypad::new(Layout::Keta, InputMode::FullAlphaUpper);
        assert_eq!(fu.key(2, 100).text, "Ａ");
        assert_eq!(fu.key(2, 200).text, "Ｂ");
    }

    #[test]
    fn mode_menu_has_finalized_twelve_key_layout() {
        let keys: Vec<_> = MODE_MENU.iter().map(|e| e.0).collect();
        assert_eq!(keys, [1, 2, 3, 4, 5, 6, 7, 8, 9, KEY_STAR, 0, KEY_POUND]);
        let labels: Vec<_> = MODE_MENU.iter().map(|e| e.1).collect();
        assert_eq!(
            labels,
            [
                "あいう", "アイウ", "ｱｲｳ", "あ漢", "abc", "ａｂｃ", "123", "１２３", "記号",
                "ABC", "ＡＢＣ", "閉じる"
            ]
        );
        let modes: Vec<_> = MODE_MENU.iter().map(|e| e.2).collect();
        assert_eq!(
            modes,
            [
                Some(InputMode::Hiragana),
                Some(InputMode::Katakana),
                Some(InputMode::HalfKatakana),
                Some(InputMode::Kanji),
                Some(InputMode::Alpha),
                Some(InputMode::FullAlpha),
                Some(InputMode::Digit),
                Some(InputMode::FullDigit),
                Some(InputMode::Symbol),
                Some(InputMode::AlphaUpper),
                Some(InputMode::FullAlphaUpper),
                None
            ]
        );
        // あ漢 is the default mode (code 0).
        assert_eq!(InputMode::default_mode(), InputMode::Kanji);
        assert_eq!(InputMode::Kanji.code(), 0);
        for (code, mode) in (0..=10).zip([
            InputMode::Kanji,
            InputMode::Hiragana,
            InputMode::Katakana,
            InputMode::HalfKatakana,
            InputMode::Alpha,
            InputMode::FullAlpha,
            InputMode::Digit,
            InputMode::FullDigit,
            InputMode::Symbol,
            InputMode::AlphaUpper,
            InputMode::FullAlphaUpper,
        ]) {
            assert_eq!(InputMode::from_code(code), mode);
            assert_eq!(mode.code(), code);
        }
        // Status-bar badges.
        assert_eq!(InputMode::Kanji.badge(), "あ漢");
        assert_eq!(InputMode::Hiragana.badge(), "あ");
        assert_eq!(InputMode::Katakana.badge(), "ア");
        assert_eq!(InputMode::HalfKatakana.badge(), "ｱ");
        assert_eq!(InputMode::Alpha.badge(), "abc");
        assert_eq!(InputMode::FullAlpha.badge(), "ａｂｃ");
        assert_eq!(InputMode::Digit.badge(), "123");
        assert_eq!(InputMode::FullDigit.badge(), "１２３");
        assert_eq!(InputMode::Symbol.badge(), "記");
        assert_eq!(InputMode::AlphaUpper.badge(), "ABC");
        assert_eq!(InputMode::FullAlphaUpper.badge(), "ＡＢＣ");
    }

    #[test]
    fn left_soft_short_opens_menu_and_long_opens_quick_menu() {
        // Pure timing helper: short < 600 ms <= long.
        assert_eq!(left_soft_press(0), LeftSoftPress::Short);
        assert_eq!(left_soft_press(599), LeftSoftPress::Short);
        assert_eq!(left_soft_press(600), LeftSoftPress::Long);
        assert_eq!(left_soft_press(1500), LeftSoftPress::Long);

        let mut k = kp();
        // Idle short press opens the 12-key menu at the current mode (あ漢).
        let o = k.key(KEY_SOFT_LEFT, 100);
        assert_eq!((o.action, o.consumed, o.menu), (Action::Menu, true, 3));
        assert_eq!(o.text, "あ漢");
        // Short press again closes it.
        let o = k.key(KEY_SOFT_LEFT, 200);
        assert_eq!((o.action, o.menu), (Action::Menu, -1));
        // Idle long press opens the quick menu (Java side overlay).
        let o = k.key(KEY_SOFT_LEFT_LONG, 900);
        assert_eq!((o.action, o.consumed, o.menu), (Action::QuickMenu, true, -1));
        // While composing, both left-soft presses are neutral (no menu).
        let mut c = kp();
        c.set_composing(true);
        let o = c.key(KEY_SOFT_LEFT, 100);
        assert_eq!((o.action, o.consumed, o.menu), (Action::Noop, true, -1));
        let o = c.key(KEY_SOFT_LEFT_LONG, 800);
        assert_eq!((o.action, o.consumed, o.menu), (Action::Noop, true, -1));
        // While a direct-mode character is pending, also neutral.
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Katakana);
        d.key(2, 100);
        let o = d.key(KEY_SOFT_LEFT, 150);
        assert_eq!((o.action, o.menu), (Action::Noop, -1));
        let o = d.key(KEY_SOFT_LEFT_LONG, 900);
        assert_eq!((o.action, o.menu), (Action::Noop, -1));
    }

    #[test]
    fn menu_twelve_key_jumps_dpad_grid_and_close() {
        // Every key of the 4×3 grid picks its mode directly.
        for (key, want) in [
            (1, InputMode::Hiragana),
            (2, InputMode::Katakana),
            (3, InputMode::HalfKatakana),
            (4, InputMode::Kanji),
            (5, InputMode::Alpha),
            (6, InputMode::FullAlpha),
            (7, InputMode::Digit),
            (8, InputMode::FullDigit),
            (9, InputMode::Symbol),
            (KEY_STAR, InputMode::AlphaUpper),
            (0, InputMode::FullAlphaUpper),
        ] {
            let mut k = kp();
            let o = k.key(KEY_SOFT_LEFT, 100);
            assert_eq!((o.action, o.menu), (Action::Menu, 3));
            let o = k.key(key, 200);
            assert_eq!((o.action, o.mode, o.menu), (Action::Mode, want, -1), "key {key}");
        }
        // `#` closes the menu without changing the mode.
        let mut k = kp();
        k.key(KEY_SOFT_LEFT, 100);
        let o = k.key(KEY_POUND, 200);
        assert_eq!((o.action, o.mode, o.menu, o.text.as_str()), (Action::Menu, InputMode::Kanji, -1, ""));
        // D-pad moves through the 4×3 grid: from 3 (あ漢) down → 6 (123),
        // down → 9 (ABC), down → wraps to 0 (あいう), up → 9, right → 10,
        // right → 11, left → 10, up → 7 (１２３).
        let mut k = kp();
        k.key(KEY_SOFT_LEFT, 100);
        let o = k.key(KEY_DOWN, 110);
        assert_eq!((o.text.as_str(), o.menu), ("123", 6));
        let o = k.key(KEY_DOWN, 120);
        assert_eq!((o.text.as_str(), o.menu), ("ABC", 9));
        let o = k.key(KEY_DOWN, 130);
        assert_eq!((o.text.as_str(), o.menu), ("あいう", 0));
        let o = k.key(KEY_UP, 140);
        assert_eq!((o.text.as_str(), o.menu), ("ABC", 9));
        let o = k.key(KEY_RIGHT, 150);
        assert_eq!((o.text.as_str(), o.menu), ("ＡＢＣ", 10));
        let o = k.key(KEY_RIGHT, 160);
        assert_eq!((o.text.as_str(), o.menu), ("閉じる", 11));
        let o = k.key(KEY_LEFT, 170);
        assert_eq!((o.text.as_str(), o.menu), ("ＡＢＣ", 10));
        let o = k.key(KEY_UP, 180);
        assert_eq!((o.text.as_str(), o.menu), ("１２３", 7));
        // Center picks the highlighted entry.
        let o = k.key(KEY_CENTER, 190);
        assert_eq!((o.action, o.mode, o.menu), (Action::Mode, InputMode::FullDigit, -1));
        // Clear closes without changing the mode; right soft closes too.
        let mut k = kp();
        k.key(KEY_SOFT_LEFT, 100);
        let o = k.key(KEY_CLEAR, 110);
        assert_eq!((o.action, o.mode, o.menu), (Action::Menu, InputMode::Kanji, -1));
        k.key(KEY_SOFT_LEFT, 200);
        let o = k.key(KEY_SOFT_RIGHT, 210);
        assert_eq!((o.action, o.mode, o.menu), (Action::Menu, InputMode::Kanji, -1));
        // 「文字」 toggles Shift and closes the menu.
        k.key(KEY_SOFT_LEFT, 300);
        let o = k.key(KEY_MODE, 310);
        assert_eq!((o.action, o.menu, o.shift), (Action::Shift, -1, true));
        // While a direct-mode character is pending the left soft key is
        // neutral too: the menu never opens until the character is finalized.
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Katakana);
        d.key(2, 100);
        d.key(2, 110); // キ pending
        let o = d.key(KEY_SOFT_LEFT, 200);
        assert_eq!((o.action, o.menu, o.pending.as_str()), (Action::Noop, -1, "キ"));
    }

    #[test]
    fn star_and_pound_follow_sshoin_rules_while_menu_closed() {
        // ケータイ入力: `*` with nothing pending is 改行 (Enter), never a menu.
        let mut k = kp();
        let o = k.key(KEY_STAR, 100);
        assert_eq!(
            (o.action, o.text.as_str(), o.consumed, o.menu),
            (Action::Enter, "\n", true, -1)
        );
        // ケータイ入力: `#` continuous-tap punctuation loop:
        // # → 、, ## → 。, ### → ？, #### → ！, ##### → ・, ###### → 　,
        // ####### → 、 (loop).
        assert_eq!(PUNCT_CYCLE, ["、", "。", "？", "！", "・", "　"]);
        let mut k = kp();
        let want = ["、", "。", "？", "！", "・", "　", "、", "。"];
        for (i, w) in want.iter().enumerate() {
            let o = k.key(KEY_POUND, 100 + i as u64);
            let action = if i == 0 { Action::Append } else { Action::Replace };
            assert_eq!(
                (o.action, o.text.as_str(), o.consumed),
                (action, *w, true),
                "# tap {}",
                i + 1
            );
            assert_eq!(o.pending, *w);
            assert_eq!(o.mode, InputMode::Kanji);
        }
        // A pending kana is finalised first: in あ漢 it is already in the
        // engine reading (finalize empty), in direct あいう the preview is
        // returned as finalize.
        let mut k = kp();
        k.key(2, 100); // か pending
        let o = k.key(KEY_POUND, 110);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "、", "")
        );
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Hiragana);
        d.key(2, 100); // か preview
        let o = d.key(KEY_POUND, 110);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "、", "か")
        );
        // A digit after punctuation finalises the punctuation and starts the
        // next character.
        let o = d.key(1, 120);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "あ", "、")
        );
        // `*` while a `#` punctuation char is pending is not a convertible
        // target: ケータイ入力 → 改行 (finalising the punctuation).
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Hiragana);
        d.key(KEY_POUND, 100); // 、 pending
        let o = d.key(KEY_STAR, 110);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str(), o.pending.as_str()),
            (Action::Enter, "\n", "、", "")
        );
        // `#` after a variant-pending kana also finalises it and starts 、.
        let mut v = kp();
        v.key(6, 100); // は
        v.key(KEY_STAR, 110); // ば
        let o = v.key(KEY_POUND, 120);
        assert_eq!(
            (o.action, o.text.as_str(), o.finalize.as_str()),
            (Action::Append, "、", "")
        );
        // Pager: `#` does nothing at all (leading or with a pending char).
        let mut p = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        let o = p.key(KEY_POUND, 100);
        assert_eq!(
            (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
            (Action::Noop, "", true, "")
        );
        p.key(2, 110);
        p.key(1, 120); // か pending
        let o = p.key(KEY_POUND, 130);
        assert_eq!(
            (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
            (Action::Noop, "", true, "か")
        );
        assert_eq!(p.key(KEY_STAR, 140).text, "が"); // pending か still convertible
        // Pager: leading `*` does nothing; a waiting first digit is left alone.
        let mut p = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        let o = p.key(KEY_STAR, 100);
        assert_eq!(
            (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
            (Action::Noop, "", true, "")
        );
        p.key(3, 110);
        let o = p.key(KEY_STAR, 120);
        assert_eq!(
            (o.action, o.consumed, o.pending.as_str()),
            (Action::Noop, true, "3…")
        );
        // `#` never cycles the mode (the old behaviour is gone).
        let mut k = kp();
        k.key(KEY_POUND, 100);
        assert_eq!(k.mode(), InputMode::Kanji);
    }

    #[test]
    fn pound_key_loop_is_mode_dependent_in_keta() {
        // The `#` loop of every character type: full-width kana, half-width
        // katakana (half-width ? ! and space), half-width ASCII, full-width ASCII.
        assert_eq!(PUNCT_CYCLE, ["、", "。", "？", "！", "・", "　"]);
        assert_eq!(PUNCT_CYCLE_HALF_KANA, ["､", "｡", "?", "!", "･", " "]);
        assert_eq!(PUNCT_CYCLE_HALF_ASCII, [".", ",", "?", "!", "-", "_", " "]);
        assert_eq!(PUNCT_CYCLE_FULL_ASCII, ["．", "，", "？", "！", "－", "＿", "　"]);
        let cases: [(InputMode, &[&str]); 11] = [
            (InputMode::Kanji, &PUNCT_CYCLE),
            (InputMode::Hiragana, &PUNCT_CYCLE),
            (InputMode::Katakana, &PUNCT_CYCLE),
            (InputMode::HalfKatakana, &PUNCT_CYCLE_HALF_KANA),
            (InputMode::Alpha, &PUNCT_CYCLE_HALF_ASCII),
            (InputMode::AlphaUpper, &PUNCT_CYCLE_HALF_ASCII),
            (InputMode::Digit, &PUNCT_CYCLE_HALF_ASCII),
            (InputMode::Symbol, &PUNCT_CYCLE_HALF_ASCII),
            (InputMode::FullAlpha, &PUNCT_CYCLE_FULL_ASCII),
            (InputMode::FullAlphaUpper, &PUNCT_CYCLE_FULL_ASCII),
            (InputMode::FullDigit, &PUNCT_CYCLE_FULL_ASCII),
        ];
        for (mode, cycle) in cases {
            assert_eq!(punct_cycle(mode), cycle, "{mode:?}");
            let mut k = AquosKeypad::new(Layout::Keta, mode);
            // Every entry, then wrap back to the first.
            for (i, want) in cycle.iter().chain(cycle.iter()).enumerate() {
                let o = k.key(KEY_POUND, 100 + i as u64);
                let action = if i == 0 { Action::Append } else { Action::Replace };
                assert_eq!(
                    (o.action, o.text.as_str(), o.consumed, o.mode),
                    (action, *want, true, mode),
                    "{mode:?} # tap {}", i + 1
                );
                assert_eq!(o.pending, *want, "{mode:?} pending");
            }
            // あいう直入力: the preview is returned as finalize when `#`
            // replaces a pending kana (in あ漢 the engine reading already holds it).
            let mut d = AquosKeypad::new(Layout::Keta, mode);
            d.key(2, 100); // か (or its half-width/alpha equivalent)
            let o = d.key(KEY_POUND, 110);
            assert_eq!((o.action, o.consumed, o.text.as_str()), (Action::Append, true, cycle[0]));
            if mode == InputMode::Kanji {
                assert_eq!(o.finalize, "", "あ漢 kana is already in the engine reading");
            } else {
                assert!(!o.finalize.is_empty(), "{mode:?} pending kana must be finalised first");
            }
            // A digit after the loop finalises the punctuation and starts the next char.
            let o = d.key(1, 120);
            let next = d.current_text(d.pending.unwrap()).unwrap();
            let want_fin = if mode == InputMode::Kanji { "" } else { cycle[0] };
            assert_eq!(
                (o.action, o.text.as_str(), o.finalize.as_str()),
                (Action::Append, next.as_str(), want_fin),
                "{mode:?} digit after the # loop"
            );
        }
        // The half-width modes never emit full-width ？ ！ or the full-width space.
        for mode in [InputMode::HalfKatakana, InputMode::Alpha, InputMode::AlphaUpper, InputMode::Digit, InputMode::Symbol] {
            for entry in punct_cycle(mode) {
                assert!(
                    !entry.chars().any(|c| ('\u{ff01}'..='\u{ff5e}').contains(&c) || c == '\u{3000}'),
                    "{mode:?} `#` emitted full-width {entry:?}"
                );
            }
        }
    }

    #[test]
    fn pound_key_in_pager_is_halfwidth_loop_in_halfwidth_modes_only() {
        // ポケベル: the half-width modes (ｱｲｳ / abc / ABC / 123 / 記号) get the
        // half-width punctuation loop; the full-width modes keep the S-Shoin
        // rule (`#` does nothing).
        let half_modes: [(InputMode, &[&str]); 5] = [
            (InputMode::HalfKatakana, &PUNCT_CYCLE_HALF_KANA),
            (InputMode::Alpha, &PUNCT_CYCLE_HALF_ASCII),
            (InputMode::AlphaUpper, &PUNCT_CYCLE_HALF_ASCII),
            (InputMode::Digit, &PUNCT_CYCLE_HALF_ASCII),
            (InputMode::Symbol, &PUNCT_CYCLE_HALF_ASCII),
        ];
        for (mode, cycle) in half_modes {
            assert!(is_halfwidth_mode(mode));
            let mut k = AquosKeypad::new(Layout::Pager, mode);
            for (i, want) in cycle.iter().chain(cycle.iter()).enumerate() {
                let o = k.key(KEY_POUND, 100 + i as u64);
                let action = if i == 0 { Action::Append } else { Action::Replace };
                assert_eq!(
                    (o.action, o.text.as_str(), o.consumed, o.mode, o.layout),
                    (action, *want, true, mode, Layout::Pager),
                    "{mode:?} pager # tap {}", i + 1
                );
            }
            // `#` while a second digit is waited for drops the first digit and
            // starts the loop; `#` after a resolved character finalises it first.
            // 123 types each digit directly, so there the pending digit is
            // finalised instead of a waiting first digit being dropped.
            let want_finalize = if mode == InputMode::Digit { "3" } else { "" };
            let mut k = AquosKeypad::new(Layout::Pager, mode);
            k.key(3, 100);
            let o = k.key(KEY_POUND, 110);
            assert_eq!(
                (o.action, o.text.as_str(), o.finalize.as_str(), o.pending.as_str()),
                (Action::Append, cycle[0], want_finalize, cycle[0]),
                "{mode:?} pager # after a first digit"
            );
            let mut k = AquosKeypad::new(Layout::Pager, mode);
            k.key(2, 100);
            let first = k.key(1, 110);
            let o = k.key(KEY_POUND, 120);
            assert_eq!(
                (o.action, o.text.as_str(), o.finalize.as_str()),
                (Action::Append, cycle[0], first.text.as_str()),
                "{mode:?} pager # after a resolved char"
            );
            // `*` while the `#` loop is pending does nothing in ポケベル.
            let o = k.key(KEY_STAR, 130);
            assert_eq!((o.action, o.consumed, o.pending.as_str()), (Action::Noop, true, cycle[0]));
        }
        // Full-width modes: `#` is still a consumed no-op (leading and pending).
        for mode in [
            InputMode::Kanji, InputMode::Hiragana, InputMode::Katakana,
            InputMode::FullAlpha, InputMode::FullAlphaUpper, InputMode::FullDigit,
        ] {
            assert!(!is_halfwidth_mode(mode));
            let mut k = AquosKeypad::new(Layout::Pager, mode);
            let o = k.key(KEY_POUND, 100);
            assert_eq!(
                (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
                (Action::Noop, "", true, ""),
                "{mode:?} leading pager #"
            );
            k.key(2, 200);
            k.key(1, 210);
            let before = k.pending_display();
            let o = k.key(KEY_POUND, 220);
            assert_eq!(
                (o.action, o.text.as_str(), o.consumed, o.pending.as_str()),
                (Action::Noop, "", true, before.as_str()),
                "{mode:?} pager # with a pending char"
            );
        }
    }

    #[test]
    fn alpha_one_key_has_punctuation_and_url_symbols() {
        // abc / ABC key 1: `.` `.` `,` `@` `-` `_` `/` `:` `'` `"` `!` `?` — `.` and
        // `,` need only 1–2 taps, and the URL / mail / path symbols are on the
        // same key. 0 stays ` 0`.
        let alpha_one = ".,@-_/:'\"!?";
        assert_eq!(ALPHA_GROUPS[1], alpha_one);
        assert_eq!(ALPHA_UPPER_GROUPS[1], alpha_one);
        assert_eq!(ALPHA_GROUPS[0], " 0");
        assert_eq!(ALPHA_UPPER_GROUPS[0], " 0");
        assert_eq!(alpha_one.chars().count(), 11);
        // Every old symbol (.,!?-) is still there, plus @ _ / : ' ".
        for c in ['.', ',', '!', '?', '-', '@', '_', '/', ':', '\'', '"'] {
            assert!(alpha_one.contains(c), "abc key 1 is missing {c:?}");
        }
        // First two taps are . and ,; then the whole span cycles and loops.
        for mode in [InputMode::Alpha, InputMode::AlphaUpper] {
            let mut k = AquosKeypad::new(Layout::Keta, mode);
            let chars: Vec<char> = alpha_one.chars().collect();
            for (i, want) in chars.iter().enumerate() {
                let o = k.key(1, 100 + i as u64);
                let action = if i == 0 { Action::Append } else { Action::Replace };
                assert_eq!(
                    (o.action, o.text.as_str()),
                    (action, want.to_string().as_str()),
                    "{mode:?} 1 tap {}", i + 1
                );
            }
            // Next tap loops back to '.'.
            let o = k.key(1, 500);
            assert_eq!((o.action, o.text.as_str()), (Action::Replace, "."));
        }
        // Full-width ａｂｃ / ＡＢＣ key 1 mirrors it with full-width symbols.
        let full_one = "．，＠－＿／：’”！？";
        assert_eq!(FULL_ALPHA_GROUPS[1], full_one);
        assert_eq!(FULL_ALPHA_UPPER_GROUPS[1], full_one);
        assert_eq!(FULL_ALPHA_GROUPS[0], "　０");
        assert_eq!(FULL_ALPHA_UPPER_GROUPS[0], "　０");
        assert_eq!(full_one.chars().count(), 11);
        for (ascii, full) in [
            ('.', '．'), (',', '，'), ('!', '！'), ('?', '？'), ('-', '－'), ('@', '＠'),
            ('_', '＿'), ('/', '／'), (':', '：'),
        ] {
            assert!(full_one.contains(full), "full-width key 1 is missing {full:?}");
            assert_eq!(to_halfwidth_char(full), ascii, "{full:?} converts back to {ascii:?}");
        }
        // The full-width quotes are the typographic ’ ” pair.
        assert!(full_one.contains('’') && full_one.contains('”'), "full-width quotes");
        for mode in [InputMode::FullAlpha, InputMode::FullAlphaUpper] {
            let mut k = AquosKeypad::new(Layout::Keta, mode);
            let chars: Vec<char> = full_one.chars().collect();
            for (i, want) in chars.iter().enumerate() {
                let o = k.key(1, 100 + i as u64);
                let action = if i == 0 { Action::Append } else { Action::Replace };
                assert_eq!(
                    (o.action, o.text.as_str()),
                    (action, want.to_string().as_str()),
                    "{mode:?} 1 tap {}", i + 1
                );
            }
            let o = k.key(1, 500);
            assert_eq!((o.action, o.text.as_str()), (Action::Replace, "．"));
        }
    }

    #[test]
    fn symbol_mode_groups_cover_halfwidth_and_fullwidth_symbols() {
        // 記号 mode: 1–5 half-width ASCII sets, 6–0 full-width symbols /
        // punctuation; every group cycles and loops back to its first entry.
        let expect: [&str; 10] = [
            "＠＃＄％＆＊＾＿｜￥", // 0
            ".,!?-_'\"",           // 1
            "@/:;#&",              // 2
            "()[]{}<>",            // 3
            "+-*/=%^",             // 4
            "~|\\$¥",              // 5
            "。、．，・…",           // 6
            "「」『』（）【】",          // 7
            "？！：；／＼",            // 8
            "＋－×÷＝ー〜",           // 9
        ];
        for (key, group) in expect.iter().enumerate() {
            assert_eq!(SYMBOL_GROUPS[key], *group, "SYMBOL_GROUPS[{key}]");
            let mut k = AquosKeypad::new(Layout::Keta, InputMode::Symbol);
            let chars: Vec<char> = group.chars().collect();
            for (i, want) in chars.iter().enumerate() {
                let o = k.key(key as i32, 100 + i as u64);
                let action = if i == 0 { Action::Append } else { Action::Replace };
                assert_eq!(
                    (o.action, o.text.as_str(), o.consumed, o.mode),
                    (action, want.to_string().as_str(), true, InputMode::Symbol),
                    "記号 key {key} tap {}", i + 1
                );
            }
            // Loop back to the first entry.
            let o = k.key(key as i32, 900);
            assert_eq!((o.action, o.text.as_str()), (Action::Replace, chars[0].to_string().as_str()));
            // Every character in a group is distinct (no dead taps).
            let mut seen = std::collections::BTreeSet::new();
            assert!(chars.iter().all(|c| seen.insert(*c)), "記号 key {key} has duplicates");
        }
        // The main half-width symbols (. , ! ? - _ ' " @ / : ; # & ( ) [ ] \
        // { } < > + - * / = % ^ ~ | \ $ ¥) are all reachable in 記号 mode.
        let all: String = SYMBOL_GROUPS.iter().copied().collect();
        for c in ". , ! ? - _ ' \" @ / : ; # & ( ) [ ] { } < > + = % ^ ~ | \\ $ ¥".split(' ') {
            assert!(all.contains(c), "記号 mode is missing half-width {c:?}");
        }
        for c in [
            '。', '、', '．', '，', '・', '…', '「', '」', '『', '』', '（', '）', '【', '】',
            '？', '！', '：', '；', '／', '＼', '＋', '－', '×', '÷', '＝', 'ー', '〜',
            '＠', '＃', '＄', '％', '＆', '＊', '＾', '＿', '｜', '￥',
        ] {
            assert!(all.contains(c), "記号 mode is missing full-width {c:?}");
        }
    }

    #[test]
    fn right_soft_is_emoji_when_idle_and_convert_while_composing() {
        // Idle: emoji / symbol picker.
        let mut k = kp();
        let o = k.key(KEY_SOFT_RIGHT, 100);
        assert_eq!((o.action, o.consumed, o.menu), (Action::EmojiPicker, true, -1));
        // Composing (あ漢 engine reading): 変換 (start conversion).
        k.set_composing(true);
        let o = k.key(KEY_SOFT_RIGHT, 200);
        assert_eq!((o.action, o.consumed, o.finalize.as_str()), (Action::Convert, true, ""));
        // Pending direct-mode character: 変換 finalizes the preview.
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Katakana);
        d.key(2, 100); // カ
        let o = d.key(KEY_SOFT_RIGHT, 200);
        assert_eq!(
            (o.action, o.consumed, o.finalize.as_str(), o.pending.as_str()),
            (Action::Convert, true, "カ", "")
        );
        assert_eq!(d.key(KEY_SOFT_RIGHT, 210).action, Action::EmojiPicker);
        // Menu open: right soft closes the menu.
        let mut m = kp();
        m.key(KEY_SOFT_LEFT, 100);
        let o = m.key(KEY_SOFT_RIGHT, 110);
        assert_eq!((o.action, o.mode, o.menu), (Action::Menu, InputMode::Kanji, -1));
    }

    #[test]
    fn clear_short_deletes_one_and_long_clear_all_signal() {
        let mut k = kp();
        k.key(2, 100); // か pending
        k.key(2, 200); // き pending
        assert_eq!(k.menu(), None);
        // Short clear cancels only the one pending character; the next
        // clear passes so Java deletes one character from the reading/editor.
        let o = k.key(KEY_CLEAR, 250);
        assert_eq!((o.action, o.consumed, o.pending.as_str()), (Action::Cancel, true, ""));
        let o = k.key(KEY_CLEAR, 260);
        assert_eq!((o.action, o.consumed), (Action::Pass, false));
        // KEY_CLEAR_LONG (used when "full clear on long press" is enabled)
        // clears the pending character and signals ClearAll.
        k.key(3, 300); // さ pending
        let o = k.key(KEY_CLEAR_LONG, 400);
        assert_eq!((o.action, o.consumed, o.pending.as_str()), (Action::ClearAll, true, ""));
        // With nothing pending, long clear passes to Java/Android.
        let o = k.key(KEY_CLEAR_LONG, 500);
        assert_eq!((o.action, o.consumed), (Action::Pass, false));
        // Pager: a stored first digit is cleared too.
        let mut p = AquosKeypad::new(Layout::Pager, InputMode::Kanji);
        p.key(2, 100);
        let o = p.key(KEY_CLEAR_LONG, 200);
        assert_eq!((o.action, o.pending.as_str()), (Action::ClearAll, ""));
        // In the menu, clear closes the menu.
        let mut m = kp();
        m.key(KEY_SOFT_LEFT, 100);
        let o = m.key(KEY_CLEAR, 110);
        assert_eq!((o.action, o.menu), (Action::Menu, -1));
    }

    #[test]
    fn layout_cycle_and_off_passes_keys() {
        let mut k = kp();
        let o = k.key(KEY_LAYOUT, 100);
        assert_eq!((o.action, o.layout), (Action::Layout, Layout::Pager));
        let o = k.key(KEY_LAYOUT, 200);
        assert_eq!(o.layout, Layout::Off);
        // Off: digits pass through untouched.
        let o = k.key(1, 300);
        assert_eq!((o.action, o.consumed), (Action::Pass, false));
        let o = k.key(KEY_LAYOUT, 400);
        assert_eq!(o.layout, Layout::Keta);
        assert_eq!(k.key(1, 500).text, "あ");
    }

    #[test]
    fn direct_mode_timeout_and_flush_return_preview_text() {
        let mut k = AquosKeypad::new(Layout::Keta, InputMode::Katakana);
        k.key(2, 1000); // カ
        k.key(2, 1100); // キ
        let o = k.tick(1100 + DEFAULT_TIMEOUT_MS);
        assert_eq!(
            (o.action, o.consumed, o.finalize.as_str(), o.pending.as_str()),
            (Action::Tick, true, "キ", "")
        );
        assert_eq!(k.flush(), "");
        k.key(3, 2000); // サ
        assert_eq!(k.flush(), "サ");
        assert_eq!(k.flush(), "");
    }

    #[test]
    fn snapshot_is_fields_joined_by_unit_separator() {
        let mut k = kp();
        let o = k.key(1, 100);
        assert_eq!(
            o.snapshot(),
            "append\u{1f}あ\u{1f}\u{1f}あ\u{1f}kanji\u{1f}keta\u{1f}1\u{1f}-1\u{1f}0"
        );
        let o = k.key(KEY_MODE, 200);
        assert!(o.snapshot().ends_with("\u{1f}-1\u{1f}1"));
    }

    // ---- OS pass-through keys ----

    #[test]
    fn camera_tv_call_endcall_pass_through() {
        // AQUOSケータイ3 measured table: F4(134)=camera/TV, F9(139)=external
        // display light, CALL(5), plus ENDCALL(6), CAMERA(27), TV(170),
        // TV_INPUT(178), VOICE_ASSIST(231) must never be consumed by the IME.
        for code in [5, 6, 24, 25, 26, 27, 79, 134, 139, 170, 177, 178, 231] {
            assert!(os_passthrough_key(code), "keycode {code} must pass through");
        }
        // Ordinary IME keys are not pass-through (F1=131 left soft,
        // F2=132 right soft, F3=133 文字/Shift, CENTER=23, BACK=4, 0..9=7..16, *17, #18).
        for code in [4, 7, 8, 16, 17, 18, 19, 20, 21, 22, 23, 66, 67, 82, 84, 92, 111, 131, 132, 133] {
            assert!(!os_passthrough_key(code), "keycode {code} is an IME key");
        }
    }

    #[test]
    fn aquos3_measured_keycode_table_f1_f2_f3_f4_f9_call() {
        // Left soft = メール F1(131), Right soft = インターネット F2(132),
        // 文字(Shift) = F3(133), 決定 = DPAD_CENTER(23), 戻る/クリア = BACK(4).
        assert!(is_shift_key(133, 0), "F3 must be 文字 (Shift)");
        assert!(!is_shift_key(131, 0), "F1 is left soft, not Shift");
        assert!(!is_shift_key(132, 0), "F2 is right soft, not Shift");
        // F4 = camera/TV pass-through (never a soft key / settings key),
        // F9 = external display light pass-through, CALL = pass-through.
        assert!(os_passthrough_key(134));
        assert!(os_passthrough_key(139));
        assert!(os_passthrough_key(5));
        assert!(!os_passthrough_key(131));
        assert!(!os_passthrough_key(132));
        assert!(!os_passthrough_key(133));
        // Dial 0..9 = KEYCODE_0(7)..KEYCODE_9(16), *=17, #=18.
        assert_eq!(jump_index(7), 10, "KEYCODE_0 is 7 -> row 0 (badge 0)");
        assert_eq!(jump_index(8), 0);
        assert_eq!(jump_index(16), 8);
        assert_eq!(jump_index(17), 9);
        assert_eq!(jump_index(18), 11);
        assert_eq!(jump_index(131), -1);
        assert_eq!(jump_index(132), -1);
        assert_eq!(jump_index(133), -1);
        assert_eq!(jump_index(134), -1);
        assert_eq!(jump_index(139), -1);
    }

    #[test]
    fn java_sources_use_aquos_keys_and_no_old_sh06g_mapping() {
        const KEYS: &str = include_str!("../../../android/app/src/io/github/sweetime/AquosKeys.java");
        const IME: &str = include_str!("../../../android/app/src/io/github/sweetime/SweetIme.java");
        const SETTINGS: &str = include_str!("../../../android/app/src/io/github/sweetime/SettingsActivity.java");
        // Shared measured table exists and maps the exact AQUOSケータイ3 codes.
        for needle in ["KEYCODE_F1", "KEYCODE_F2", "KEYCODE_F3", "KEYCODE_F4", "KEYCODE_F9",
                       "KEYCODE_CALL", "KEYCODE_DPAD_CENTER", "KEYCODE_BACK",
                       "isLeftSoft", "isRightSoft", "isCenter", "isShift", "isPassThrough"] {
            assert!(KEYS.contains(needle), "AquosKeys must define {needle}");
        }
        // Both UI classes route physical keys through the shared table.
        // SweetIme uses Native.aquosPassThrough (backed by os_passthrough_key)
        // and AquosKeys for left/right/center; SettingsActivity uses AquosKeys.
        for needle in ["AquosKeys.isLeftSoft", "AquosKeys.isRightSoft", "AquosKeys.isCenter",
                       "Native.aquosPassThrough"] {
            assert!(IME.contains(needle), "SweetIme must use {needle}");
        }
        for needle in ["AquosKeys.isLeftSoft", "AquosKeys.isRightSoft", "AquosKeys.isCenter",
                       "AquosKeys.isPassThrough"] {
            assert!(SETTINGS.contains(needle), "SettingsActivity must use {needle}");
        }
        // No direct F2/F4/F9 old mapping in the UI classes: F4 and F9 are
        // OS pass-through keys only and F2 is the right soft key via AquosKeys.
        for (name, src) in [("SweetIme", IME), ("SettingsActivity", SETTINGS)] {
            for old in ["KEYCODE_F2", "KEYCODE_F4", "KEYCODE_F9"] {
                assert!(!src.contains(old), "{name} must not hard-map {old} directly");
            }
        }
        // No old SH-06G mapping anywhere in the sources.
        for (name, src) in [("AquosKeys", KEYS), ("SweetIme", IME), ("SettingsActivity", SETTINGS)] {
            assert!(!src.contains("F2=Camera") && !src.contains("F4=Browser"),
                    "{name} still mentions the old SH-06G mapping");
        }
    }

    // ---- 12-key settings jump map ----

    // ---- Shift is one-shot in every mode; flush clears transient state ----

    #[test]
    fn shift_is_consumed_by_the_next_character_in_every_mode() {
        // あ漢: 「文字」 then a kana must clear ⇧ on that character.
        let mut k = kp();
        assert!(k.key(KEY_MODE, 100).shift);
        let o = k.key(2, 200);
        assert_eq!((o.action, o.text.as_str()), (Action::Append, "か"));
        assert!(!o.shift, "⇧ must clear after the next character in あ漢");
        // アイウ direct: same.
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Katakana);
        assert!(d.key(KEY_MODE, 100).shift);
        let o = d.key(2, 200);
        assert_eq!(o.text, "カ");
        assert!(!o.shift);
        // Pager: the first digit does not consume it yet; resolving the
        // character does (the S-Shoin matrix is mode-independent: 2,1 → か).
        let mut p = AquosKeypad::new(Layout::Pager, InputMode::Alpha);
        assert!(p.key(KEY_MODE, 100).shift);
        let o = p.key(2, 200);
        assert!(o.shift, "first pager digit keeps Shift armed");
        let o = p.key(1, 300);
        assert_eq!(o.text, "か");
        assert!(!o.shift);
        // Choosing a mode from the menu clears an armed Shift.
        let mut m = kp();
        m.key(KEY_MODE, 100);
        m.key(KEY_SOFT_LEFT, 200);
        let o = m.key(5, 300); // abc
        assert_eq!((o.action, o.mode), (Action::Mode, InputMode::Alpha));
        assert!(!o.shift);
        let o = m.key(2, 400);
        assert_eq!(o.text, "a", "Shift must not leak into the newly chosen mode");
    }

    #[test]
    fn flush_clears_pending_menu_and_shift() {
        // Open the character-type menu and hide the window: flush closes it.
        let mut k = kp();
        k.key(KEY_SOFT_LEFT, 100);
        assert!(k.menu().is_some());
        assert_eq!(k.flush(), "");
        assert_eq!(k.menu(), None, "flush must close a stale menu across hide/show");
        let o = k.key(2, 200);
        assert_eq!((o.action, o.text.as_str()), (Action::Append, "か"), "first digit after flush is text, not a menu pick");
        // Shift armed then flushed.
        k.key(KEY_MODE, 300);
        assert!(k.shift());
        k.flush();
        assert!(!k.shift());
        // Pending direct text is returned and cleared.
        let mut d = AquosKeypad::new(Layout::Keta, InputMode::Katakana);
        d.key(2, 100);
        d.key(KEY_MODE, 110);
        assert_eq!(d.flush(), "カ");
        assert_eq!(d.menu(), None);
        assert!(!d.shift());
        assert_eq!(d.pending_display(), "");
    }

    // ---- Java `*` enter / `#` punctuation loop guards (S-Shoin 2026-12-25) ----

    #[test]
    fn java_star_enter_and_pound_punctuation_loop_guards() {
        // S-Shoin rules wired on the Java side:
        // - `#` goes straight to the state machine (ケータイ: punctuation loop,
        //   ポケベル: no-op). The old pre-send variant unwind is gone.
        // - `*` handles the state machine's "enter" action (ケータイ `*` idle =
        //   改行), trying a committed convertible character before the cursor first.
        const SRC: &str = include_str!("../../../android/app/src/io/github/sweetime/SweetIme.java");
        let start = SRC.find("private boolean aquosPoundKey()").expect("aquosPoundKey");
        let end = SRC[start..].find("\n    /**").map_or(SRC.len(), |i| start + i);
        let body = &SRC[start..end];
        assert!(body.contains("Native.aquosKey(aquos, AQ_POUND"), "AQ_POUND send");
        assert!(
            !body.contains("aquosCycleLastVariant"),
            "old # variant unwind must be gone (S-Shoin: # is the punctuation loop)"
        );
        let s = SRC.find("private boolean aquosStarKey()").expect("aquosStarKey");
        let se = SRC[s..].find("\n    /**").map_or(SRC.len(), |i| s + i);
        let sbody = &SRC[s..se];
        let enter = sbody.find("\"enter\".equals(o.action)").expect("enter branch");
        let enter_cycle = sbody[enter..]
            .find("aquosCycleLastVariant(true, false)")
            .expect("enter variant cycle");
        let enter_apply = sbody[enter..].find("applyAquos(o)").expect("apply enter");
        assert!(enter_cycle < enter_apply, "enter branch must try committed-before-cursor first");
        let noop = sbody.find("\"noop\".equals(o.action)").expect("noop branch");
        let noop_fb = sbody[noop..].find("aquosCycleLastVariant(true, false)").expect("star fallback");
        assert!(
            sbody[noop..noop + noop_fb].contains("o.pending.isEmpty()"),
            "* fallback must require an empty pending"
        );
        // applyAquos handles the new "enter" action: commit the あ漢 reading then
        // send Enter to the editor.
        let aq = SRC.find("private void applyAquos(Native.Aquos o)").expect("applyAquos");
        let ae = SRC[aq..].find("\n    /**").map_or(SRC.len(), |i| aq + i);
        let abody = &SRC[aq..ae];
        let ec = abody.find("case \"enter\":").expect("applyAquos enter case");
        let ec_end = abody[ec..].find("break;").expect("enter break");
        let ecase = &abody[ec..ec + ec_end];
        assert!(ecase.contains("Native.KEY_ENTER"), "enter case must commit the engine reading");
        assert!(ecase.contains("direct(Native.KEY_ENTER)"), "enter case must send Enter/newline");
    }

    // ---- Fuzz / property test over every key, mode and layout ----

    #[test]
    fn fuzz_random_key_sequences_never_panic_and_keep_invariants() {
        let mut seed: u64 = 0x9E37_79B9_7F4A_7C15;
        let mut rnd = move || {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed
        };
        let keys: [i32; 27] = [
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, KEY_STAR, KEY_POUND, KEY_RIGHT, KEY_LEFT, KEY_CENTER,
            KEY_CLEAR, KEY_LAYOUT, KEY_MODE, KEY_UP, KEY_DOWN, KEY_CLEAR_LONG, KEY_SOFT_LEFT,
            KEY_SOFT_LEFT_LONG, KEY_SOFT_RIGHT, 99, -5, 42,
        ];
        let modes = [
            InputMode::Kanji, InputMode::Hiragana, InputMode::Katakana, InputMode::HalfKatakana,
            InputMode::Alpha, InputMode::FullAlpha, InputMode::Digit, InputMode::FullDigit,
            InputMode::Symbol, InputMode::AlphaUpper, InputMode::FullAlphaUpper,
        ];
        let layouts = [Layout::Keta, Layout::Pager, Layout::Off];
        let mut total_presses = 0u64;
        for _ in 0..250 {
            let layout = layouts[(rnd() % 3) as usize];
            let mode = modes[(rnd() % 11) as usize];
            let mut k = AquosKeypad::new(layout, mode);
            let mut now: u64 = 1_000;
            for _ in 0..(150 + rnd() % 200) {
                now += match rnd() % 12 {
                    0 => 0,
                    1 => 1_300 + rnd() % 900,
                    2 => 605,
                    _ => 1 + rnd() % 250,
                };
                let key = keys[(rnd() % keys.len() as u64) as usize];
                let is_tick = rnd() % 9 == 0;
                let menu_before = k.menu();
                let layout_before = k.layout();
                let mode_before = k.mode();
                let o = if is_tick { k.tick(now) } else { k.key(key, now) };
                total_presses += 1;
                // Snapshot: exactly 9 fields, no separator inside text fields.
                let snap = o.snapshot();
                let f: Vec<&str> = snap.split('\u{1f}').collect();
                assert_eq!(f.len(), 9, "snapshot fields: {snap:?}");
                assert!(!o.text.contains('\u{1f}') && !o.finalize.contains('\u{1f}')
                    && !o.pending.contains('\u{1f}'));
                assert_eq!(f[0], o.action.id());
                assert_eq!(f[1], o.text);
                assert_eq!(f[2], o.finalize);
                assert_eq!(f[3], o.pending);
                assert_eq!(f[4], o.mode.id());
                assert_eq!(f[5], o.layout.id());
                assert_eq!(f[6], if o.consumed { "1" } else { "0" });
                // Menu selection is always either closed or 0..11.
                assert!(o.menu == -1 || (0..MODE_MENU.len() as i32).contains(&o.menu));
                // A digit / * / # is never swallowed while the keypad is active
                // and its character-type menu is closed.
                if !is_tick && menu_before.is_none() && layout_before != Layout::Off
                    && (key == KEY_STAR || key == KEY_POUND || (0..=9).contains(&key))
                {
                    assert!(o.consumed, "key {key} swallowed in {mode:?}/{layout_before:?}");
                }
                // The mode only changes through the menu (or configure), never
                // by a stray key: same before/after unless an action says so.
                if o.mode != mode_before {
                    assert_eq!(o.action, Action::Mode, "mode changed without Action::Mode: {key}");
                    assert!(menu_before.is_some() || o.menu == -1);
                }
                // A consumed Append/Replace always carries a spelling.
                if matches!(o.action, Action::Append | Action::Replace) {
                    assert!(!o.text.is_empty(), "empty {action:?}", action = o.action);
                }
                // (pending display is either empty, the pager first digit
                // "d…", or one typed character; '…' itself is a 記号-mode char)
                let _ = &o.pending;
                if o.action == Action::Pass {
                    assert!(!o.consumed);
                }
                if o.action == Action::Noop {
                    assert!(o.consumed, "Noop must be consumed");
                }
            }
            // Advance far past the timeout: nothing may stay pending, and a
            // tick then is a pass (no stuck timer state).
            let o = k.tick(now + DEFAULT_TIMEOUT_MS + 10);
            assert_eq!(o.pending, "", "stuck pending after timeout: {layout:?} {mode:?}");
            assert!(matches!(o.action, Action::Tick | Action::Pass));
            assert_eq!(k.tick(now + DEFAULT_TIMEOUT_MS + 20).action, Action::Pass);
            // Right soft closes any menu that ended up open.
            if k.menu().is_some() {
                let o = k.key(KEY_SOFT_RIGHT, now + 9_999);
                assert!(o.consumed);
                assert_eq!(k.menu(), None);
            }
        }
        assert!(total_presses > 30_000, "fuzz ran {total_presses} presses");
    }

    // ---- Real-world Japanese typing on ケータイ and ポベル ----

    /// Simulates the Java editor side for one keypad: direct modes keep a
    /// preview that is committed by `finalize`; あ漢 keeps the engine reading.
    struct Sim {
        k: AquosKeypad,
        committed: String,
        preview: String,
        reading: String,
        now: u64,
    }

    impl Sim {
        fn new(layout: Layout, mode: InputMode) -> Self {
            Self { k: AquosKeypad::new(layout, mode), committed: String::new(),
                   preview: String::new(), reading: String::new(), now: 1_000 }
        }

        fn apply(&mut self, o: &Outcome) {
            if !o.finalize.is_empty() {
                self.committed.push_str(&o.finalize);
                self.preview.clear();
            }
            match o.action {
                Action::Append => {
                    if o.mode == InputMode::Kanji {
                        self.reading.push_str(&o.text);
                    } else {
                        self.preview = o.text.clone();
                    }
                }
                Action::Replace => {
                    if o.mode == InputMode::Kanji {
                        let mut cs: Vec<char> = self.reading.chars().collect();
                        cs.pop();
                        self.reading = cs.into_iter().collect();
                        self.reading.push_str(&o.text);
                    } else {
                        self.preview = o.text.clone();
                    }
                }
                Action::Cancel => {
                    if o.mode == InputMode::Kanji {
                        let mut cs: Vec<char> = self.reading.chars().collect();
                        cs.pop();
                        self.reading = cs.into_iter().collect();
                    } else {
                        self.preview.clear();
                    }
                }
                // Java clearAllComposing(): long clear resets the reading or
                // clears the whole direct preview.
                Action::ClearAll => {
                    if o.mode == InputMode::Kanji {
                        self.reading.clear();
                    } else {
                        self.preview.clear();
                    }
                }
                _ => {}
            }
        }

        fn tap(&mut self, key: i32) -> Outcome {
            self.now += 120;
            let o = self.k.key(key, self.now);
            self.apply(&o);
            o
        }

        /// Wait past the auto-commit timeout (the Java Handler tick fires).
        fn rest(&mut self) {
            self.now += DEFAULT_TIMEOUT_MS + 100;
            let o = self.k.tick(self.now);
            self.apply(&o);
        }

        fn text(&self) -> String {
            format!("{}{}", self.committed, self.preview)
        }
    }

    #[test]
    fn keta_kanji_ohayou_and_voiced_rows_convert_and_select() {
        // おはよう in あ漢 ケータイ: お=1×5, は=6, よ=8×3, う=1×3.
        let mut s = Sim::new(Layout::Keta, InputMode::Kanji);
        for _ in 0..5 { s.tap(1); }
        s.tap(6);
        for _ in 0..3 { s.tap(8); }
        for _ in 0..3 { s.tap(1); }
        assert_eq!(s.reading, "おはよう");
        let o = s.tap(KEY_RIGHT); // commit pending (already in the reading)
        assert_eq!(o.action, Action::Commit);
        // ぱぴぷぺぽ, がぎぐげご, だぢづでど, ぱぴぷぺぽ fast and slow before *.
        let mut fast = Sim::new(Layout::Keta, InputMode::Kanji);
        let voiced: [&str; 5] = ["ぱ", "ぴ", "ぷ", "ぺ", "ぽ"];
        for (i, want) in voiced.iter().enumerate() {
            for _ in 0..=i { fast.tap(6); }
            fast.tap(KEY_STAR);
            fast.tap(KEY_STAR);
            assert_eq!(fast.k.pending_display(), *want, "fast は-row");
            fast.rest();
        }
        assert_eq!(fast.reading, "ぱぴぷぺぽ");
        // Slow: は, wait > 1200 ms, then * cycles the reading (は→ば→ぱ).
        let mut slow = Sim::new(Layout::Keta, InputMode::Kanji);
        slow.tap(6);
        slow.rest();
        assert_eq!(slow.reading, "は");
        let o = slow.tap(KEY_STAR);
        // S-Shoin: with nothing pending ケータイ `*` is the 改行 action; Java's
        // aquosStarKey tries committed-before-cursor first and does NOT apply
        // the Enter when the variant cycle succeeds.
        assert_eq!((o.action, o.consumed, o.pending.as_str()), (Action::Enter, true, ""));
        // Java fallback: cycle the last unit of the engine reading.
        let next = cycle_char_variant(&slow.reading, true).unwrap().text;
        assert_eq!(next, "ば");
        slow.reading = next;
        slow.rest();
        let o = slow.tap(KEY_STAR);
        assert_eq!(o.action, Action::Enter);
        let next = cycle_char_variant(&slow.reading, true).unwrap().text;
        assert_eq!(next, "ぱ");
        slow.reading = next;
        // がぎぐげご: か*き*く*け*こ* with a timeout between characters.
        let mut g = Sim::new(Layout::Keta, InputMode::Kanji);
        for (key, times) in [(2, 1u8), (2, 2), (2, 3), (2, 4), (2, 5)] {
            for _ in 0..times { g.tap(key); }
            g.tap(KEY_STAR);
            g.rest();
        }
        assert_eq!(g.reading, "がぎぐげご");
        // だぢづでど: た*, ち*, つ** (つ→っ→づ), て*, と*.
        let mut d = Sim::new(Layout::Keta, InputMode::Kanji);
        for (key4, times, stars) in [(4, 1u8, 1u8), (4, 2, 1), (4, 3, 2), (4, 4, 1), (4, 5, 1)] {
            for _ in 0..times { d.tap(key4); }
            for _ in 0..stars { d.tap(KEY_STAR); }
            d.rest();
        }
        assert_eq!(d.reading, "だぢづでど");
        // っ = つ (4×3) → * っ → * づ → * つ (S-Shoin loop).
        let mut small = Sim::new(Layout::Keta, InputMode::Kanji);
        small.tap(4); small.tap(4); small.tap(4);
        assert_eq!(small.k.pending_display(), "つ");
        small.tap(KEY_STAR);
        assert_eq!(small.k.pending_display(), "っ");
        small.tap(KEY_STAR);
        assert_eq!(small.k.pending_display(), "づ");
        small.tap(KEY_STAR);
        assert_eq!(small.k.pending_display(), "つ");
        small.rest();
        assert_eq!(small.reading, "つ");
    }

    #[test]
    fn keta_and_pager_halfwidth_katakana_voices_and_backspace() {
        // ケータイ ｱｲｳ: ﾊﾟﾋﾟﾌﾟﾍﾟﾎﾟ cycling.
        let mut s = Sim::new(Layout::Keta, InputMode::HalfKatakana);
        let want = ["ﾊﾟ", "ﾋﾟ", "ﾌﾟ", "ﾍﾟ", "ﾎﾟ"];
        for (i, w) in want.iter().enumerate() {
            for _ in 0..=i { s.tap(6); }
            s.tap(KEY_STAR);
            s.tap(KEY_STAR);
            assert_eq!(s.preview, *w);
            s.rest();
        }
        assert_eq!(s.text(), "ﾊﾟﾋﾟﾌﾟﾍﾟﾎﾟ");
        // ｶﾞｷﾞｸﾞｹﾞｺﾞ: one * per か-row char.
        let mut g = Sim::new(Layout::Keta, InputMode::HalfKatakana);
        for i in 0..5u8 {
            for _ in 0..=i { g.tap(2); }
            g.tap(KEY_STAR);
            g.rest();
        }
        assert_eq!(g.text(), "ｶﾞｷﾞｸﾞｹﾞｺﾞ");
        // Backspace (clear) cancels the pending combining character: the
        // preview disappears completely (no leftover half-width base).
        let mut b = Sim::new(Layout::Keta, InputMode::HalfKatakana);
        b.tap(6);
        b.tap(KEY_STAR);
        b.tap(KEY_STAR);
        assert_eq!(b.preview, "ﾊﾟ");
        let o = b.tap(KEY_CLEAR);
        assert_eq!((o.action, o.consumed, o.pending.as_str()), (Action::Cancel, true, ""));
        assert_eq!(b.text(), "");
        // After the timeout fixed ﾊﾟ in the editor, `*` cycles it as one unit
        // (two UTF-16 units: base + U+FF9F).
        let mut a = Sim::new(Layout::Keta, InputMode::HalfKatakana);
        a.tap(6);
        a.tap(KEY_STAR);
        a.tap(KEY_STAR);
        a.rest();
        assert_eq!(a.text(), "ﾊﾟ");
        assert_eq!(a.text().encode_utf16().count(), 2, "ﾊﾟ is 2 UTF-16 units (deleted as one)");
        let o = a.tap(KEY_STAR);
        assert_eq!(o.action, Action::Enter, "ケータイ idle * is 改行 (S-Shoin)");
        let next = cycle_char_variant("ﾊ\u{ff9f}", true).unwrap().text;
        assert_eq!(next, "ﾊ");
        // ポケベル ｱｲｳ uses the same matrix positions as full width, but
        // the output is half-width: 6,1 → ﾊ; * → ﾊﾞ; * → ﾊﾟ; * → ﾊ.
        let mut p = Sim::new(Layout::Pager, InputMode::HalfKatakana);
        p.tap(6);
        assert_eq!(p.k.pending_display(), "6…");
        p.tap(1);
        assert_eq!(p.preview, "ﾊ");
        p.tap(KEY_STAR);
        assert_eq!(p.preview, "ﾊ\u{ff9e}");
        p.tap(KEY_STAR);
        assert_eq!(p.preview, "ﾊ\u{ff9f}");
        p.tap(KEY_STAR);
        assert_eq!(p.preview, "ﾊ");
        // ポケベル ｱｲｳ `#` is the half-width punctuation loop.
        p.rest();
        p.tap(KEY_POUND);
        assert_eq!(p.preview, "､");
        p.tap(KEY_POUND);
        assert_eq!(p.preview, "｡");
        p.tap(KEY_POUND);
        assert_eq!(p.preview, "?");
        p.tap(KEY_POUND);
        assert_eq!(p.preview, "!");
        p.rest();
        assert_eq!(p.text(), "ﾊ!", "ﾊ was committed, then the loop settled on !");
        // ポケベル か-row: 2,1 → か; * → が; 4,3 → つ; * → っ; * → づ.
        let mut pj = Sim::new(Layout::Pager, InputMode::Kanji);
        pj.tap(2); pj.tap(1);
        assert_eq!(pj.reading, "か");
        pj.tap(KEY_STAR);
        assert_eq!(pj.reading, "が");
        pj.rest();
        pj.tap(4); pj.tap(1); // た
        pj.rest();
        pj.tap(4); pj.tap(3); // つ
        pj.tap(KEY_STAR);
        assert_eq!(pj.reading, "がたっ");
        pj.tap(KEY_STAR);
        assert_eq!(pj.reading, "がたづ");
        pj.rest();
        assert_eq!(pj.reading, "がたづ");
    }

    #[test]
    fn alpha_modes_hello_shift_and_caps() {
        // abc: Hello (H with one-shot Shift, double-l via timeout).
        let mut h = Sim::new(Layout::Keta, InputMode::Alpha);
        let o = h.tap(KEY_MODE);
        assert_eq!((o.action, o.shift), (Action::Shift, true));
        h.tap(4); h.tap(4);
        assert_eq!(h.preview, "H");
        h.tap(3); h.tap(3);
        assert_eq!(h.text(), "He");
        h.tap(5); h.tap(5); h.tap(5);
        assert_eq!(h.text(), "Hel");
        h.rest();
        h.tap(5); h.tap(5); h.tap(5);
        h.tap(6); h.tap(6); h.tap(6);
        assert_eq!(h.text(), "Hello");
        assert!(!h.k.shift(), "one-shot Shift cleared after H");
        // HELLO in caps-lock ABC mode (no Shift needed).
        let mut u = Sim::new(Layout::Keta, InputMode::AlphaUpper);
        u.tap(4); u.tap(4);
        u.tap(3); u.tap(3);
        u.tap(5); u.tap(5); u.tap(5);
        u.rest();
        u.tap(5); u.tap(5); u.tap(5);
        u.tap(6); u.tap(6); u.tap(6);
        assert_eq!(u.text(), "HELLO");
        // ｈｅｌｌｏ in full-width ａｂｃ (lower case: no Shift needed).
        let mut f = Sim::new(Layout::Keta, InputMode::FullAlpha);
        f.tap(4); f.tap(4);
        assert_eq!(f.text(), "ｈ");
        f.tap(3); f.tap(3);
        assert_eq!(f.text(), "ｈｅ");
        f.tap(5); f.tap(5); f.tap(5);
        assert_eq!(f.text(), "ｈｅｌ");
        f.rest();
        f.tap(5); f.tap(5); f.tap(5);
        f.tap(6); f.tap(6); f.tap(6);
        assert_eq!(f.text(), "ｈｅｌｌｏ");
        // Full-width ａｂｃ with one-shot Shift: the next letter is upper case
        // and the letter after it is lower case again.
        let mut fs = Sim::new(Layout::Keta, InputMode::FullAlpha);
        fs.tap(KEY_MODE);
        fs.tap(4); fs.tap(4);
        assert_eq!(fs.text(), "Ｈ");
        assert!(!fs.k.shift());
        fs.rest();
        fs.tap(4);
        assert_eq!(fs.text(), "Ｈｇ");
    }

    #[test]
    fn star_and_pound_never_steal_modes_and_clear_delete_semantics() {
        // Long random stream of digits / * / # in every mode: the mode never changes.
        for mode in [InputMode::Kanji, InputMode::Hiragana, InputMode::Katakana,
                     InputMode::HalfKatakana, InputMode::Alpha, InputMode::FullAlpha,
                     InputMode::Digit, InputMode::FullDigit, InputMode::Symbol,
                     InputMode::AlphaUpper, InputMode::FullAlphaUpper] {
            for layout in [Layout::Keta, Layout::Pager] {
                let mut s = Sim::new(layout, mode);
                for (i, key) in [1, KEY_STAR, 6, KEY_STAR, KEY_STAR, KEY_POUND, 6, KEY_POUND,
                                 2, 2, KEY_STAR, KEY_POUND, 9, KEY_STAR, 0, KEY_POUND]
                    .into_iter().enumerate()
                {
                    let o = s.tap(key);
                    assert_eq!(o.mode, mode, "mode changed at step {i} key {key}");
                    assert_eq!(o.menu, -1, "menu opened at step {i} key {key}");
                    assert!(o.consumed, "key {key} swallowed");
                    if i % 4 == 3 { s.rest(); }
                }
            }
        }
        // Short clear: cancel pending once, then Pass. Long clear: ClearAll. Cancel keeps committed.
        let mut s = Sim::new(Layout::Keta, InputMode::Hiragana);
        s.tap(1);
        assert_eq!(s.preview, "あ");
        let o = s.tap(KEY_CLEAR);
        assert_eq!((o.action, o.consumed, o.finalize.as_str()), (Action::Cancel, true, ""));
        assert_eq!(s.text(), "");
        let o = s.tap(KEY_CLEAR);
        assert_eq!((o.action, o.consumed), (Action::Pass, false));
        // Cancel only drops the pending char; earlier committed text stays.
        s.tap(1);
        s.rest();
        assert_eq!(s.text(), "あ");
        s.tap(2);
        assert_eq!(s.text(), "あか");
        let o = s.tap(KEY_CLEAR);
        assert_eq!(o.action, Action::Cancel);
        assert_eq!(s.text(), "あ");
        s.tap(6);
        let o = s.tap(KEY_CLEAR_LONG);
        assert_eq!((o.action, o.pending.as_str()), (Action::ClearAll, ""));
        assert_eq!(s.text(), "あ");
    }

    #[test]
    fn twelve_key_jump_map_is_phone_order() {
        assert_eq!(
            JUMP_LABELS,
            ["1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"]
        );
        // Android key codes in that exact order: 1..9, *, 0, #.
        let codes = [8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 7, 18];
        for (index, &code) in codes.iter().enumerate() {
            assert_eq!(jump_index(code), index as i32, "keycode {code}");
        }
        // Keys that are not one of the 12 return -1.
        for code in [0, 3, 4, 5, 6, 19, 20, 21, 22, 23, 66, 67, 82] {
            assert_eq!(jump_index(code), -1, "keycode {code}");
        }
    }
}
