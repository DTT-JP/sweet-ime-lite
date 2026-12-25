//! End-to-end sanity check of the real `sweet_android` library with the
//! bundled AQUOS dictionary (`data/system-aquos.dict`) and ZenzLite v2
//! (`data/zenzlite.swz`): おはよう → convert → select, and は→ば→ぱ after the
//! auto-commit timeout. Runs in its own test process so `init`'s process-wide
//! converter is configured with the bundled model.

use std::fs;
use std::path::PathBuf;

use sweet_android::aquos::{
    cycle_char_variant, Action, AquosKeypad, InputMode, Layout, DEFAULT_TIMEOUT_MS, KEY_CENTER,
    KEY_CLEAR, KEY_SOFT_RIGHT, KEY_STAR,
};
use sweet_android::{init, zenzlite_active, Context, KEY_BACKSPACE, KEY_SPACE};

const FIELD: char = '\u{1f}';
const ITEM: char = '\u{1e}';

fn test_dir() -> PathBuf {
    std::env::temp_dir().join("sweet-aquos-integration")
}

fn setup() -> Option<Context> {
    let data = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../data");
    let dict = data.join("system-aquos.dict");
    let model = data.join("zenzlite.swz");
    if !dict.is_file() || !model.is_file() {
        eprintln!("skipping: bundled dictionary / zenzlite.swz not present");
        return None;
    }
    let dir = test_dir();
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    fs::copy(&model, dir.join("zenzlite.swz")).unwrap();
    assert!(init(dict, dir.to_str().unwrap()), "dictionary load");
    assert!(zenzlite_active(), "ZenzLite v2 must be active for the bundled model");
    let mut ctx = Context::new();
    ctx.reset();
    Some(ctx)
}

/// Mirrors SweetIme.feedKana(): Append feeds the spelling; Replace first sends
/// Backspace (removing the previous kana) and then feeds the new spelling.
fn feed(ctx: &mut Context, action: Action, text: &str) {
    match action {
        Action::Append => {}
        Action::Replace => {
            ctx.key(KEY_BACKSPACE).expect("backspace on reading");
        }
        _ => return,
    }
    for ch in text.chars() {
        ctx.key(ch as i32).expect("engine accepts kana");
    }
}

#[test]
fn bundled_dict_and_zenzlite_ohayou_convert_select() {
    let Some(mut ctx) = setup() else { return };
    let mut kp = AquosKeypad::new(Layout::Keta, InputMode::Kanji);
    let mut now = 1_000u64;
    // お=1×5, は=6, よ=8×3, う=1×3.
    let presses: Vec<i32> = [1, 1, 1, 1, 1, 6, 8, 8, 8, 1, 1, 1].to_vec();
    for key in presses {
        now += 120;
        let o = kp.key(key, now);
        feed(&mut ctx, o.action, &o.text);
    }
    assert_eq!(ctx.reading_kana().as_deref(), Some("おはよう"));
    // Right soft = 変換 (Java sends Space to the engine while composing).
    now += 100;
    let o = kp.key(KEY_SOFT_RIGHT, now);
    assert_eq!(o.action, Action::Convert);
    let snap = ctx.key(KEY_SPACE).expect("conversion snapshot");
    let fields: Vec<&str> = snap.split(FIELD).collect();
    assert_eq!(fields[4], "0", "conversion candidates: {snap}");
    let items: Vec<&str> = fields[6].split(ITEM).collect();
    assert!(items.len() > 1, "expected multiple candidates: {snap}");
    assert!(
        items.iter().any(|s| s.starts_with("おはよう") || *s == "おはよう"),
        "expected おはよう among candidates: {items:?}"
    );
    // Center = 確定: select the candidate highlighted in the grid (aquosSel).
    let sel: usize = fields[5].parse().expect("selected candidate index");
    assert!(sel < items.len());
    let committed = ctx.select(sel);
    let cf = committed.split(FIELD).next().unwrap_or("");
    assert!(!cf.is_empty(), "selection must commit a surface: {committed}");
    assert_eq!(committed.split(FIELD).nth(1), Some(""), "reading cleared after select");
    // Center on the pad finalizes a pending character first.
    now += 200;
    kp.key(2, now); // か pending
    now += 100;
    let o = kp.key(KEY_CENTER, now);
    assert_eq!((o.action, o.consumed), (Action::Commit, true));
}

#[test]
fn bundled_engine_ha_ba_pa_cycle_both_fast_and_slow() {
    let Some(mut ctx) = setup() else { return };
    let mut kp = AquosKeypad::new(Layout::Keta, InputMode::Kanji);
    let mut now = 1_000u64;
    // Fast: 6 → は, * → ば, * → ぱ (pending in the keypad, reading updated live).
    now += 100;
    let o = kp.key(6, now);
    feed(&mut ctx, o.action, &o.text);
    assert_eq!(ctx.reading_kana().as_deref(), Some("は"));
    for expected in ["ば", "ぱ"] {
        now += 50;
        let o = kp.key(KEY_STAR, now);
        assert_eq!(o.action, Action::Replace);
        feed(&mut ctx, o.action, &o.text);
        assert_eq!(ctx.reading_kana().as_deref(), Some(expected));
    }
    // Timeout finalizes ぱ: the reading keeps it.
    now += DEFAULT_TIMEOUT_MS + 10;
    let o = kp.tick(now);
    assert_eq!(o.action, Action::Tick);
    assert_eq!(o.pending, "");
    assert_eq!(ctx.reading_kana().as_deref(), Some("ぱ"));
    // Slow: `*` after the timeout is the ケータイ 改行 action (S-Shoin), and
    // Java's aquosStarKey first cycles the committed convertible character
    // before the cursor (ぱ → は → ば) with Backspace + re-feed, as
    // aquosCycleLastVariant does, so no Enter is sent when that succeeds.
    for expected in ["は", "ば"] {
        now += 100;
        let o = kp.key(KEY_STAR, now);
        assert_eq!((o.action, o.consumed, o.pending.as_str()), (Action::Enter, true, ""));
        let reading = ctx.reading_kana().expect("composing reading");
        let unit: String = reading.chars().last().unwrap().to_string();
        let next = cycle_char_variant(&unit, true).expect("variant").text;
        assert_eq!(next, expected);
        ctx.key(KEY_BACKSPACE).expect("reading backspace");
        ctx.key(next.chars().next().unwrap() as i32).expect("re-feed");
        assert_eq!(ctx.reading_kana().as_deref(), Some(expected));
    }
    // Clear cancels the pending character in the state machine; the engine
    // side receives Backspace (clearStep step 3).
    now += 100;
    kp.key(6, now); // ほ
    feed(&mut ctx, Action::Append, "ほ");
    assert_eq!(ctx.reading_kana().as_deref(), Some("ばほ"));
    let o = kp.key(KEY_CLEAR, now + 50);
    assert_eq!(o.action, Action::Cancel);
    ctx.key(KEY_BACKSPACE).expect("clear backspace");
    assert_eq!(ctx.reading_kana().as_deref(), Some("ば"));
}
