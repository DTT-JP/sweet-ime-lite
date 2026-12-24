//! Converts a Hugging Face zenz model directory (config.json,
//! model.safetensors, vocab.json, merges.txt), a `.gguf` file, or (with
//! `--q8`) an existing `.swz` file into the single mmap-able `.swz` file the
//! IME loads.
//!
//!   sweet-zenz-pack <hf model dir | model.gguf> <out.swz>
//!   sweet-zenz-pack --q8 <hf model dir | model.gguf | model.swz> <out.swz>

use std::process::ExitCode;

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().collect();
    let (mode, src, out) = match args.as_slice() {
        [_, src, out] => (0u8, src.as_str(), out.as_str()),
        [_, flag, src, out] if flag == "--q8" => (1u8, src.as_str(), out.as_str()),
        [_, flag, src, out] if flag == "--iq4" => (2u8, src.as_str(), out.as_str()),
        [_, flag, src, out] if flag == "--iq4-mlp" => (3u8, src.as_str(), out.as_str()),
        [_, flag, src, out] if flag == "--iq4-attn" => (4u8, src.as_str(), out.as_str()),
        [_, flag, src, out] if flag == "--iq4-wte" => (5u8, src.as_str(), out.as_str()),
        _ => {
            eprintln!(
                "usage: sweet-zenz-pack <hf model dir | model.gguf> <out.swz>\n       sweet-zenz-pack --q8 <hf model dir | model.gguf | model.swz> <out.swz>\n       sweet-zenz-pack --iq4 <hf model dir | model.gguf | model.swz> <out.swz>\n       sweet-zenz-pack --iq4-mlp|--iq4-attn <hf dir | model.gguf | model.swz> <out.swz>"
            );
            return ExitCode::from(2);
        }
    };
    let npos: Option<usize> = std::env::var("SWEET_PACK_NPOS").ok().and_then(|v| v.parse().ok());
    let t = std::time::Instant::now();
    let res = match mode {
        0 => sweet_zenz::Zenz::pack(src.as_ref(), out.as_ref()),
        1 => sweet_zenz::Zenz::pack_q8(src.as_ref(), out.as_ref()),
        2 => sweet_zenz::Zenz::pack_iq4_mixed(src.as_ref(), out.as_ref(), true, true, npos),
        3 => sweet_zenz::Zenz::pack_iq4_mixed(src.as_ref(), out.as_ref(), false, true, npos),
        4 => sweet_zenz::Zenz::pack_iq4_mixed(src.as_ref(), out.as_ref(), true, false, npos),
        _ => sweet_zenz::Zenz::pack_iq4_wte(src.as_ref(), out.as_ref(), npos),
    };
    if let Err(e) = res {
        eprintln!("pack failed: {e}");
        return ExitCode::FAILURE;
    }
    // Sanity check: reload and convert a sentence.
    match sweet_zenz::Zenz::load(out) {
        Ok(z) => {
            let p = sweet_zenz::Zenz::prompt("きょうはいいてんきですね", "");
            println!(
                "packed {out} in {:.2?}; test: {}",
                t.elapsed(),
                z.generate(&p, 30)
            );
            ExitCode::SUCCESS
        }
        Err(e) => {
            eprintln!("reload failed: {e}");
            ExitCode::FAILURE
        }
    }
}
