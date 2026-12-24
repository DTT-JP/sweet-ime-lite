//! ZenzLite v2: the compact on-device neural reranker for AQUOSケータイ3.
//!
//! ZenzLite v2 is the `zenz-v3.1-xsmall` GPT-2 model compressed to run next
//! to the dictionary on a 1 GB RAM phone (Snapdragon 210, `armeabi-v7a`):
//!
//! * every transformer weight matrix, and the tied token embedding / LM head
//!   (`wte` / `wte_t`), is stored as GGML `IQ4_XS` blocks in a `SWZENZ02`
//!   file (`assets/zenzlite.swz`, 12,787,392 bytes);
//! * the position-embedding table is trimmed from 1024 to 384 rows
//!   (`n_positions = 384`, enough for the longest conversion prompt);
//! * the file is memory-mapped read-only, so the resident memory is only the
//!   pages actually touched, and inference runs on the 2-thread Rayon pool
//!   capped in [`crate::init`].
//!
//! It is loaded as `sweet_zenz::ZenzReranker`, the exact same
//! `sweet_engine::Reranker` path as a user-installed full `zenz.swz`, so live
//! conversion, candidate re-ranking and repeated-homophone handling all work
//! unchanged. On AJIMEE-Bench (200 items) the bundled dictionary + this model
//! reach Acc@1 70.5 % / mean MinCER 4.55 % (see `zenzlite-v2/REPORT.md`).
//!
//! This module replaces the old 6.43 MB PMI table (`zenzlite.bin`), which
//! regressed AJIMEE-Bench Acc@1 from 49.0 % (dictionary alone) to 40.5 % and
//! is no longer bundled or loaded.

use std::io;
use std::path::Path;

use sweet_zenz::{Zenz, ZenzReranker};

/// File name of the bundled ZenzLite v2 model, copied out of the APK assets
/// into the app's files directory (next to `system.dict`).
pub const MODEL_FILE: &str = "zenzlite.swz";

/// Loads `zenzlite.swz` and wraps it in the standard `ZenzReranker`.
///
/// The model file is mapped read-only (no copy into the heap); an invalid or
/// missing file returns an error and the caller falls back to the dictionary
/// lattice, exactly as when no full `zenz.swz` is installed.
pub fn load(path: &Path) -> io::Result<ZenzReranker> {
    let zenz = Zenz::load(path)?;
    Ok(ZenzReranker::new(zenz))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    fn data_dir() -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../data")
    }

    #[test]
    fn rejects_a_file_that_is_not_a_swz_model() {
        let tmp = std::env::temp_dir().join("sweet-ime-not-a-model.swz");
        std::fs::write(&tmp, b"SWZL0001 not a model").unwrap();
        assert!(load(&tmp).is_err());
        let _ = std::fs::remove_file(&tmp);
    }

    #[test]
    fn zenzlite_v2_loads_and_converts_homophones_with_context() {
        let data = data_dir();
        let dict_path = data.join("system-aquos.dict");
        let model_path = data.join(MODEL_FILE);
        if !dict_path.is_file() || !model_path.is_file() {
            eprintln!("skipping: bundled dictionary / {MODEL_FILE} not present");
            return;
        }
        // Same construction as `crate::build` (dictionary + ZenzLiteReranker).
        let dict = sweet_engine::Dictionary::open(&dict_path).expect("open system-aquos.dict");
        let base = sweet_engine::Converter::new(
            sweet_engine::Dictionary::open(&dict_path).expect("open system-aquos.dict"),
        );
        let reranker = load(&model_path).expect("load zenzlite.swz");
        let conv = sweet_engine::Converter::new(dict).with_reranker(Box::new(reranker));
        assert!(conv.has_reranker());

        // Context disambiguates homophones that the dictionary lattice alone
        // gets wrong or leaves ambiguous.
        let cases: &[(&str, &str, &str)] = &[
            ("かみ", "紙を", "紙"),
            ("かね", "お金を", "金"),
            ("でんしゃ", "満員の", "電車"),
            ("こうえん", "今日は学校の", "公園"),
            ("あめ", "砂糖の", "飴"),
        ];
        let mut improved = 0usize;
        for &(reading, left, want) in cases {
            let got = &conv.convert_best(reading, &[], left)[0].surface();
            let plain = &base.convert_best(reading, &[], left)[0].surface();
            assert_eq!(got, want, "{reading} / {left} (dictionary alone: {plain})");
            improved += usize::from(plain != want);
        }
        assert!(improved >= 1, "ZenzLite v2 should improve at least one context homophone");
    }
}
