//! Host-side AJIMEE-Bench harness (JWTD_v2/v1) for comparing SweetIME
//! configurations through one identical code path.
//!
//! Conversion and scoring mirror `sweet-cli eval-ajimee`
//! (`crates/cli/src/ajimee.rs`): katakana→hiragana reading normalization,
//! `Converter::convert_best(reading, &[], context_text)` for the top-1
//! surface, exact-match Acc@1 against any acceptable reference, and MinCER
//! (minimum Unicode Levenshtein CER over the acceptable references).
//!
//! Usage:
//!   ajimee_bench <dict-path> <evaluation_items.json> [none|zenz:<path>|zenzlite:<path>]
//!
//! Optional environment:
//!   BENCH_LABEL=<name>       label written into the summary
//!   BENCH_OUT_JSONL=<path>   per-item results (JSON Lines)
//!   BENCH_OUT_SUMMARY=<path> summary JSON
//!   BENCH_POSITIONS=0,5,9    evaluate only these 0-based item positions
//!   BENCH_LIMIT=N            evaluate only the first N items
//!   BENCH_WARMUP=N           dummy conversions before the timed loop (default 3)
//!   BENCH_LATTICE_TOPK=1     for a dictionary-only run, rank the top-10 candidate
//!                            list from `Converter::lattice_candidates(.., 10)`
//!                            (the IME's next-candidate pool) instead of the
//!                            single candidate `convert_best` returns without a
//!                            reranker; the scored top-1 surface stays
//!                            `convert_best`'s

use std::io::{BufReader, Write};
use std::path::Path;
use std::time::Instant;

use serde::Deserialize;
use serde_json::{Value, json};
use sweet_android::zenzlite;
use sweet_engine::Converter;
use sweet_engine::Dictionary;
use sweet_zenz::{Zenz, ZenzReranker};

#[derive(Deserialize)]
struct Item {
    index: String,
    context_text: String,
    input: String,
    expected_output: Vec<String>,
}

/// Same kana normalization as `crates/cli/src/ajimee.rs`.
fn reading(input: &str) -> String {
    input
        .chars()
        .map(|ch| match ch {
            'ァ'..='ヶ' | 'ヽ'..='ヾ' => char::from_u32(u32::from(ch) - 0x60).unwrap_or(ch),
            _ => ch,
        })
        .collect()
}

/// Same Unicode Levenshtein CER as `crates/cli/src/ajimee.rs` and the
/// AJIMEE-Bench `utils.py::calculate_CER`.
fn cer(reference: &str, output: &str) -> f64 {
    let output: Vec<_> = output.chars().collect();
    let mut row: Vec<_> = (0..=output.len()).collect();
    let mut len = 0;
    for expected in reference.chars() {
        let mut diagonal = row[0];
        len += 1;
        row[0] = len;
        for (index, &actual) in output.iter().enumerate() {
            let above = row[index + 1];
            row[index + 1] =
                (diagonal + usize::from(expected != actual)).min(1 + row[index].min(above));
            diagonal = above;
        }
    }
    if len == 0 {
        f64::INFINITY
    } else {
        row[output.len()] as f64 / len as f64
    }
}

fn path_bytes(path: &str) -> u64 {
    let p = Path::new(path);
    let Ok(meta) = std::fs::metadata(p) else {
        return 0;
    };
    if meta.is_file() {
        return meta.len();
    }
    let mut total = 0;
    if let Ok(entries) = std::fs::read_dir(p) {
        for e in entries.flatten() {
            if let Ok(m) = e.metadata() {
                if m.is_file() {
                    total += m.len();
                }
            }
        }
    }
    total
}

fn status_kb(name: &str) -> Option<u64> {
    let text = std::fs::read_to_string("/proc/self/status").ok()?;
    for line in text.lines() {
        if let Some(rest) = line.strip_prefix(name) {
            let rest = rest.trim_start_matches(':').trim();
            if let Some(num) = rest.split_whitespace().next() {
                return num.parse().ok();
            }
        }
    }
    None
}

fn percentile(sorted: &[f64], pct: usize) -> f64 {
    if sorted.is_empty() {
        return 0.0;
    }
    let idx = (pct * sorted.len()).div_ceil(100).saturating_sub(1);
    sorted[idx.min(sorted.len() - 1)]
}

#[derive(Default)]
struct Agg {
    n: usize,
    correct: usize,
    sum_min_cer: f64,
    sum_cer_first: f64,
    mrr10_sum: f64,
    top5: usize,
    top10: usize,
    ser: usize,
    ms: Vec<f64>,
}

impl Agg {
    fn add(&mut self, correct: bool, min_cer: f64, cer_first: f64, rank10: Option<usize>, ms: f64) {
        self.n += 1;
        self.correct += usize::from(correct);
        self.sum_min_cer += min_cer;
        self.sum_cer_first += cer_first;
        self.ms.push(ms);
        if let Some(r) = rank10 {
            self.mrr10_sum += 1.0 / r as f64;
            if r <= 5 {
                self.top5 += 1;
            }
            if r <= 10 {
                self.top10 += 1;
            }
        }
        if min_cer > 0.0 {
            self.ser += 1;
        }
    }

    fn to_json(&self, latency: bool) -> Value {
        let n = self.n.max(1);
        let mut json = json!({
            "n": self.n,
            "acc1_hits": self.correct,
            "acc1_pct": 100.0 * self.correct as f64 / n as f64,
            "mean_mincer_pct": 100.0 * self.sum_min_cer / n as f64,
            "mean_cer_first_ref_pct": 100.0 * self.sum_cer_first / n as f64,
            "mrr_at_10": self.mrr10_sum / n as f64,
            "top5_hits": self.top5,
            "top5_pct": 100.0 * self.top5 as f64 / n as f64,
            "top10_hits": self.top10,
            "top10_pct": 100.0 * self.top10 as f64 / n as f64,
            "ser_hits": self.ser,
            "ser_pct": 100.0 * self.ser as f64 / n as f64,
        });
        if latency && !self.ms.is_empty() {
            let mut sorted = self.ms.clone();
            sorted.sort_by(|a, b| a.partial_cmp(b).unwrap());
            let total: f64 = sorted.iter().sum();
            json["latency_ms"] = json!({
                "mean": total / sorted.len() as f64,
                "p50": percentile(&sorted, 50),
                "p95": percentile(&sorted, 95),
                "p99": percentile(&sorted, 99),
                "min": sorted[0],
                "max": sorted[sorted.len() - 1],
                "total_s": total / 1000.0,
            });
        }
        json
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 3 {
        eprintln!(
            "usage: ajimee_bench <dict-path> <evaluation_items.json> [none|zenz:<path>|zenzlite:<path>]"
        );
        std::process::exit(2);
    }
    let dict_path = &args[1];
    let items_path = &args[2];
    let spec = args.get(3).map(String::as_str).unwrap_or("none");
    let label = std::env::var("BENCH_LABEL").unwrap_or_else(|_| "config".into());
    let warmup: usize = std::env::var("BENCH_WARMUP")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(3);

    let load_start = Instant::now();
    let dict = Dictionary::open(dict_path).expect("open system dict");
    let entry_count = dict.entry_count();
    let mut conv = Converter::new(dict);
    let model_bytes = if let Some(p) = spec.strip_prefix("zenz:") {
        let t = Instant::now();
        let zenz = Zenz::load(p).expect("load zenz model");
        eprintln!("zenz model {p} loaded in {:.2?}", t.elapsed());
        conv = conv.with_reranker(Box::new(ZenzReranker::new(zenz)));
        path_bytes(p)
    } else if let Some(p) = spec.strip_prefix("zenzlite:") {
        let t = Instant::now();
        let reranker = zenzlite::load(Path::new(p)).expect("load zenzlite.swz (ZenzLite v2 model)");
        eprintln!("zenzlite v2 model {p} loaded in {:.2?}", t.elapsed());
        conv = conv.with_reranker(Box::new(reranker));
        path_bytes(p)
    } else if spec == "none" {
        0
    } else {
        panic!("unknown reranker spec: {spec}");
    };
    let load_ms = load_start.elapsed().as_secs_f64() * 1000.0;
    let rss_after_load_kb = status_kb("VmRSS").unwrap_or(0);
    eprintln!(
        "loaded {} dict entries ({:.2?}); RSS after load {} kB",
        entry_count,
        load_start.elapsed(),
        rss_after_load_kb
    );

    let reader = BufReader::new(std::fs::File::open(items_path).expect("open items"));
    let items: Vec<Item> = serde_json::from_reader(reader).expect("parse evaluation_items.json");

    let positions: Option<Vec<usize>> = std::env::var("BENCH_POSITIONS").ok().map(|s| {
        let mut v: Vec<usize> = s
            .split(',')
            .filter(|x| !x.trim().is_empty())
            .map(|x| x.trim().parse().expect("BENCH_POSITIONS number"))
            .collect();
        v.sort_unstable();
        v.dedup();
        v
    });
    let limit: Option<usize> = std::env::var("BENCH_LIMIT")
        .ok()
        .and_then(|v| v.parse().ok());
    let selected: Vec<(usize, &Item)> = items
        .iter()
        .enumerate()
        .filter(|(pos, _)| positions.as_ref().is_none_or(|ps| ps.contains(pos)))
        .take(limit.unwrap_or(usize::MAX))
        .collect();
    assert!(!selected.is_empty(), "no items selected");

    // Warm-up conversions (not timed, not scored) so thread pools, scratch
    // buffers and lazy model setup are ready before the timed loop.
    let warmups = [
        ("にほん", ""),
        ("きょうはいいてんきですね", ""),
        ("あしたはかいぎのしりょうをつくります", ""),
        ("かみ", "紙を"),
    ];
    for i in 0..warmup {
        let (r, c) = warmups[i % warmups.len()];
        let _ = conv.convert_best(r, &[], c);
    }

    let jsonl_path = std::env::var("BENCH_OUT_JSONL").ok();
    let mut jsonl = jsonl_path
        .as_ref()
        .map(|p| std::fs::File::create(p).expect("create jsonl"));
    let summary_path = std::env::var("BENCH_OUT_SUMMARY").ok();

    let lattice_topk = std::env::var("BENCH_LATTICE_TOPK").is_ok() && spec == "none";
    let mut lattice_top1_mismatch = 0usize;
    let mut all = Agg::default();
    let mut with_ctx = Agg::default();
    let mut without_ctx = Agg::default();
    let mut changed_from_lattice = 0usize;

    for (pos, item) in &selected {
        let input = reading(&item.input);
        let start = Instant::now();
        let candidates = conv.convert_best(&input, &[], &item.context_text);
        let elapsed = start.elapsed();
        let ms = elapsed.as_secs_f64() * 1000.0;
        let surfaces_full: Vec<String> = candidates.iter().map(|c| c.surface()).collect();
        let output = surfaces_full.first().cloned().unwrap_or_default();
        let top10: Vec<String> = if lattice_topk {
            let pool: Vec<String> = conv
                .lattice_candidates(&input, &item.context_text, 10)
                .iter()
                .map(|c| c.surface())
                .collect();
            if pool.first().map(String::as_str) != Some(output.as_str()) {
                lattice_top1_mismatch += 1;
            }
            pool
        } else {
            surfaces_full.iter().take(10).cloned().collect()
        };
        let correct = item.expected_output.contains(&output);
        let min_cer = item
            .expected_output
            .iter()
            .map(|r| cer(r, &output))
            .fold(f64::INFINITY, f64::min);
        let cer_first = cer(&item.expected_output[0], &output);
        let rank10 = top10
            .iter()
            .position(|s| item.expected_output.contains(s))
            .map(|i| i + 1);
        if let Some(r) = rank10 {
            if r > 1 {
                changed_from_lattice += 1;
            }
        }
        all.add(correct, min_cer, cer_first, rank10, ms);
        if item.context_text.is_empty() {
            without_ctx.add(correct, min_cer, cer_first, rank10, ms);
        } else {
            with_ctx.add(correct, min_cer, cer_first, rank10, ms);
        }
        if let Some(f) = jsonl.as_mut() {
            let line = json!({
                "pos": pos,
                "index": item.index,
                "context_text": item.context_text,
                "input": item.input,
                "expected_output": item.expected_output,
                "output": output,
                "candidates_top10": top10,
                "candidates_returned": surfaces_full.len(),
                "correct": correct,
                "min_cer": min_cer,
                "cer_first_ref": cer_first,
                "rank10": rank10,
                "ms": ms,
            });
            writeln!(f, "{line}").expect("write jsonl");
        }
    }
    if let Some(f) = jsonl.as_mut() {
        f.flush().ok();
    }

    let vmhwm_kb = status_kb("VmHWM").unwrap_or(0);
    let vmrss_kb = status_kb("VmRSS").unwrap_or(0);

    let mut summary = json!({
        "label": label,
        "dict_path": dict_path,
        "dict_bytes": path_bytes(dict_path),
        "dict_entries": entry_count,
        "reranker": spec,
        "model_bytes": model_bytes,
        "items_file": items_path,
        "dataset_total_items": items.len(),
        "evaluated_positions": selected.iter().map(|(p, _)| *p).collect::<Vec<_>>(),
        "warmup_conversions": warmup,
        "load_ms": load_ms,
        "rss_after_load_kb": rss_after_load_kb,
        "vmhwm_kb": vmhwm_kb,
        "vmrss_kb": vmrss_kb,
        "all": all.to_json(true),
        "with_context": with_ctx.to_json(false),
        "without_context": without_ctx.to_json(false),
        "reranked_above_top1_hits": changed_from_lattice,
        "topk_source": if lattice_topk { json!("lattice_candidates(10) (dictionary-only pool)") } else { json!("convert_best returned candidates (top 10)") },
        "lattice_top1_mismatch": lattice_top1_mismatch,
    });
    if let Some(path) = summary_path.as_ref() {
        std::fs::write(path, serde_json::to_string_pretty(&summary).unwrap())
            .expect("write summary");
    }
    // Also print the summary as the last line of stdout for convenience.
    summary["summary_path"] = json!(summary_path);
    println!("SUMMARY {}", summary);
}
