//! Host-side diagnostic: compares dictionary conversion with and without
//! ZenzLite v2 (`zenzlite.swz`, the IQ4_XS zenz-v3.1-xsmall model) on sample
//! readings. Run from the repo root:
//!
//!   cargo run -p sweet-android --example zenzlite_eval -- data/system-aquos.dict data/zenzlite.swz
//!
//! Not part of the APK; it reads the same files the IME maps.

use std::path::Path;

use sweet_engine::{Converter, Dictionary};
use sweet_zenz::ZenzReranker;

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let dict_path = args.get(1).cloned().unwrap_or_else(|| "data/system-aquos.dict".into());
    let zl_path = args.get(2).cloned().unwrap_or_else(|| "data/zenzlite.swz".into());
    let base = Converter::new(Dictionary::open(&dict_path).expect("system-aquos.dict"));
    let reranker: ZenzReranker = sweet_android::zenzlite::load(Path::new(&zl_path))
        .expect("zenzlite.swz (ZenzLite v2 model)");
    let conv = Converter::new(Dictionary::open(&dict_path).expect("system-aquos.dict"))
        .with_reranker(Box::new(reranker));
    let cases: &[(&str, &str)] = &[
        ("こうえん", "今日は学校の"),
        ("こうえん", "昨日は学会の"),
        ("こうえん", "近所の"),
        ("きかい", "新しい"),
        ("きかい", "会社の"),
        ("しりょう", "会議の"),
        ("しりょう", "昨日の課題の"),
        ("かんじ", "難しい"),
        ("へんかん", "漢字の"),
        ("かいぎ", "明日の"),
        ("きのう", ""),
        ("あした", ""),
        ("にほん", "東京都と"),
        ("でんしゃ", "満員の"),
        ("おんがく", "好きな"),
        ("しゃしん", "旅行の"),
        ("めーる", "届いた"),
        ("てがみ", "遠い国からの"),
        ("あめ", "梅雨の"),
        ("あめ", "砂糖の"),
        ("かみ", "紙を"),
        ("はな", "鼻の"),
        ("はし", "箸を"),
        ("はし", "橋を"),
        ("かね", "お金を"),
        ("とる", "写真を"),
        ("みる", "夢を"),
        ("あう", "都合が"),
        ("きょうはいいてんきですね", ""),
        ("あしたはかいぎのしりょうをつくります", ""),
    ];
    println!("{:<28} {:<12} {:<22} | {}", "reading", "left", "lattice", "zenzlite_v2");
    let mut changed = 0;
    for (reading, left) in cases {
        let plain = base.convert_best(reading, &[], left);
        let reranked = conv.convert_best(reading, &[], left);
        let a = plain.first().map(|c| c.surface()).unwrap_or_default();
        let b = reranked.first().map(|c| c.surface()).unwrap_or_default();
        if a != b {
            changed += 1;
        }
        println!("{:<28} {:<12} {:<22} | {}", reading, left, a, b);
        for (i, c) in reranked.iter().take(4).enumerate() {
            println!("    #{} {:<18} cost={}", i, c.surface(), c.cost);
        }
    }
    println!("changed by zenzlite_v2: {changed}/{}", cases.len());

    // Host-side latency and memory measurement (x86_64 host, not the phone).
    let t0 = std::time::Instant::now();
    let rounds = 20usize;
    for _ in 0..rounds {
        for (reading, left) in cases {
            let _ = conv.convert_best(reading, &[], left);
        }
    }
    let total_ms = t0.elapsed().as_secs_f64() * 1000.0;
    println!(
        "latency: {:.3} ms / conversion ({} conversions, host x86_64)",
        total_ms / (rounds * cases.len()) as f64,
        rounds * cases.len()
    );
    if let Ok(status) = std::fs::read_to_string("/proc/self/status") {
        for line in status.lines() {
            if line.starts_with("VmRSS") || line.starts_with("VmHWM") {
                println!("{line}");
            }
        }
    }
    drop(base);
}
