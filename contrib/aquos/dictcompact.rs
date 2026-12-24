//! Compacts an existing Sweet IME `system.dict` for the AQUOSケータイ3
//! build: keeps entries with `cost <= max_cost`, recompiles the FST/string
//! tables with the engine's own writer and copies the connection matrix and
//! POS features unchanged.
//!
//! Usage: dictcompact <in.dict> <out.dict> <max_cost> [--check "reading:context" ...]

use std::collections::HashSet;
use std::fs;
use std::io::BufWriter;

use fst::{IntoStreamer, Streamer};
use sweet_engine::dict::{Dictionary, SourceEntry, build};
use sweet_engine::Converter;

struct Raw {
    dim: u16,
    fst_off: usize,
    fst_len: usize,
    ent_off: usize,
    ent_count: usize,
    str_off: usize,
    str_len: usize,
    conn_off: usize,
    feat_off: usize,
    bytes: Vec<u8>,
}

impl Raw {
    fn open(path: &str) -> Result<Self, String> {
        let bytes = fs::read(path).map_err(|e| format!("read {path}: {e}"))?;
        if bytes.len() < 80 || &bytes[..8] != b"SWDICT01" {
            return Err("not a SWDICT01 dictionary".into());
        }
        let u32_at = |o: usize| u32::from_le_bytes(bytes[o..o + 4].try_into().unwrap());
        let u64_at = |o: usize| u64::from_le_bytes(bytes[o..o + 8].try_into().unwrap());
        let dim = u16::from_le_bytes(bytes[8..10].try_into().unwrap());
        Ok(Self {
            dim,
            fst_off: u64_at(16) as usize,
            fst_len: u64_at(24) as usize,
            ent_off: u64_at(32) as usize,
            ent_count: u64_at(40) as usize,
            str_off: u64_at(48) as usize,
            str_len: u64_at(56) as usize,
            conn_off: u64_at(64) as usize,
            feat_off: u64_at(72) as usize,
            bytes,
        })
    }

    fn surface(&self, off: u32, len: u16) -> &str {
        let s = self.str_off + off as usize;
        std::str::from_utf8(&self.bytes[s..s + len as usize]).unwrap_or("")
    }

    fn features(&self) -> Vec<String> {
        let mut out = Vec::with_capacity(self.dim as usize);
        let mut p = self.feat_off;
        for _ in 0..self.dim {
            let len = u16::from_le_bytes([self.bytes[p], self.bytes[p + 1]]) as usize;
            p += 2;
            out.push(String::from_utf8_lossy(&self.bytes[p..p + len]).into_owned());
            p += len;
        }
        out
    }

    fn matrix(&self) -> Vec<i16> {
        let n = self.dim as usize * self.dim as usize;
        let mut out = Vec::with_capacity(n);
        for i in 0..n {
            let p = self.conn_off + i * 2;
            out.push(i16::from_le_bytes([self.bytes[p], self.bytes[p + 1]]));
        }
        out
    }
}

fn main() -> Result<(), String> {
    let args: Vec<String> = std::env::args().collect();
    if args.len() < 4 {
        return Err("usage: dictcompact <in.dict> <out.dict> <max_cost> [--check reading:context ...]".into());
    }
    let input = &args[1];
    let output = &args[2];
    let max_cost: i32 = args[3].parse().map_err(|_| "max_cost must be an integer")?;

    let raw = Raw::open(input)?;
    let dim = raw.dim as usize;
    let features = raw.features();
    let matrix = raw.matrix();
    let fst = fst::Map::new(&raw.bytes[raw.fst_off..raw.fst_off + raw.fst_len])
        .map_err(|e| e.to_string())?;
    let mut stream = fst.stream();
    let mut entries: Vec<SourceEntry> = Vec::new();
    let mut total = 0usize;
    while let Some((key, value)) = stream.next() {
        let reading = String::from_utf8_lossy(key).into_owned();
        let first = (value >> 24) as usize;
        let count = (value & 0xff_ffff) as usize;
        for idx in first..first + count {
            if idx >= raw.ent_count {
                break;
            }
            total += 1;
            let p = raw.ent_off + idx * 12;
            let lid = u16::from_le_bytes([raw.bytes[p], raw.bytes[p + 1]]);
            let rid = u16::from_le_bytes([raw.bytes[p + 2], raw.bytes[p + 3]]);
            let cost = i16::from_le_bytes([raw.bytes[p + 4], raw.bytes[p + 5]]) as i32;
            let len = u16::from_le_bytes([raw.bytes[p + 6], raw.bytes[p + 7]]);
            let off = u32::from_le_bytes(raw.bytes[p + 8..p + 12].try_into().unwrap());
            if cost > max_cost {
                continue;
            }
            if lid as usize >= dim || rid as usize >= dim {
                continue;
            }
            entries.push(SourceEntry {
                reading: reading.clone(),
                surface: raw.surface(off, len).to_string(),
                lid,
                rid,
                cost: cost.clamp(0, i16::MAX as i32) as i16,
            });
        }
    }
    drop(stream);
    eprintln!(
        "input: {total} entries, kept {} ({:.1}%) with cost <= {max_cost}",
        entries.len(),
        entries.len() as f64 / total.max(1) as f64 * 100.0
    );

    let file = fs::File::create(output).map_err(|e| format!("create {output}: {e}"))?;
    let mut w = BufWriter::new(file);
    build(&mut w, entries, &features, &matrix).map_err(|e| e.to_string())?;
    let len = fs::metadata(output).map_err(|e| e.to_string())?.len();
    eprintln!("wrote {output}: {:.2} MB", len as f64 / 1e6);

    // Optional parity check: same plain lattice conversion on both dicts.
    if let Some(pos) = args.iter().position(|a| a == "--check") {
        let full = Converter::new(Dictionary::open(input).map_err(|e| e.to_string())?);
        let small = Converter::new(Dictionary::open(output).map_err(|e| e.to_string())?);
        let mut same = 0;
        let mut diff = 0;
        for arg in &args[pos + 1..] {
            let (reading, left) = arg.split_once(':').unwrap_or((arg.as_str(), ""));
            let a = full.convert_best(reading, &[], left);
            let b = small.convert_best(reading, &[], left);
            let sa = a.first().map(|c| c.surface()).unwrap_or_default();
            let sb = b.first().map(|c| c.surface()).unwrap_or_default();
            if sa == sb {
                same += 1;
            } else {
                diff += 1;
            }
            println!("{reading}\t{left}\t{sa}\t{sb}\t{}", if sa == sb { "same" } else { "DIFF" });
        }
        println!("parity: {same} same, {diff} different");
        let _ = HashSet::<String>::new();
    }
    Ok(())
}
