# AQUOSケータイ3 fork — table build tools

> **2026-12-24 更新（ZenzLite v2 合流）:** このフォルダの v1 ツール（`dictcompact.rs` による
> 29.55MB 辞書と `zenzlite-distill.rs` による 6.43MB PMI 表 `zenzlite.bin`）は **旧構成** です。
> 現在の APK は v1 の `zenzlite.bin` を同梱せず、代わりに次の 2 ファイルを同梱します
> （詳細・実測・再現手順は [`docs/DESIGN_AQUOS3.md`](../../docs/DESIGN_AQUOS3.md)）:
>
> | File | Size | Origin |
> |---|---:|---|
> | `assets/system.dict`（`data/system-aquos.dict`） | 17.24 MB | cost≤7000 の 509,260 語＋POS 共クラスタ（2,672→1,015, 連接行列 2.06MB） |
> | `assets/zenzlite.swz`（`data/zenzlite.swz`） | 12.79 MB | `zenz-v3.1-xsmall` を全行列 IQ4_XS（wte 共有）＋`n_positions=384` に再パック（`sweet-zenz-pack --iq4-wte`, `SWEET_PACK_NPOS=384`） |
>
> v1 の表は AJIMEE-Bench で 40.5%（辞書単体 49.0% から逆行）だったため廃止しました。
> 以下の v1 手順は参考（アーカイブ用）として残しています。

This folder holds the tools that produce the two compact data files used by
the AQUOSケータイ3 build (armeabi-v7a, Android 8.1 / API 27):

| File | Size | Built by |
|---|---:|---|
| `system.dict` (from `data/system-aquos.dict`) | 29.55 MB | `dictcompact.rs` from the upstream `assets/system.dict` (86.55 MB) |
| `zenzlite.bin` | 6.43 MB | `zenzlite-distill.rs` from Sweet IME's released `system.ctx` (117.75 MB) |

## 1. Compact dictionary

`dictcompact` keeps every entry with `cost <= 7000` (509,284 of 1,970,815
entries, 25.8 %), re-compiles the FST / entries / strings with the engine's
own `sweet_engine::dict::build`, and copies the connection matrix (2672²
i16, 14.28 MB) and POS features unchanged. The cost threshold preserves all
entries the sample checks needed (30/30 same conversion on sample readings;
see `DESIGN_AQUOS3.md`).

```sh
# from a checkout with the upstream assets/system.dict extracted to data/system.dict
rustc --edition 2024 -O contrib/aquos/dictcompact.rs -o /tmp/dictcompact  # or a cargo bin project
# (the file uses sweet-engine + fst; the easiest is a small cargo project:)
#   [dependencies] sweet-engine = { path = "../../src/sweet-ime-main/crates/engine" }
#   fst = "0.4"
dictcompact data/system.dict data/system-aquos.dict 7000 \
  --check "こうえん:今日は学校の" "しりょう:会議の" "でんしゃ:満員の"
# -> data/system-aquos.dict (29.55 MB), parity: 30 same, 0 different
```

## 2. ZenzLite teacher distillation

`zenzlite-distill.rs` queries the released context-statistics teacher table
`system.ctx` from the data release `context-stats-2026.12.21`
(SHA-256 `d7988eca16db22ff9c9b377025964f3b9f226ebb54aab74a527886038fe01cc2`,
117,746,704 bytes) and writes the dense INT8 `zenzlite.bin`:

* vocabulary 1,536 characters (top unigram counts, sorted by code point),
* unigram log probabilities (f32, 6 KB) and bigram log probabilities
  `×16` as i8 (`1536²`, 2.36 MB),
* 300,000 trigrams over the 256 most frequent characters (`u64 key + i8`,
  2.7 MB), sorted for binary search,
* 1,536 kanji with their triangular `i8` pair lift table `×20` (1.18 MB),
* INT8 scoring weights in the header (scale 1/100).

```sh
# cargo project with no dependencies (std only)
cargo build --release --manifest-path contrib/aquos/zenzlite-distill.Cargo.toml
zenzlite-distill system.ctx data/system.dict data/zenzlite.bin 1536 1536 300000
# -> data/zenzlite.bin (6,425,312 bytes) in ~2 s
```

The intermediate `zenzlite-distill.Cargo.toml` is just:

```toml
[package]
name = "zenzlite-distill"
version = "0.1.0"
edition = "2021"
```

## 3. License / provenance of the distilled table

`zenzlite.bin` is derived from `system.ctx`, which Sweet IME built from
JapaneseCorpus v2026.1123.29 (Japanese Wikipedia + Aozora Bunko) under
CC BY-SA 4.0. The derived table is distributed under CC BY-SA 4.0; the
notice is bundled in the APK at `assets/licenses/zenzlite-context-notice.txt`.
No sentences are stored — only character n-gram probabilities and kanji
co-occurrence lifts.

## 4. Full APK build

See `scripts/build-aquos.sh` (cargo armv7 + NDK r27c clang/lld +
aapt2 + javac + d8 + zipalign + apksigner). `crates/android/examples/zenzlite_eval.rs`
is a host diagnostic that compares conversion with and without ZenzLite.
