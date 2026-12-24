//! ZenzLite distiller: builds the compact `zenzlite.bin` table for the
//! AQUOSケータイ3 build from Sweet IME's released context-statistics teacher
//! table (`system.ctx`, CC BY-SA 4.0) and the system dictionary (for
//! frequency-weighted vocabulary; no sentences are stored).
//!
//! Usage: zenzlite-distill <system.ctx> <system.dict> <out.bin>
//!                         [vocab_n=1536] [kanji_n=1536] [trigram_n=300000]
//!
//! This is the ZenzLite "distillation" step: the teacher table's hashed
//! character n-gram counts and kanji-pair associations are queried to build
//! dense INT8 tables (log-probabilities × 16, kanji lift × 20) and a small
//! character vocabulary. In the full Zenz model the teacher would be the
//! GPT-2 model's logits; here the released context-statistics table is the
//! teacher (see DESIGN_AQUOS3.md, "Distillation path").

use std::env;
use std::fs;
use std::io::Write;

const MAGIC: &[u8; 8] = b"SWZL0001";
const VERSION: u32 = 1;
const HEADER_LEN: usize = 256;
const VOCAB_MAP_LEN: usize = 65536;
const KANJI_START: usize = 0x4e00;
const KANJI_END: usize = 0xa000;
const KANJI_MAP_LEN: usize = KANJI_END - KANJI_START;
const NO_ID: u16 = 0xffff;

// Teacher (system.ctx) layout — same constants as
// crates/engine/src/converter/context_stats.rs.
const NGRAM_BYTES: usize = 8 + 4 * (65536 + (4 << 19) + (4 << 21) + (4 << 22));
const ID_BYTES: usize = 2 * (0xa000 - 0x4e00);
const PAIRS: usize = NGRAM_BYTES + 8 + ID_BYTES;
const FILE_BYTES: usize = PAIRS + 4096 * 4097 / 2;

const DEFAULT_WEIGHTS: [i8; 12] = [50, 90, 60, 30, 40, 20, 55, 60, 35, 9, 60, 0];

struct Teacher {
    bytes: Vec<u8>,
    levels: [f32; 256],
    total: f64,
}

impl Teacher {
    fn open(path: &str) -> Result<Self, String> {
        let bytes = fs::read(path).map_err(|e| format!("read {path}: {e}"))?;
        if bytes.len() != FILE_BYTES
            || &bytes[..8] != b"SWCTX001"
            || &bytes[NGRAM_BYTES..NGRAM_BYTES + 8] != b"SWPAIR01"
        {
            return Err("not a valid system.ctx teacher table".into());
        }
        let levels = std::array::from_fn(|i| if i == 0 { 0.0 } else { (i as f32 / 8.0).exp2() });
        let total: f64 = (0..65536usize).map(|c| Self::raw_unigram(&bytes, c) as f64).sum();
        Ok(Self {
            bytes,
            levels,
            total,
        })
    }

    fn raw_unigram(bytes: &[u8], c: usize) -> u32 {
        let off = 8 + c * 4;
        u32::from_le_bytes(bytes[off..off + 4].try_into().unwrap())
    }

    fn unigram(&self, c: u16) -> u32 {
        Self::raw_unigram(&self.bytes, c as usize)
    }

    fn read_u32(&self, slot: usize) -> u32 {
        let off = 8 + slot * 4;
        u32::from_le_bytes(self.bytes[off..off + 4].try_into().unwrap())
    }

    fn count(&self, key: u64, order: usize) -> f32 {
        if order == 1 {
            return self.unigram(key as u16) as f32;
        }
        const BITS: [usize; 3] = [19, 21, 22];
        const OFF: [usize; 3] = [65536, 65536 + (4 << 19), 65536 + (4 << 19) + (4 << 21)];
        let bits = BITS[order - 2];
        let off = OFF[order - 2];
        let h = key.wrapping_mul(0x9e3779b97f4a7c15);
        let tag = (h >> 16) as u32 & 0xffffff;
        let i = off + ((h >> (64 - bits)) as usize) * 4;
        for slot in i..i + 4 {
            let v = self.read_u32(slot);
            if v != 0 && (v & 0xffffff) == tag {
                return self.levels[(v >> 24) as usize];
            }
        }
        0.0
    }

    fn kanji_teacher_id(&self, c: u16) -> u16 {
        if !(0x4e00..0xa000).contains(&(c as usize)) {
            return 0;
        }
        let off = NGRAM_BYTES + 8 + 2 * (c as usize - 0x4e00);
        u16::from_le_bytes(self.bytes[off..off + 2].try_into().unwrap())
    }

    fn pair_lift(&self, a: u16, b: u16) -> i8 {
        if a == 0 || b == 0 || a > 4096 || b > 4096 {
            return 0;
        }
        let high = a.max(b) as usize;
        let low = a.min(b) as usize;
        let idx = PAIRS + high * (high - 1) / 2 + low - 1;
        self.bytes[idx] as i8
    }
}

fn main() -> Result<(), String> {
    let args: Vec<String> = env::args().collect();
    if args.len() < 4 {
        return Err("usage: zenzlite-distill <system.ctx> <system.dict> <out.bin> [vocab_n] [kanji_n] [trigram_n]".into());
    }
    let vocab_n: usize = args.get(4).and_then(|s| s.parse().ok()).unwrap_or(1536);
    let kanji_n: usize = args.get(5).and_then(|s| s.parse().ok()).unwrap_or(1536);
    let trigram_n: usize = args.get(6).and_then(|s| s.parse().ok()).unwrap_or(300_000);
    let t0 = std::time::Instant::now();
    let teacher = Teacher::open(&args[1])?;
    eprintln!(
        "teacher loaded: total unigram count {:.3e} ({:.1}s)",
        teacher.total,
        t0.elapsed().as_secs_f32()
    );

    // 1. Vocabulary: top characters by unigram frequency (excluding controls
    //    and rare code points), then sorted by code point for dense ids.
    let mut ranked: Vec<(u32, u16)> = (1u16..=0xffff)
        .filter(|&c| {
            !(0xd800..0xe000).contains(&c)
                && !(c as u8 as char).is_ascii_control()
                && c != 0xfeff
        })
        .map(|c| (teacher.unigram(c), c))
        .filter(|&(n, _)| n > 0)
        .collect();
    ranked.sort_unstable_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)));
    let mut vocab: Vec<u16> = ranked.iter().take(vocab_n).map(|&(_, c)| c).collect();
    vocab.sort_unstable();
    if vocab.len() < vocab_n {
        eprintln!("warning: only {} characters have counts", vocab.len());
    }
    let vocab_n = vocab.len();
    let mut vocab_map = vec![NO_ID; VOCAB_MAP_LEN];
    for (id, &c) in vocab.iter().enumerate() {
        vocab_map[c as usize] = id as u16;
    }
    eprintln!("vocab: {vocab_n} chars ({:.1}s)", t0.elapsed().as_secs_f32());

    // Keep a frequency-ordered subset for trigram enumeration (top 256).
    let top_k: Vec<u16> = ranked.iter().take(256).map(|&(_, c)| c).collect();

    // 2. Unigram log-probabilities.
    let unigram: Vec<f32> = vocab
        .iter()
        .map(|&c| {
            let n = teacher.unigram(c) as f64;
            ((n.max(1.0)) / teacher.total).ln() as f32
        })
        .collect();

    // 3. Bigram INT8 log-probabilities × 16 (0 = missing / back off).
    let mut bigram = vec![0i8; vocab_n * vocab_n];
    let mut bigram_filled = 0usize;
    for (a, &ca) in vocab.iter().enumerate() {
        let n_a = teacher.unigram(ca) as f32;
        if n_a <= 0.0 {
            continue;
        }
        for (b, &cb) in vocab.iter().enumerate() {
            if ca == cb {
                // Self-pairs: still query the teacher (e.g. いい, 時時).
            }
            let key = ca as u64 | (cb as u64) << 16;
            let hits = teacher.count(key, 2);
            if hits <= 0.0 {
                continue;
            }
            let p = (hits / n_a).clamp(1e-6, 1.0);
            let q = ((p.ln() * 16.0).round() as i32).clamp(-127, -1) as i8;
            bigram[a * vocab_n + b] = q;
            bigram_filled += 1;
        }
    }
    eprintln!(
        "bigram: {bigram_filled} entries ({:.1}s)",
        t0.elapsed().as_secs_f32()
    );

    // 4. Trigram table from the teacher: enumerate the top 256 characters,
    //    keep the most frequent 3-grams.
    let mut trigrams: Vec<(u64, u8, f32)> = Vec::new(); // key, q, hits
    let k = top_k.len();
    for &p2 in &top_k {
        for &p1 in &top_k {
            let ctx_key = p2 as u64 | (p1 as u64) << 16;
            let context = teacher.count(ctx_key, 2);
            if context < 8.0 {
                continue;
            }
            for &nx in &top_k {
                let key = p2 as u64 | (p1 as u64) << 16 | (nx as u64) << 32;
                let hits = teacher.count(key, 3);
                if hits < 24.0 {
                    continue;
                }
                let p = (hits / context).clamp(1e-6, 1.0);
                let q = ((p.ln() * 16.0).round() as i32).clamp(-127, -1) as u8;
                trigrams.push((key, q, hits));
            }
        }
    }
    eprintln!(
        "trigram candidates: {} ({:.1}s)",
        trigrams.len(),
        t0.elapsed().as_secs_f32()
    );
    trigrams.sort_unstable_by(|a, b| b.2.total_cmp(&a.2).then(a.0.cmp(&b.0)));
    trigrams.truncate(trigram_n);
    trigrams.sort_unstable_by(|a, b| a.0.cmp(&b.0));
    let trigram_n = trigrams.len();
    let trigram_keys: Vec<u64> = trigrams.iter().map(|&(k, _, _)| k).collect();
    let trigram_vals: Vec<i8> = trigrams.iter().map(|&(_, q, _)| q as i8).collect();

    // 5. Kanji tables: top kanji by frequency, compact map + pair lifts.
    let mut ranked_kanji: Vec<(u32, u16)> = (KANJI_START..KANJI_END)
        .map(|c| (teacher.unigram(c as u16), c as u16))
        .filter(|&(n, _)| n > 0)
        .collect();
    ranked_kanji.sort_unstable_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)));
    let kanji_chars: Vec<u16> = ranked_kanji.iter().take(kanji_n).map(|&(_, c)| c).collect();
    let kanji_n = kanji_chars.len();
    let mut kanji_map = vec![0u16; KANJI_MAP_LEN];
    for (i, &c) in kanji_chars.iter().enumerate() {
        kanji_map[c as usize - KANJI_START] = (i + 1) as u16;
    }
    let mut pairs = vec![0i8; kanji_n * (kanji_n + 1) / 2];
    let teacher_ids: Vec<u16> = kanji_chars
        .iter()
        .map(|&c| teacher.kanji_teacher_id(c))
        .collect();
    let mut nonzero = 0usize;
    for i in 0..kanji_n {
        for j in 0..=i {
            let lift = teacher.pair_lift(teacher_ids[i], teacher_ids[j]);
            if lift != 0 {
                nonzero += 1;
            }
            // compact ids are i+1, j+1
            let high = i + 1;
            let low = j + 1;
            let idx = high * (high - 1) / 2 + low - 1;
            pairs[idx] = lift;
        }
    }
    eprintln!(
        "kanji: {kanji_n} chars, {nonzero} non-zero pair lifts ({:.1}s)",
        t0.elapsed().as_secs_f32()
    );

    // 6. Write the table.
    let align = |x: usize| (x + 7) & !7;
    let mut off = HEADER_LEN;
    let vocab_map_off = off;
    off = align(off + vocab_map.len() * 2);
    let vocab_chars_off = off;
    off = align(off + vocab.len() * 2);
    let unigram_off = off;
    off = align(off + unigram.len() * 4);
    let bigram_off = off;
    off = align(off + bigram.len());
    let trigram_keys_off = off;
    off = align(off + trigram_keys.len() * 8);
    let trigram_vals_off = off;
    off = align(off + trigram_vals.len());
    let kanji_map_off = off;
    off = align(off + kanji_map.len() * 2);
    let kanji_chars_off = off;
    off = align(off + kanji_chars.len() * 2);
    let kanji_pairs_off = off;
    let total = align(off + pairs.len());

    let mut out = vec![0u8; total];
    out[..8].copy_from_slice(MAGIC);
    let put_u32 = |b: &mut [u8], off: usize, v: u32| b[off..off + 4].copy_from_slice(&v.to_le_bytes());
    put_u32(&mut out, 8, VERSION);
    put_u32(&mut out, 12, vocab_n as u32);
    put_u32(&mut out, 16, kanji_n as u32);
    put_u32(&mut out, 20, trigram_n as u32);
    put_u32(&mut out, 24, vocab_map_off as u32);
    put_u32(&mut out, 28, vocab_chars_off as u32);
    put_u32(&mut out, 32, unigram_off as u32);
    put_u32(&mut out, 36, bigram_off as u32);
    put_u32(&mut out, 40, trigram_keys_off as u32);
    put_u32(&mut out, 44, trigram_vals_off as u32);
    put_u32(&mut out, 48, kanji_map_off as u32);
    put_u32(&mut out, 52, kanji_chars_off as u32);
    put_u32(&mut out, 56, kanji_pairs_off as u32);
    put_u32(&mut out, 60, total as u32);
    for (i, w) in DEFAULT_WEIGHTS.iter().enumerate() {
        out[64 + i] = *w as u8;
    }
    out[80..84].copy_from_slice(&(teacher.total as f32).to_le_bytes());

    for (i, &v) in vocab_map.iter().enumerate() {
        out[vocab_map_off + i * 2..vocab_map_off + i * 2 + 2].copy_from_slice(&v.to_le_bytes());
    }
    for (i, &c) in vocab.iter().enumerate() {
        out[vocab_chars_off + i * 2..vocab_chars_off + i * 2 + 2].copy_from_slice(&c.to_le_bytes());
    }
    for (i, &v) in unigram.iter().enumerate() {
        out[unigram_off + i * 4..unigram_off + i * 4 + 4].copy_from_slice(&v.to_le_bytes());
    }
    for (i, &q) in bigram.iter().enumerate() {
        out[bigram_off + i] = q as u8;
    }
    for (i, &k) in trigram_keys.iter().enumerate() {
        out[trigram_keys_off + i * 8..trigram_keys_off + i * 8 + 8].copy_from_slice(&k.to_le_bytes());
    }
    for (i, &q) in trigram_vals.iter().enumerate() {
        out[trigram_vals_off + i] = q as u8;
    }
    for (i, &v) in kanji_map.iter().enumerate() {
        out[kanji_map_off + i * 2..kanji_map_off + i * 2 + 2].copy_from_slice(&v.to_le_bytes());
    }
    for (i, &c) in kanji_chars.iter().enumerate() {
        out[kanji_chars_off + i * 2..kanji_chars_off + i * 2 + 2].copy_from_slice(&c.to_le_bytes());
    }
    for (i, &q) in pairs.iter().enumerate() {
        out[kanji_pairs_off + i] = q as u8;
    }

    let mut f = fs::File::create(&args[3]).map_err(|e| format!("create {}: {e}", args[3]))?;
    f.write_all(&out).map_err(|e| e.to_string())?;
    eprintln!(
        "wrote {} ({} bytes, {:.2} MB) in {:.1}s",
        &args[3],
        out.len(),
        out.len() as f64 / 1e6,
        t0.elapsed().as_secs_f32()
    );
    Ok(())
}
