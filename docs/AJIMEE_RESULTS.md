# AJIMEE-Bench 実測結果 — SweetIME 4構成＋ベースライン（＋診断）

> 注: 本レポートは計測時のビルド環境（コンテナ内の作業ディレクトリ）で書かれた記録です。
> パス中の `<build-env>` はその作業ディレクトリを表します（このリポジトリのルートは `sweet-ime-lite/`）。

実施日: 2026-12-24（Asia/Tokyo）
計測環境: Linux 6.12 x86_64 コンテナ / AMD EPYC 9R14 4 vCPU / MemTotal 4,023,792 kB（約 3.84 GiB）/ Rust 1.100.1 `--release`（workspace profile: lto=thin, debug=1）
対象ソース: `<build-env>/src/sweet-ime-main`（sweet-ime 2.4.0 上流 tarball を 2026-12-24 に取得した AQUOS3 fork）

> すべて **実際に計測した値** です。推定・補間・未計測値の代用はしていません。
> 計測はすべて **ホスト x86_64** 上。実機 AQUOSケータイ3（Snapdragon 210 / ARMv7）でのレイテンシ・RSS は未計測です（精度は同一エンジン実装によるスコア）。

---

## 1. データセットと公式指標

| 項目 | 内容 |
|---|---|
| データセット | azooKey/AJIMEE-Bench（公開リポジトリ `main`、最終コミット `401666cd56` 2025-01-13） |
| 使用ファイル | `JWTD_v2/v1/evaluation_items.json`（公開リポジトリに存在する唯一の版。`v2` は公開されていない） |
| 件数 | **200 件**（`context_text` あり 100 件 / なし 100 件。入力長 5〜117 文字、平均 29.1 文字。許容解 1〜14 個、平均 2.11 個） |
| SHA-256 | `e9eb668fd6aa14b1e26436f429b5550108af0a1dfd443b8cea0bcb3ab3028fca`（`<build-env>/bench/evaluation_items.json`） |
| ライセンス | CC-BY-SA 3.0（日本語 Wikipedia 入力誤りデータセット v2 由来） |
| 公式採点 | `utils.py`（CC0 1.0 U）：`calculate_accuracy_at1` = 許容解のいずれかと完全一致なら 1、`calculate_MinCER` = 許容解ごとに CER を計算し最小値。CER = Levenshtein(reference, hypothesis) / len(reference) |

### 「Mなんたら」の指標について
ユーザーが言っていた「誤り度というか（Mなんたらの3文字のやつ）」は **MinCER**（Minimum Character Error Rate、5文字の M 始まり）です。AJIMEE-Bench の公式な誤り度指標は次のとおりで、`sweet-cli eval-ajimee`（`crates/cli/src/ajimee.rs`）も同じ 2 指標を出力します。

- **Acc@1** = 完全一致した件数 / N（%）
- **mean MinCER** = 各項目の「許容解のうち最小の CER」の全体平均。`%` 表示（例: 1.32%）
- MCR / MAR / WER は AJIMEE-Bench には定義されていません（WER は分かち書きが必要なため未算出）。
- 追加で計測した指標:
  - **MRR@10** = 候補列 top-10 内で最初に許容解が現れる順位の逆数の平均
  - **Top-5 / Top-10** = 候補列 top-5 / top-10 に許容解が含まれる件数・割合
  - **SER** = 最小 CER > 0 の件数・割合（＝完全一致でなかった割合。Acc@1 の補数と同値）
  - **mean CER(第1参照)** = `expected_output[0]` に対する CER の平均（参考値）
  - **レイテンシ** = 1 項目あたり `convert_best(reading, &[], context_text)` の時間（平均 / p50 / p95 / 最大 / 合計）。モデルと辞書のロード時間は別計測で含まない
  - **ピーク RSS** = `/proc/self/status` の `VmHWM`（kB、MiB 併記）

> 候補列について: ニューラルの再ランク付き構成では `convert_best` が返す候補列（8〜20 件など）の上位 10 件を Top-K / MRR に使用。リランカーなし構成では `convert_best` が候補 1 件しか返さないため（`sweet-cli` と同じ挙動）、トップ 1 は `convert_best` の結果のまま、Top-K / MRR 用の列には `Converter::lattice_candidates(reading, context, 10)`（IME の次候補プール相当）を使用した。両者の先頭候補は 200 件すべてで一致を確認（`lattice_top1_mismatch = 0`）。

---

## 2. 計測した構成と使用アーティファクト

| # | 構成名 | 辞書 | リランカー/モデル | 実測ファイルサイズ |
|---|---|---|---|---:|
| 1 | 本物 SweetIME + sweet-zenz v1.2 small | `data/system.dict`（フル） | `sweet-zenz-v1.2-small-bf16.swz` | 380,395,136 B（380.40 MB / 362.8 MiB） |
| 2 | 本物 SweetIME + zenz v3.1 xsmall | `data/system.dict`（フル） | `zenz-v3.1-xsmall.swz` | 102,510,848 B（102.51 MB / 97.8 MiB） |
| 3 | SweetIMELite（コンパクト辞書）単体 | `data/system-aquos.dict`（29.55 MB） | なし | — |
| 4 | SweetIMELite + ZenzLite | `data/system-aquos.dict`（29.55 MB） | `data/zenzlite.bin` | 6,425,312 B（6.43 MB） |
| 5 | ベースライン: 本物 SweetIME フル辞書のみ | `data/system.dict`（86.55 MB） | なし | — |

### アーティファクトの詳細（サイズ・エントリ数・SHA-256）

| ファイル | サイズ (bytes) | 内容 | SHA-256 |
|---|---:|---|---|
| `src/sweet-ime-main/data/system.dict` | 86,552,617 | フル辞書 1,970,815 エントリ（上流 v2.4.0 APK の `assets/system.dict`） | `3431e97fe8d9575f767ddc1a7888ef3c525a32deaa871d1733c489d87d781e03` |
| `src/sweet-ime-main/data/system-aquos.dict` | 29,553,097 | コンパクト辞書 509,284 エントリ（cost ≤ 7000 で絞ったもの。APK 同梱版と同一） | `f4ec5249dd6f30fc48eb62061f4bcf71b24e6ddac005d2bd11f9042764886e1f` |
| `src/sweet-ime-main/data/zenzlite.bin` | 6,425,312 | ZenzLite INT8 蒸留テーブル（語彙 1536 字 / tri 300,000、重みはヘッダに格納） | `4c265859b088b098b11904628c3dc0b950662ffe5bba46cdccb8ee0695fdb63c` |
| `bench/models/zenz-v3.1-xsmall/model.safetensors` | 45,030,848 | Miwa-Keita/zenz-v3.1-xsmall @ `a728931c8b4867a53ca33d1ff3fe7360b0f15cd5`（config/vocab/merges は `get-zenz.sh` のピン留め SHA-256 と一致） | `83d614498cd4cffead7c030539e37e802559db25843e8caf7a551e8549653210` |
| `bench/models/zenz-v3.1-xsmall.swz` | 102,510,848 | 上記を `sweet-zenz-pack`（既定 = F32 パック）で変換（`get-zenz.sh` と同じ手順） | `cc57d40239a0623344a3186c1b6ccc04e17a7f316a1668a16b064fd94c150aaa` |
| `bench/models/sweet-zenz-v1.2-small-bf16/model.safetensors` | 180,915,904 | haruuuuu-1256/sweet-zenz-v1.2-small @ `ab458adfb31c22a82eb772159ab998ebc342dd11`（bf16） | `175c8575e2f12fdd5b02cec703e7d9daf9ab3d8e4c4dc9cc4a377cca3c9c79cc` |
| `bench/models/sweet-zenz-v1.2-small-bf16.swz` | 380,395,136 | 上記を `sweet-zenz-pack`（既定 = F32 パック）で変換。**ユーザー言及の「~380MB」に対応する形** | `3dfcc836f51b18ae263e3e354055187557c0d445f875ed35736aa8daf81add6f` |
| `bench/models/sweet-zenz-v1.2-small/ggml-model-Q8_0.gguf` | 98,970,144 | haruuuuu-1256/sweet-zenz-v1.2-small-gguf @ `a95969b5333420bde1fc2d4a2a4afe4494575ad1`（`get-zenz.sh` のピン留め SHA-256 と一致） | `1d2c4ce15ef2d097e7ede009457164d2173b74b4646c5141c1c48e720fe1776f` |
| `bench/models/sweet-zenz-v1.2-small.swz` | 98,922,816 | 上記 GGUF を `sweet-zenz-pack` で変換 | `7a0c67483d3b929ea59ae197176428a17427b8e9195fd962ab1c1a975edf66f6` |
| （診断）`bench/models/sweet-zenz-v1.2-small-bf16-q8.swz` | 98,934,784 | bf16 を `sweet-zenz-pack --q8` で Q8 化（EOS 正常） | `cddcca8511d108d2258a24ac20a612ce90add57b73d7c2cd0065e5d5f15b1b1a` |
| （参考）`bench/models/zenz-v3.1-small/model.safetensors` | 180,915,904 | Miwa-Keita/zenz-v3.1-small @ `344612e331bf3ba752a9bfef6633c93c6b933ebb` | `e167291de8e276ec30c5753a58fa5de39222a3829ff3ff433d347499f17b5e8f` |
| （参考）`bench/models/zenz-v3.1-small.swz` | 380,413,120 | 上記を `sweet-zenz-pack`（既定 = F32）で変換 | `e9d50f5cecbdab7095dd88a56f8839d5270156bc5acb6c3b726e8163dacc6c8f` |

補足:
- `sweet-zenz-v1.2-small`（bf16 リポジトリ）には `vocab.json` / `merges.txt` が無いので、`tokenizer.json` の `model.vocab` / `model.merges` から復元して `sweet-zenz-pack` に渡した。復元した語彙 6000 語とマージ 5764 個は、GGUF の `tokenizer.ggml.tokens` / `tokenizer.ggml.merges` と ID まで完全一致することを確認済み。
- 「sweet-zenz v1.2 small ~380MB」は bf16 safetensors (180.9 MB) を SweetIME 標準の `sweet-zenz-pack`（F32 パック）にした `.swz` のサイズ 380.4 MB に対応する。`get-zenz.sh` がピン留めしているのは GGUF Q8_0（99.0 MB → swz 98.9 MB）のほうで、こちらには後述の EOS メタデータ問題がある（§4）。

---

## 3. 結果: 本番 5 構成（全 200 件、同一ハーネス・同一採点式）

### 3.1 メイン表

| 構成 | N | Acc@1 | mean MinCER | mean CER(第1参照) | MRR@10 | Top-5 | Top-10 | SER | 平均 ms | p50 ms | p95 ms | 最大 ms | ピーク RSS (VmHWM) | ロード ms |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **1. 本物 SweetIME + sweet-zenz v1.2 small** (bf16→F32 swz 380.40 MB) | 200 | **176/200 = 88.00%** | **1.3169%** | 3.943% | 0.8965 | 186/200 (93.0%) | 189/200 (94.5%) | 24 (12.0%) | 30.02 | 20.40 | 83.63 | 321.99 | **210,868 kB (205.9 MiB)** | 5,364 ms |
| **2. 本物 SweetIME + zenz v3.1 xsmall** (swz 102.51 MB) | 200 | **151/200 = 75.50%** | **3.0054%** | 6.148% | 0.8078 | 178/200 (89.0%) | 183/200 (91.5%) | 49 (24.5%) | 11.24 | 5.84 | 28.68 | 243.76 | **128,460 kB (125.4 MiB)** | 1,320 ms |
| **3. SweetIMELite 単体** (コンパクト辞書 29.55 MB, ZenzLite OFF) | 200 | **98/200 = 49.00%** | **7.3387%** | 10.782% | 0.5770 | 146/200 (73.0%) | 156/200 (78.0%) | 102 (51.0%) | 0.162 | 0.059 | 0.316 | 4.44 | **34,952 kB (34.1 MiB)** | 224 ms |
| **4. SweetIMELite + ZenzLite** (コンパクト辞書 29.55 MB + zenzlite.bin 6.43 MB) | 200 | **81/200 = 40.50%** | **9.0246%** | 12.990% | 0.5359 | 144/200 (72.0%) | 156/200 (78.0%) | 119 (59.5%) | 1.165 | 0.573 | 3.193 | 15.93 | **42,556 kB (41.6 MiB)** | 188 ms |
| **5. ベースライン: 本物 SweetIME フル辞書のみ** (86.55 MB, Zenz OFF) | 200 | **118/200 = 59.00%** | **5.3553%** | 8.830% | 0.6736 | 161/200 (80.5%) | 175/200 (87.5%) | 82 (41.0%) | 1.126 | 0.122 | 2.915 | 36.79 | **88,308 kB (86.2 MiB)** | 544 ms |

（レイテンシは 200 件の 1 回実行の実測。同一バイナリの再実行でも p50 等は数割ぶれうる。例: `full_none` の平均は 1.13〜1.45 ms、`compact_none` の平均は 0.16〜0.37 ms 程度で、傾向は変わらない。）

### 3.2 文脈あり / なしの内訳（100 件ずつ）

| 構成 | 文脈あり Acc@1 | 文脈あり MinCER | 文脈なし Acc@1 | 文脈なし MinCER |
|---|---:|---:|---:|---:|
| 1. SweetIME + sweet-zenz v1.2 small | 85/100 (85.0%) | 1.795% | 91/100 (91.0%) | 0.839% |
| 2. SweetIME + zenz v3.1 xsmall | 73/100 (73.0%) | 3.780% | 78/100 (78.0%) | 2.230% |
| 3. SweetIMELite 単体 | 51/100 (51.0%) | 8.565% | 47/100 (47.0%) | 6.112% |
| 4. SweetIMELite + ZenzLite | 42/100 (42.0%) | 9.097% | 39/100 (39.0%) | 8.952% |
| 5. フル辞書のみ（ベースライン） | 56/100 (56.0%) | 6.679% | 62/100 (62.0%) | 4.032% |

---

## 4. 主要な所見（すべて実測に基づく）

### 4.1 辞書圧縮（86.55 MB → 29.55 MB）の損失
- Acc@1: **59.0% → 49.0%**（−10.0 pt、118 → 98 件）。mean MinCER: **5.36% → 7.34%**（+1.98 pt）。
- 圧縮前後の変化: フル辞書で正解→コンパクト辞書で不正解が **20 件**、その逆（圧縮で正解に）は **0 件**。
- この 20 件は、zenz xsmall で 18 件、sweet-zenz v1.2 small で 20 件すべてが回復する（ZenzLite は 1 件のみ回復）。

### 4.2 ZenzLite は AJIMEE-Bench では逆効果（要改善）
- コンパクト辞書単体 **98 → 81 件（49.0% → 40.5%）**、mean MinCER **7.34% → 9.02%**。候補プールの Top-10 は 78.0% のままなので、**正解が候補にあるのに上位を誤った候補へ入れ替えている**のが原因。
- コンパクト辞書出力に対する変更: 81 件でトップ候補を変更、うち **改善 7 件 / 悪化 24 件 / 正誤同じ 50 件**。MinCER ベースでは改善 21 / 悪化 48。
- 前回ビルド時の手選定 30 サンプルでは 2 件改善・0 件悪化だったが、AJIMEE の Wikipedia 長文では悪化が上回る。文脈あり（42%）・なし（39%）とも低い。
- 文脈なしの 100 件でも悪化している（47% → 39%）ので、文脈取得の有無だけの問題ではない。`zenzlite.rs` の `choose()` の上書きマージン・スコア関数が、辞書ラティスの正しいトップ 1 を残さないケースが多い（ZenzLite には生成機能がなく、8〜20 件の候補から選び直すだけ）。

### 4.3 ニューラル再ランクの効果
- フル辞書ベースライン 59.0% から、xsmall +16.5 pt、sweet-zenz v1.2 small +29.0 pt。
- sweet-zenz v1.2 small（176/200、88.0%、MinCER 1.32%）は xsmall（151/200、75.5%、3.01%）より 25 件多く正解。両者の内訳: 両方正解 149、small のみ正解 27、xsmall のみ正解 2、両方不正解 22。
- レイテンシとメモリ（ホスト計測）は small が xsmall の約 2.7 倍（平均 30.0 ms vs 11.2 ms）、ピーク RSS も約 1.6 倍（205.9 MiB vs 125.4 MiB）。ホストの 4 コアでは全 200 件の推論が 6.0 秒（small）／2.2 秒（xsmall）。

### 4.4 **重要: sweet-zenz-v1.2-small の GGUF Q8_0 ピン留め版は SweetIME で正しく動かない（EOS メタデータの不一致）**

`get-zenz.sh` がピン留めしている `haruuuuu-1256/sweet-zenz-v1.2-small-gguf` の `ggml-model-Q8_0.gguf`（99.0 MB）をそのまま使うと、実測は **139/200 = 69.50%、mean MinCER 3.51%、平均 81.6 ms** に留まる（xsmall より悪い）。原因を特定した:

- この GGUF のメタデータは `tokenizer.ggml.bos_token_id = 1`、`tokenizer.ggml.eos_token_id = 2`、`padding_token_id = 1`。
- しかし語彙（`tokenizer.ggml.tokens`、6000 語）では id 0=`[UNK]`, 1=`[PAD]`, 2=`<s>`, 3=`</s>` であり、モデルが実際に文末に出すのは **id 3 (`</s>`)**（bf16 では eos=3 で「今日はいい天気ですね」のスコアが −0.031 nats、`</s>` の確率 ≈ 97%）。
- SweetIME の `Zenz::load`（`crates/zenz/src/lib.rs`）は GGUF の `eos_token_id` を `tokenizer.eos` にそのまま設定するため、**eos = 2 (`<s>`) になってしまう**。その結果:
  - 候補スコアの末尾に足す `log P(eos | 文)` が約 −22 nats ずれ、候補間の相対スコアも歪む（例: `次期皇帝…` が bf16 で −0.031 / GGUF で −22.160）。これがリランキングを劣化させ、69.5% に落としている。
  - 貪欲生成が `</s>` で止まらず、`</s>[PAD][PAD][PAD]…` と PAD を吐き続ける。
- **反証実験（量子化は無害）**: 同じ bf16 モデルを `sweet-zenz-pack --q8` で Q8 化した swz（98.93 MB、ボキャブラリ既定で eos=3）で測ると **176/200 = 88.00%、mean MinCER 1.3223%、平均 49.0 ms、ピーク RSS 195.5 MiB**。bf16/F32 版（88.00%、1.3169%）と精度は同等 → 量子化の劣化はごく僅かで、**主因は GGUF の eos メタデータ**。
- 参考: 公式 `zenz-v3.1` の safetensors ディレクトリ読込では `config.json` の `bos_token_id=1 / eos_token_id=2` は使われず、語彙の `<s>`/`</s>` から既定値 bos=2 / eos=3 が使われる（実測: `zenz-v3.1-xsmall.swz`・`zenz-v3.1-small.swz` とも bos=2 eos=3）。GGUF のメタデータも同じ規約（1/2）で書かれているため、GGUF 経路で読むと同様の罠に当たる。

**ユーザーへの含意**: 「sweet-zenz v1.2 small」を使うなら、
1. **bf16 safetensors → `sweet-zenz-pack`（F32 380.4 MB）**、または
2. **`sweet-zenz-pack --q8`（Q8 98.9 MB、eos=3）**、または
3. GGUF の `tokenizer.ggml.eos_token_id` を 3 に修正してから pack、あるいは SweetIME 側で GGUF の eos を `</s>` の ID に補正する
のが正しい。`get-zenz.sh` のピン留め GGUF をそのまま使うと、最高性能のモデルが **69.5%** に落ちる。Q8 版（98.9 MB、195.5 MiB、平均 49 ms）は F32 版と同じ 88.0% を出しつつメモリ・ロード時間は小さい。

### 4.5 メモリと速度のトレードオフ（ホスト x86_64 実測、参考）

| 構成 | モデル+辞書の合計サイズ | ピーク RSS | 平均レイテンシ | mean MinCER |
|---|---:|---:|---:|---:|
| 5. フル辞書のみ | 86.6 MB | 86.2 MiB | 1.13 ms | 5.36% |
| 3. コンパクト辞書のみ | 29.6 MB | 34.1 MiB | 0.16 ms | 7.34% |
| 4. コンパクト辞書 + ZenzLite | 36.0 MB | 41.6 MiB | 1.17 ms | 9.02% |
| 2. フル辞書 + zenz v3.1 xsmall | 189.1 MB | 125.4 MiB | 11.24 ms | 3.01% |
| 1. フル辞書 + sweet-zenz v1.2 small (bf16→F32) | 467.0 MB | 205.9 MiB | 30.02 ms | 1.32% |
| （診断）フル辞書 + sweet-zenz v1.2 small (bf16→Q8) | 185.5 MB | 195.5 MiB | 49.03 ms | 1.32% |
| （参考）フル辞書 + zenz v3.1 small (F32) | 467.0 MB | 205.8 MiB | 29.91 ms | 1.34% |

※ RSS は `VmHWM`（mmap した辞書・モデルの現に触れたページを含むプロセス全体のピーク）。ホストの glibc 等を含む値で、Android 実機の `dumpsys meminfo` とは異なります。

---

## 5. 診断・参考データ（本番表の外、すべて全 200 件実測）

| 構成 | N | Acc@1 | mean MinCER | MRR@10 | Top-5 | Top-10 | 平均 ms | ピーク RSS | 備考 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| （extra）SweetIME + sweet-zenz v1.2 small **GGUF Q8_0（get-zenz.sh ピン留め）** | 200 | 139/200 = 69.50% | 3.5131% | 0.7305 | 161 (80.5%) | 173 (86.5%) | 81.55 | 201,916 kB (197.2 MiB) | §4.4 の EOS 不一致。生成が PAD を吐く。ロード 503 ms |
| （diag）SweetIME + sweet-zenz v1.2 small **bf16→Q8（eos 正常）** | 200 | **176/200 = 88.00%** | **1.3223%** | 0.8955 | 185 (92.5%) | 188 (94.0%) | 49.03 | 200,204 kB (195.5 MiB) | 98.93 MB。ロード 1,573 ms |
| （extra）SweetIME + **zenz-v3.1-small**（公式, F32 swz 380.41 MB） | 200 | 174/200 = 87.00% | 1.3421% | 0.8864 | 183 (91.5%) | 187 (93.5%) | 29.91 | 210,728 kB (205.8 MiB) | ロード 6,240 ms。「small サイズ」の参考点 |
| （extra）SweetIME + zenz-v3.1-xsmall を safetensors ディレクトリ直読み | 200 | 151/200 = 75.50% | 3.0054% | 0.8078 | 178 (89.0%) | 183 (91.5%) | 9.50 | 147,772 kB (144.3 MiB) | swz 版とスコア完全一致。ロード 973 ms |
| （extra）SweetIME + sweet-zenz v1.2 small GGUF を直接読込 | 200 | 139/200 = 69.50% | 3.5131% | 0.7305 | 161 (80.5%) | 173 (86.5%) | 80.66 | 219,996 kB (214.8 MiB) | swz 経由とスコア完全一致 |

### `sweet-cli eval-ajimee` による相互検証（同じデータ・同じリポジトリの公式 CLI）
`<build-env>/src/sweet-ime-main/target/release/sweet-cli` で実行した結果:

| 条件 | `sweet-cli eval-ajimee` | 本ハーネス |
|---|---|---|
| フル辞書, Zenz なし | `all: Acc@1 118/200 (59.00%) mean MinCER 5.36%` | 118/200 (59.00%), 5.3553% — 一致 |
| フル辞書 + `zenz-v3.1-xsmall.swz` | `all: Acc@1 151/200 (75.50%) mean MinCER 3.01%`, Oracle@5 178, Oracle@10 183 | 151/200 (75.50%), 3.0054%, Top-5 178, Top-10 183 — 一致 |
| フル辞書 + `sweet-zenz-v1.2-small-bf16.swz` | `all: Acc@1 176/200 (88.00%) mean MinCER 1.32%`, Oracle@5 186, Oracle@10 189 | 176/200 (88.00%), 1.3169%, Top-5 186, Top-10 189 — 一致 |
| フル辞書 + `sweet-zenz-v1.2-small.swz`（GGUF Q8_0） | `all: Acc@1 139/200 (69.50%) mean MinCER 3.51%` | 139/200 (69.50%), 3.5131% — 一致 |
| フル辞書 + `zenz-v3.1-small.swz`（公式） | `all: Acc@1 174/200 (87.00%) mean MinCER 1.34%`, Oracle@5 183, Oracle@10 187 | 174/200 (87.00%), 1.3421%, Top-5 183, Top-10 187 — 一致 |
| コンパクト辞書, Zenz なし | `all: Acc@1 98/200 (49.00%) mean MinCER 7.34%` | 98/200 (49.00%), 7.3387% — 一致 |

- ZenzLite（構成 4）は `sweet-cli` に対応機能がないため、リポジトリの実装 (`sweet_android::zenzlite::ZenzLiteReranker`) をそのまま使う本ハーネスで計測。採点式（`cer()`・`reading()` を `crates/cli/src/ajimee.rs` から同一コピー）は Python の独立実装（Levenshtein DP）で 200 件すべて再計算し、一致を確認（`cer_mismatch = 0`）。
- 決定性: 同じ構成を別経路で 2 回計測（xsmall: safetensors 直読み vs swz / sweet-zenz: GGUF 直読み vs swz）して、ヒット数・MinCER が完全一致することを確認。

---

## 6. 方法・再現手順

### ハーネス
- 追加ファイル: `<build-env>/src/sweet-ime-main/crates/android/examples/ajimee_bench.rs`
- `crates/android/Cargo.toml` に `[dev-dependencies] serde / serde_json` を追加（examples で JSON を扱うため）。
- 使用コード: `sweet_engine::{Converter, Dictionary}`、`sweet_zenz::{Zenz, ZenzReranker}`、`sweet_android::zenzlite::{ZenzLite, ZenzLiteReranker}`。変換は `Converter::new(Dictionary::open(dict)?)` に必要なら `.with_reranker(Box::new(...))` を付け、`convert_best(&reading(&item.input), &[], &item.context_text)` を 1 回呼ぶだけ（`crates/cli/src/ajimee.rs` と同じ）。
- `reading()`（カタカナ→ひらがな、`char - 0x60`）、`cer()`（Unicode Levenshtein / 参照長）は `crates/cli/src/ajimee.rs` の実装をコピー。
- ウォームアップ 3 回（データセット読みと重複しないダミー読み）の後に 200 件を順に計測。`BENCH_WARMUP` で変更可能。
- 計測は 1 件ずつ `Instant::now()` → `convert_best` → `elapsed()`。モデル・辞書ロードは `load_ms` として別計測。ピーク RSS は終了前に `/proc/self/status` の `VmHWM`、終了時 `VmRSS`、ロード直後 `VmRSS` を取得。
- 辞書のみ構成の Top-K / MRR は `BENCH_LATTICE_TOPK=1` で `lattice_candidates(reading, context, 10)` から算出（トップ 1 のスコアは `convert_best` のまま）。先頭候補の不一致は 200 件中 0 件。
- ZenzLite の項目間適応: 200 件の読みは全て相異なる（重複 0）ため、適応マップのブーストは発火しない（ウォームアップの読みもデータセットと非重複）。

### ビルド
```sh
cd <build-env>/src/sweet-ime-main
. <build-env>/env.sh
export CARGO_BUILD_JOBS=4
cargo build --release -p sweet-android --example ajimee_bench
cargo build --release -p sweet-cli            # 相互検証用
cargo build --release -p sweet-zenz --bin sweet-zenz-pack   # モデルの .swz 変換用
```

### モデルの .swz 化（`get-zenz.sh` と同じ `sweet-zenz-pack`）
```sh
cd <build-env>/bench/models
PACK=<build-env>/src/sweet-ime-main/target/release/sweet-zenz-pack
$PACK zenz-v3.1-xsmall zenz-v3.1-xsmall.swz
$PACK sweet-zenz-v1.2-small-bf16 sweet-zenz-v1.2-small-bf16.swz
$PACK sweet-zenz-v1.2-small/ggml-model-Q8_0.gguf sweet-zenz-v1.2-small.swz
$PACK --q8 sweet-zenz-v1.2-small-bf16 sweet-zenz-v1.2-small-bf16-q8.swz
$PACK zenz-v3.1-small zenz-v3.1-small.swz
```

### 実行例
```sh
cd <build-env>/src/sweet-ime-main
BIN=target/release/examples/ajimee_bench
ITEMS=<build-env>/bench/evaluation_items.json
# 1. full dict + sweet-zenz v1.2 small (bf16->F32 swz)
BENCH_LABEL="..." BENCH_OUT_JSONL=... BENCH_OUT_SUMMARY=... \
  $BIN data/system.dict $ITEMS zenz:<build-env>/bench/models/sweet-zenz-v1.2-small-bf16.swz
# 2. full dict + xsmall swz
  $BIN data/system.dict $ITEMS zenz:<build-env>/bench/models/zenz-v3.1-xsmall.swz
# 3. compact dict only (Top-K はラティス 10-best)
BENCH_LATTICE_TOPK=1 $BIN data/system-aquos.dict $ITEMS none
# 4. compact dict + ZenzLite
  $BIN data/system-aquos.dict $ITEMS zenzlite:data/zenzlite.bin
# 5. full dict only (baseline)
BENCH_LATTICE_TOPK=1 $BIN data/system.dict $ITEMS none
# 相互検証
SWEET_ZENZ=/path/to/model.swz target/release/sweet-cli data/system.dict eval-ajimee $ITEMS
```

### 環境変数（ハーネス）
`BENCH_LABEL`, `BENCH_OUT_JSONL`, `BENCH_OUT_SUMMARY`, `BENCH_POSITIONS`（0 始まり位置のカンマ区切り）, `BENCH_LIMIT`, `BENCH_WARMUP`（既定 3）, `BENCH_LATTICE_TOPK`。

### 結果ファイル（`<build-env>/bench/results/`）
| ファイル | 内容 |
|---|---|
| `summary.csv` / `summary_all.json` | 本番 5 構成＋extra/diag の全サマリ（1 行 1 構成） |
| `full_none.json` / `.jsonl` | 構成 5（ベースライン、フル辞書のみ） |
| `compact_none.json` / `.jsonl` | 構成 3（SweetIMELite 単体） |
| `compact_zenzlite.json` / `.jsonl` | 構成 4（SweetIMELite + ZenzLite） |
| `swz_xsmall.json` / `.jsonl` | 構成 2（フル辞書 + zenz-v3.1-xsmall.swz） |
| `diag_sweetzenz_bf16.json` / `.jsonl` | 構成 1（フル辞書 + sweet-zenz-v1.2-small bf16→F32 swz） |
| `swz_sweetzenz.json` / `.jsonl` | extra: 同じモデルの GGUF Q8_0（get-zenz.sh ピン留め）swz |
| `diag_sweetzenz_bf16_q8.json` | diag: bf16→Q8 swz（eos 正常）※ jsonl なし |
| `swz_zenz_small_official.json` / `.jsonl` | extra: 公式 zenz-v3.1-small swz |
| `full_zenz_xsmall.json` / `.jsonl` | extra: xsmall safetensors ディレクトリ直読み |
| `full_sweetzenz_small.json` / `.jsonl` | extra: sweet-zenz GGUF 直読み |
| `probes/` | 事前の 10 件プローブ（速度見積り用、結果は破棄） |

`*.jsonl` は 1 行 1 件の生データ（`pos`, `index`, `context_text`, `input`, `expected_output`, `output`, `candidates_top10`, `candidates_returned`, `correct`, `min_cer`, `cer_first_ref`, `rank10`, `ms`）。

---

## 7. 限界・注意
1. **ホスト x86_64 計測**。レイテンシと RSS は実機 AQUOSケータイ3（Snapdragon 210, 1 GB RAM, Android 8.1）の値ではない。精度は同一 Rust 実装なので同じはずだが、実機検証は未実施。
2. レイテンシは 200 件の単発シーケンシャル計測で、再実行により ±数十 % 変動する（スコアは決定論的で不変）。p95 は末尾数件の重い項目（長文の生成を含む）に引きずられる。
3. 公開 AJIMEE-Bench リポジトリには `JWTD_v2/v1`（200 件）しか存在しない（上流 `contrib/context-stats/README.md` が参照する `JWTD_v2/v2` は非公開の別チェックアウト）。200 件全体を全構成で評価した。サブセット評価は不使用。
4. 評価は「1 入力 → 1 変換結果の top-1」と候補列のみ。ライブ変換の途中プレフィックス（`SWEET_TYPING`）やキー入力遅延は測っていない。
5. モデルの学習データに AJIMEE 由来の文が含まれる可能性は排除できない（上流 context-stats README も同様の注意を記載）。
6. `sweet-zenz-v1.2-small` bf16 の語彙・マージは `tokenizer.json` から復元したもので、GGUF の `tokenizer.ggml.tokens` / `merges` と完全一致を確認済み。スコアは `sweet-cli eval-ajimee` と完全一致した。
7. 本番表の構成 1 は「~380MB」の記載に合わせ、bf16 safetensors（180.9 MB）を `sweet-zenz-pack` の既定（F32）でパックした 380.4 MB の `.swz` で計測した。`get-zenz.sh` のピン留め GGUF Q8_0 はこれとは別ファイルで、EOS メタデータの不一致により 69.5% になる（§4.4）。同じ Q8 でも bf16 から `--q8` で作れば 88.0%（98.9 MB）。
