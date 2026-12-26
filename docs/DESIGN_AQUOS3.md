# Sweet IME AQUOS3（AQUOSケータイ3 向け fork）設計・検証レポート

対象端末: **AQUOSケータイ3**（Snapdragon 210 / MSM8909, 1GB RAM, 8GB ストレージ,
Android 8.1 Oreo / API 27, `armeabi-v7a` 32bit）

- ベース: https://github.com/frost-1256/sweet-ime `main`（2026-12-24 取得, workspace version 2.4.0）
- 最終更新: **2026-12-24（New ZenzLite v2 合流 ＋ 最終キー配分 ＋ APK ビルド ＋ パッケージ名変更 `com.dttjp.sweetimelite` / ラベル `SweetIME Lite` 再ビルド）**
- 成果物 APK: `build/aquos/out/SweetIME-AQUOS3-armv7a.apk`
  - **34,571,507 bytes（約 34.6 MB / 33.0 MiB）**、SHA-256
    `113df3e0c2bd8c578027d682d02bd6dfc9de94caf1ae87598b0b50463013fa1f`
  - 同一コピー: `downloads/SweetIME-AQUOS3-armv7a.apk`（SHA-256 同一）
  - ダウンロード用 ZIP: `downloads/SweetIME-AQUOS3-armv7a.zip`
    （**21,264,808 bytes**、deflate level 6、中身は `SweetIME-AQUOS3-armv7a.apk` 1 件、
    展開後の APK の SHA-256 は上記と同一）。SHA-256
    `9be0d6de2b1f9fe2726dffbd7a79dcb68bf53b0bb8ff276a441c13844d5f03d9`
  - 前回版（旧 PMI ZenzLite / 29.55MB 辞書 + 6.43MB 表）は 40,547,520 bytes。モデルを
    IQ4_XS 化（12.79MB）し辞書を POS 共クラスタ化（17.24MB）したことで、旧モデル＋旧辞書
    合計 35.98MB → **30.03MB（−5.95MB）**、APK 全体で **−5.98MB** になった。
- パッケージ: **`com.dttjp.sweetimelite`**（旧 `io.github.sweetime` から変更。上流 SweetIME と
  並存インストール可能）, versionName `2.4.0-aquos3`, versionCode `20400`,
  label **`SweetIME Lite`**（旧 `Sweet IME AQUOS3`）, minSdk **27**, targetSdk 36, native-code `armeabi-v7a`
- 署名: 独自キー `aquos3.keystore`（PKCS12, RSA 2048, リポジトリには含めない。Secrets で配布）、
  `CN=SweetIME AQUOS3 fork, O=AQUOS3, C=JP`, 証明書 SHA-256 `d241696d…0d5b`）。
  上流 APK とは署名が異なるため、上流版への上書きインストールはできない
  （パッケージ名が別なので上流版と並存は可能。新パッケージの設定・クリップボード履歴などは
  初回インストール時は初期状態から始まる）。
- 検証ログ: ビルド環境で取得（リポジトリには含めていません）
- ZenzLite v2 の研究開発レポート: [ZENZLITE_V2_REPORT.md](ZENZLITE_V2_REPORT.md)

---

## 1. APK 検証結果（実測）

```
$ ls -l out/SweetIME-AQUOS3-armv7a.apk downloads/SweetIME-AQUOS3-armv7a.{apk,zip}
-rw-r--r-- 1 1000 1000 34571507 Dec 24 14:48 out/SweetIME-AQUOS3-armv7a.apk
-rw-r--r-- 1 1000 1000 34571507 Dec 24 14:48 downloads/SweetIME-AQUOS3-armv7a.apk
-rw-r--r-- 1 1000 1000 21264808 Dec 24 14:48 downloads/SweetIME-AQUOS3-armv7a.zip

$ sha256sum ...
113df3e0c2bd8c578027d682d02bd6dfc9de94caf1ae87598b0b50463013fa1f  out/SweetIME-AQUOS3-armv7a.apk
113df3e0c2bd8c578027d682d02bd6dfc9de94caf1ae87598b0b50463013fa1f  downloads/SweetIME-AQUOS3-armv7a.apk
9be0d6de2b1f9fe2726dffbd7a79dcb68bf53b0bb8ff276a441c13844d5f03d9  downloads/SweetIME-AQUOS3-armv7a.zip

$ apksigner verify --verbose --print-certs ...
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): true
Number of signers: 1
Signer #1 certificate DN: CN=SweetIME AQUOS3 fork, O=AQUOS3, C=JP
Signer #1 certificate SHA-256 digest: d241696df21cb9281295c7357038fea137cdb5dc7766f716dedd12e702a20d5b

$ aapt2 dump badging ...
package: name='com.dttjp.sweetimelite' versionCode='20400' versionName='2.4.0-aquos3'
minSdkVersion:'27'
targetSdkVersion:'36'
application-label:'SweetIME Lite'
launchable-activity: name='io.github.sweetime.SettingsActivity'  label='' icon=''
provides-component:'ime'
native-code: 'armeabi-v7a'

# zip: testzip OK, 1 entry (method 8/deflate level 6), payload sha256 == APK sha256 above
```

（v1 署名は minSdk 27 のため apksigner が省略。Android 7.0 以降は v2 を検証するので
Android 8.1 では v2 署名のみで問題ない。）

APK 内エントリ（18 件、バックスラッシュを含むエントリは 0 件）:

| エントリ | 元サイズ | 圧縮後 | 方式 | 備考 |
|---|---:|---:|---|---|
| `assets/system.dict` | 17,242,768 | 17,242,768 | stored (-0 dict) | `d7000_k1024r.dict`。初回起動で filesDir にコピー後 mmap |
| `assets/zenzlite.swz` | 12,787,392 | 12,787,392 | stored (-0 swz) | `xsmall-iq4-wte4-p384.swz`（ZenzLite v2）。同じくコピー後 mmap |
| `lib/armeabi-v7a/libsweet_android.so` | 4,317,744 | 4,317,744 | stored | 無圧縮で mmap 向き |
| `classes.dex` | 286,176 | 135,657 | deflate | d8 `--min-api 27` |
| `assets/licenses/zenz.txt` | 1,203 | 729 | deflate | CC BY-SA 4.0（Miwa Keita）＋改変内容 |
| `assets/licenses/mozc.txt` | 1,272 | 729 | deflate | Mozc OSS 辞書（Apache-2.0）＋本 fork の変更内容 |
| `assets/licenses/sudachidict.txt` | 17,923 | 6,500 | deflate | 上流どおり |
| `assets/licenses/{gemoji,emoji-data}.txt` | — | — | deflate | 上流どおり |
| `res/…`, `resources.arsc`, `AndroidManifest.xml`, `META-INF/…` | — | — | — | aapt2 36.0.0 / apksigner |

- **旧 `assets/zenzlite.bin`（6,425,312 B, PMI 表）は APK から完全に削除**した
  （ソースの `data/zenzlite.bin` も削除し ビルド環境のアーカイブに保管）。
- バンドルした辞書・モデルの SHA-256 は ZenzLite v2 研究開発の成果物と一致:
  - `assets/system.dict` = `3155feed52073751f7a6767652ed395aab9e456f285c192cc0c287113259f4d0`（`d7000_k1024r.dict`, 509,260 語, POS 1,015 クラスタ, 連接行列 2.06 MB）
  - `assets/zenzlite.swz` = `8a808e3fa59f328238049b4305a53c51ec12f9df64ea307904622b618466ac0a`（`xsmall-iq4-wte4-p384.swz`, zenz-v3.1-xsmall 全行列 IQ4_XS + wte IQ4 + n_positions 384）
- ELF ヘッダ（`libsweet_android.so`）: `ELFCLASS32`（class=1）, little-endian, `e_machine=40 (ARM)`,
  `e_type=3 (ET_DYN)`。LOAD セグメント合計 filesz 4,316,004 B / memsz 4,316,885 B
  （R-X 0x2623fc / R-- 0x1a8890 / RW 0x110f0 + relro 0x1de8）。
  NDK r27c の clang/lld で `--target=armv7a-linux-androideabi27` リンク、release ビルド警告 0 件。
- エクスポートされた JNI（53 個）に、要求したすべてが含まれる:
  `aquosCreate / aquosFree / aquosConfigure / aquosSetComposing / aquosKey / aquosTick /
  aquosFlush / aquosJumpIndex / aquosPassThrough`, `zenzliteActive`, `zenzActive`,
  `releaseMemory`, `init` など。`classes.dex` にも `aquosSetComposing`, `aquosQuickActivate`,
  `half_katakana`, `full_alpha`, `あ漢`, `⇧`, `ZL2:`, `クイックメニュー` を確認。

### ホスト側テスト（実測）

- `cargo test -p sweet-android --lib` → **27 passed, 0 failed**（5.1s、host x86_64 debug）
  - `aquos::tests` **19 件**（新キー配分の仕様対応）:
    - 基本: `keta_multitap_cycles_and_variants`, `keta_timeout_starts_a_new_character`,
      `pager_two_touch_codes_and_variants`, `direct_mode_timeout_and_flush_return_preview_text`,
      `snapshot_is_fields_joined_by_unit_separator`, `layout_cycle_and_off_passes_keys`
    - 新仕様: `shift_toggle_uppercases_one_char_in_abc_and_resets`（Shift ON→1文字大文字→自動OFF、
      再押しOFF、ABC/ＡＢＣは常に大文字）, `half_width_katakana_multitap_and_voices`
      （`ｱｲｳ`・`ｶﾞ`・`ﾊﾞ`・`ﾊﾟ`・小文字 `ｧ`）, `half_width_katakana_pager_two_touch_and_voices`
      （ポベル2タッチ＋半角濁点/半濁点）, `full_width_alpha_shift_toggle_and_full_width_digits`
      （`ａｂｃ`→Shiftで`Ａ`、`１２３`、全角数字のポベル直入力）, `hiragana_direct_mode_outputs_hiragana_without_conversion`,
      `mode_menu_has_finalized_twelve_key_layout`（4×3・12キーのキー/ラベル/モード順とデフォルト
      あ漢、ステータスバッジ11種）, `left_soft_short_opens_menu_and_long_opens_quick_menu`
      （`left_soft_press(0..599)=Short / 600..=Long`、入力中は両方 Noop）, 
      `menu_twelve_key_jumps_dpad_grid_and_close`（1〜9,*,0 の直接ジャンプ、D-pad 4×3 移動、
      Center 決定、`#`/Clear/右ソフト/文字で閉じる）, `star_and_pound_are_text_input_while_menu_closed`
      （`*` 未入力 Noop、`#` 逆送り・句読点ヘルパー、モードを一切変えない）,
      `right_soft_is_emoji_when_idle_and_convert_while_composing`,
      `clear_short_deletes_one_and_long_clear_all_signal`,
      `camera_tv_call_endcall_pass_through`（CALL/ENDCALL/VOLUME/POWER/CAMERA/TV等11コード）,
      `twelve_key_jump_map_is_phone_order`（設定画面の12キージャンプ対応）
  - `tests::` 既存 **6 件**（辞書変換・ハードウェアキー・フリック・cloud・neural 確認）
  - `zenzlite::tests` **2 件**: `rejects_a_file_that_is_not_a_swz_model`,
    `zenzlite_v2_loads_and_converts_homophones_with_context`（実 `data/system-aquos.dict` +
    `data/zenzlite.swz` を読み、文脈つき同音異義語5題を全問正解・うち辞書単体から改善あり）
- armv7 リリースビルド: 警告 0・エラー 0（`cargo build --release -p sweet-android --target armv7-linux-androideabi`）
- `javac --release 17`（android-36）: コンパイル成功（deprecation 注記のみ）。
  android-27 の API 欠落スキャンは変更前と同一の 98 件（既存の upstream UI コード
  `Theme/SettingsActivity/ImeFont/SweetIme/…` の Build.VERSION ガード済み・定数インライン化
  済みの API 28+ シンボルのみ）で、**今回の変更で増えた API 28+ 参照は 0 件**。

### 統合サニティチェック（`sweet-android` の実コード経路 × AJIMEE-Bench 全200件）

アプリと同じ `sweet_android::zenzlite::load()`（`Zenz::load` → `ZenzReranker::new`）を
使う `ajimee_bench` リリースバイナリで、バンドル辞書 `data/system-aquos.dict` と
`data/zenzlite.swz` をそのまま評価（`zenzlite:data/zenzlite.swz`）:

| 指標 | 実測値 |
|---|---:|
| Acc@1 | **141 / 200 = 70.5%**（旧 ZenzLite 構成 40.5% から +30.0pt、辞書単体 49.0% から +21.5pt） |
| mean MinCER | **4.55%** |
| Top-5 / Top-10 | 162 (81.0%) / 166 (83.0%) |
| MRR@10 | 0.743 |
| 文脈あり / なし | 71/100 (71.0%) / 70/100 (70.0%) |
| レイテンシ（host x86_64） | 平均 13.6–15.9 ms / p50 8.9–10.2 ms / p95 39.8–45.8 ms |
| モデルロード | 15.1–26.9 ms |
| 辞書 / モデル | 17,242,768 B / 12,787,392 B（509,260 語） |
| VmHWM / 終了時 VmRSS | 50,732–51,176 kB (49.5–50.0 MiB) / 約 45,000 kB |

研究開発ハーネス（`zenzlite-v2/harness`, lean/std ビルド）では **Acc@1 141/200 (70.5%) /
MinCER 4.55% / VmHWM 48.9〜49.9 MiB**（200件・71構成の Pareto は
`docs/ZENZLITE_V2_REPORT.md` 参照）。

---

## 2. メモリ予算（< 50MB RSS 設計）

端末は 1GB RAM / 4×Cortex-A53。ネイティブ側は「mmap したファイルのページは触れた分だけ
RSS に載り、常駐ヒープにコピーしない」構成のまま。

| 項目 | サイズ / 常駐 | 方式 |
|---|---:|---|
| `libsweet_android.so` text+rodata | 約 2.5 MB | ファイル backed |
| `libsweet_android.so` data+bss | 約 1.8 MB | ファイル backed |
| `zenzlite.swz` mmap（ZenzLite v2） | ファイル 12.79 MB（ホットページは数 MB） | `memmap2::Mmap`（`Zenz::load`）。IQ4_XS ブロックを直接デコード |
| `system.dict` mmap | ファイル 17.24 MB（RSS は触れたページのみ） | FST / entries / strings / 連接行列（2.06 MB, 1015×1015 i16）を直接参照 |
| ネイティブヒープ（KV キャッシュ・トークナイザ・ラティス | ホスト実測で匿名 約 9.5 MB（ピーク 10.5 MB） | KV キャッシュは 6層×K/V×512×f32 ≒ 24.6 KB/トークン。`release_memory()` でプロンプトキャッシュとスクラッチを解放 |
| Rayon スレッド | **2 本上限** | `init()` で global pool を `num_threads(2)` に制限し、`crates/zenz/src/kernels/team.rs` のモデル専用ワーカープールも `target_os = "android"` では `available_parallelism().clamp(1, 2)` に制限（Snapdragon 210 の 4 コアを推論で埋めない） |
| Java / ART / Android フレームワーク | 15–25 MB 程度（端末・OS 依存） | `classes.dex` 286 KB。IME プロセスは 1 個 |
| **合計見込み（ホスト実測ベース）** | **約 45–52 MB** | ZenzLite v2 は 50MiB の境界ぎりぎり（下記注意） |

- 起動時ロード: 辞書 25 ms + モデル 15–113 ms（host x86_64）。モデルは mmap のみでヒープに
  コピーしない。解放タイミング: 画面非表示（`onWindowHidden`）・`onTrimMemory`・
  入力終了（`onFinishInput`）・`onDestroy` 周辺で `Native.releaseMemory()`（Reranker の
  `release_memory()` → プロンプトキャッシュ・最後の生成結果・スクラッチを解放。mmap の重みはそのまま）。
- ZenzLite v2 を OFF にすると（設定・クイックメニュー・F3）モデルをアンロードし、
  辞書のみ（約 30–40 MB 級）に戻る。

> 注意: 実機 AQUOSケータイ3 の `dumpsys meminfo`・実測レイテンシは本環境に端末がないため
> **未実施**。上記のメモリ・速度は host x86_64 の実測とファイルサイズからの見積り。
> ZenzLite v2 は 50MiB に対して余裕が 0.3〜1.1 MiB しかない（lean 48.9〜49.3 / std 49.3〜49.9 MiB）。
> 実機で dalvik 等のベースラインが上乗せされると 50MB を超える可能性があるため、
> 重い場合は ZenzLite を OFF にするか、Pareto 表の近傍点（例: `d6950_k1024r` +
> `xsmall-iq4v2-p384` 70.5% @49.5MiB lean、`d6850_k1024r` + `xsmall-iq4-wte4-p384`
> 69.0% @48.0MiB）へ差し替えられる。ARMv7 での IQ4_XS カーネル速度も未計測。

---

## 3. ZenzLite v2 の設計（New ZenzLite: 70.5% @ 30.03MB）

### 3.1 旧 ZenzLite（PMI 表）の廃止

初回 fork の「ZenzLite」は `system.ctx` から蒸留した 6.43 MB の表引きリランカー
（`crates/android/src/zenzlite.rs`, magic `SWZL0001`）だったが、AJIMEE-Bench では
コンパクト辞書単体 49.0% → **40.5% と逆行**した。原因は蒸留表のスコアがラティス上位1を守れない
設計にあり、`system.ctx` の強さ（+17pt）が表そのものよりエンジン側の投票型コスト補正に
由来するためと分析された。**この表 `zenzlite.bin` は削除し、APK からも外した。**

### 3.2 ZenzLite v2 = IQ4_XS 圧縮 zenz-v3.1-xsmall ＋ POS 共クラスタ辞書

構成は 2 ファイル（合計 30.03 MB）:

1. **モデル `assets/zenzlite.swz`（12,787,392 B）**
   `zenz-v3.1-xsmall`（GPT-2, n_layer=6, n_embd=512, vocab=6000, Miwa-Keita/zenz-v3.1-xsmall
   @`a728931c…`）を `sweet-zenz-pack --iq4-wte` + `SWEET_PACK_NPOS=384` で再パック:
   - 全重み行列（attn/MLP）＋ tied な token embedding / LM head（`wte`/`wte_t`）を
     GGML **IQ4_XS**（136 B / 256 重み、`KVALUES_IQ4NL` 16値 LUT、6bit サブブロックスケール）に量子化。
     `crates/zenz/src/kernels/quantized.rs` に量子化器
     `Iq4XsMatrix::from_f32_row_major / from_f32_rows`（d 候補 7 点 × サブブロック別スケール±1・符号探索の
     MSE 最小化、データ不要）と行デコード `dequantize_row / dequantize_row_add` を追加。
   - `SWZENZ02` で `wte` と `wte_t` の同一バイト列を 1 回だけ格納（3.26→1.63 MB）。
   - 位置埋め込み `wpe` を 1024→**384 行**に短縮（`pack_with_positions`、最長プロンプト約 263 トークン、
     位置は `n_positions-1` でクランプ）。−1.31 MB、精度変化なし。
   - 実行時は **`sweet_zenz::Zenz::load` → `ZenzReranker::new`**（full `zenz.swz` と同一の
     `sweet_engine::Reranker` 経路）。mmap 直読み、Rayon は 2 スレッド上限。
     モデル選択の優先順位は「ユーザーが入れた full `zenz.swz`（neural=on）＞ 同梱 `zenzlite.swz`
     （neural=on かつ zenzlite=on）＞ リランカーなし」。OFF/ON は `config.toml` の
     `zenzlite`（設定・クイックメニュー・F3 で変更、`Native.zenzliteActive` で有効状態を取得）。
2. **辞書 `assets/system.dict`（17,242,768 B）**
   上流フル辞書 86.55 MB から cost≤7000 の 509,260 語をそのまま残し、品詞（POS）の連接行列
   （2672×2672 i16 ＝ 14.28 MB）を k-means → 遷移頻度重み付き共クラスタリングで
   **1,015 クラスタ・2.06 MB** に削減して標準 `SWDICT01` として再出力（`zenzlite-v2/tools/cluster_pos.py`
   + `recluster`、エンジン無改変）。`unk_id` は「名詞,一般」クラスタに保全。

### 3.3 精度とリソース（AJIMEE-Bench 全200件・同一ハーネス実測）

| 構成 | 辞書 | モデル | Acc@1 | MinCER | Top-10 | VmHWM (host) |
|---|---:|---:|---:|---:|---:|---:|
| 旧: コンパクト辞書 単体 | 29.55 MB | — | 98 (49.0%) | 7.34% | 78.0% | 33.9 MiB |
| 旧: コンパクト辞書 + 旧 ZenzLite PMI | 29.55 MB | 6.43 MB | 81 (40.5%) | 9.02% | 78.0% | 41.6 MiB |
| **新: `d7000_k1024r` + `xsmall-iq4-wte4-p384`** | **17.24 MB** | **12.79 MB** | **141 (70.5%)** | **4.55%** | **83.0%** | **49.3–49.9 MiB** |
| （近傍）`d6950_k1024r` + 同モデル | 16.73 MB | 12.79 MB | 139 (69.5%) | 4.64% | 83.0% | 49.0 MiB |
| （近傍）`d6850_k1024r` + 同モデル | 15.77 MB | 12.79 MB | 138 (69.0%) | 4.76% | 82.0% | 48.0 MiB |
| （近傍）`d7000_k1024r` + `xsmall-iq4v2-p384` (wte Q8) | 17.24 MB | 14.42 MB | 143 (71.5%) | 4.23% | 84.0% | 50.2 MiB (lean) |
| 参考: フル辞書 + xsmall Q8 | 86.55 MB | 25.76 MB | 151 (75.5%) | 2.97% | 91.0% | 119.4 MiB |
| 参考: フル辞書 + sweet-zenz small IQ4 | 86.55 MB | 51.85 MB | 171 (85.5%) | 1.56% | 94.0% | 151.7 MiB |

- 公式 `sweet-cli eval-ajimee` でも一致を確認（141/200, 70.50%, MinCER 4.55%, Oracle@5 162, Oracle@10 166）。
- **正直な注意**: 重み学習・蒸留は AJIMEE 非使用だが、量子化方式・クラスタ数 K・cost 閾値
  などの選択は 200 件の結果を見て行った（構造つき探索、`zenzlite-v2/REPORT.md` §6）。
  xsmall 自体の事前学習データに AJIMEE 由来文が含まれる可能性は排除できない。
  速度・RSS は host x86_64 の値で、ARMv7 実機は未計測。

### 3.4 ライセンス / 表記

APK の `assets/licenses/` に以下を同梱:
- `zenz.txt`: zenz-v3.1-xsmall（Miwa Keita, **CC BY-SA 4.0**、
  https://huggingface.co/Miwa-Keita/zenz-v3.1-xsmall）の出典・改変内容（IQ4_XS 化、wte 共有、
  wpe 384 行、SWZENZ02 化）と同一ライセンスでの配布を明記。
- `mozc.txt`: Mozc OSS 辞書（google/mozc @`1527a4cd…`, Apache-2.0）と本 fork の変更
  （cost≤7000 の 509,260 語、POS 2,672→1,015 共クラスタ）を明記。
- `sudachidict.txt`: 上流どおり SudachiDict / UniDic / NEologd（Apache-2.0）。
- `gemoji.txt`, `emoji-data.txt`: 上流どおり。

---

## 4. AQUOSケータイ3 最終キー配分（#805 / #817 確定版）

**大原則: 12キー文字種メニューが閉じている間、`1 2 3 4 5 6 7 8 9 * 0 #` は 100% 文字入力。**
`*` や `#` を Shift・メニューに奪わない。

### 4.1 定常画面（未入力時 / 入力中・変換中）

| 物理キー | 未入力時（メニュー閉） | 入力中・変換中 |
|---|---|---|
| 左ソフト `KEYCODE_SOFT_LEFT` / `KEYCODE_MENU` | **短押し**: 12キー文字種メニューを開く/閉じる。**長押し（600ms）**: IME クイックメニュー | **無効（neutral）**（誤取消防止、純正準拠） |
| 右ソフト `KEYCODE_SOFT_RIGHT` | **絵文字・記号ピッカー**を開閉（EmojiPanel、記号タブあり） | **変換**（変換開始 / 次の候補。`KEY_SPACE` 相当） |
| 中央 `DPAD_CENTER` / `ENTER` | 決定・確定・改行（画面下グリッドの選択候補を確定、候補なしはエディタへ） | **確定**（選択候補 / pending を確定） |
| 上下左右 | 候補グリッド移動（候補あり時）。文字なしは OS/エンジンへ | 候補グリッド・文節移動（D-pad 左右＝候補、上下＝行/ページ、変換文節はエンジンへ） |
| 「文字」 `KEYCODE_SWITCH_CHARSET`(204) / `LANGUAGE_SWITCH`(205) / 登録 `aquos_lang_keycode` | **Shift トグル**（ON で `⇧` バッジ、abc / ａｂｃ の次の1文字が大文字→自動OFF。再押しで OFF） | 同左（いつでも有効。メニューが開いていれば閉じて Shift） |
| `1 2 3 4 5 6 7 8 9 0` | 文字入力（マルチタップ / 2タッチ） | 同左（pending があれば確定して次へ） |
| `*` | 濁点・半濁点・小文字（英字は大小文字）サイクル。pending なしは消費のみで何もしない | 同左 |
| `#` | **文字種ごとの句読点ループ**（`#` 連打で送り、末尾で先頭へ戻る）。あ漢/あいう/アイウ=`、` `。` `？` `！` `・` `　`、ｱｲｳ=`､` `｡` `?` `!` `･` ` `、abc/ABC/123/記号=`.` `,` `?` `!` `-` `_` ` `、ａｂｃ/ＡＢＣ/１２３=`．` `，` `？` `！` `－` `＿` `　`。ポケベル入力は半角系モード（ｱｲｳ/abc/ABC/123/記号）で同じ半角ループ、全角系モード（あ漢/あいう/アイウ/ａｂｃ/ＡＢＣ/１２３）では無効。**モードは一切変えない** | 同左 |
| クリア / Back `DEL` / `FORWARD_DEL` / `BACK` / `ESCAPE` | **短押し**: 1文字削除（pending→プレビュー→あ漢の読み→カーソル前の確定文字）。**長押し（650ms〜）**: **連続削除**（120ms ごとに1文字ずつ）。ただし設定「クリア長押しで全消去」を ON にすると従来どおり全消去（既定 OFF） | 短押し＝変換取消/1文字削除、長押し＝同左（連続削除 or 設定次第で全消去） |
| カメラ / TV / 通話 / 切断 / 音量 / 電源 / ヘッドセット / 音声アシスト | **OS パススルー（`return false`）** — IME は絶対に取らない | 同左 |

### 4.2 12キー文字種メニュー（4×3、物理キーパッドと同じ並び）

左ソフト短押しで開き、現在のモードの位置にハイライト。D-pad で 4×3 グリッド移動、中央で決定。
数字・`*`・`0` で直接ジャンプ、`#` / クリア / Back / 右ソフト / 左ソフト / 「文字」で閉じる。

| | 列1 | 列2 | 列3 |
|---|---|---|---|
| **行1** | `[1]` あいう（ひらがな直入力・変換なし） | `[2]` アイウ（全角カタカナ） | `[3]` ｱｲｳ（半角カタカナ・`ｶﾞ`/`ﾊﾟ` 対応） |
| **行2** | `[4]` **あ漢**（漢字変換・**既定**） | `[5]` abc（半角英小文字・Shift 対応） | `[6]` ａｂｃ（全角英小文字・Shift 対応） |
| **行3** | `[7]` 123（半角数字） | `[8]` １２３（全角数字） | `[9]` 記号（記号サイクル） |
| **行4** | `[*]` ABC（半角大文字・CapsLock 的） | `[0]` ＡＢＣ（全角大文字・CapsLock 的） | `[#]` 閉じる |

- 4×3 の並び・ラベル・遷移先は `aquos.rs` の `MODE_MENU` が唯一の定義で、
  Java 側 `AQUOS_MENU_LABELS` / `AQUOS_MENU_KEYS` と一致（ホストテストで検証）。
- モード ID: 0 あ漢 / 1 あいう / 2 アイウ / 3 ｱｲｳ / 4 abc / 5 ａｂｃ / 6 123 / 7 １２３ /
  8 記号 / 9 ABC / 10 ＡＢＣ（`InputMode::code()` = `Prefs.AQUOS_DEFAULT_MODE` = `Native.Aquos.modeCode`）。
- 半角カタカナの濁点・半濁点は 2 コードポイント（`ｶ`+U+FF9E、`ﾊ`+U+FF9F）で生成。
  `*` で ﾊ→ﾊﾞ→ﾊﾟ→ﾊ、ｱ→ｧ 等の小文字、ｳ→ｳﾞ→ｩ、ﾂ→ﾂﾞ→ｯ を巡回。
- 全角英数: `ａ..ｚ` / `Ａ..Ｚ` / `０..９`。Shift は abc / ａｂｃ の次1文字だけ大文字化して自動解除。
- abc / ABC の `1` キーは `.,@-_/:'"!?`（`．，＠－＿／：’”！？`）で、`.` `,` を先頭2つにしつつ
  URL・メール・パスで使う `@ _ / : ' "` を並べる。`0` は従来通り ` 0`（`　０`）。
- 記号モードは `1`〜`5` が半角記号（`1`=`.,!?-_'"`, `2`=`@/:;#&`, `3`=`()[]{}<>`,
  `4`=`+-*/=%^`, `5`=`~|\$¥`）、`6`〜`0` が全角記号（`6`=`。、．，・…`, `7`=`「」『』（）【】`,
  `8`=`？！：；／＼`, `9`=`＋－×÷＝ー〜`, `0`=`＠＃＄％＆＊＾＿｜￥`）。
- **ポケベル入力（S-Shoin 実測 10×10 マトリクス）**: 全角系モード（あ漢/あいう/アイウ/ａｂｃ/ＡＢＣ）
  では実測の全角マトリクスをそのまま使う（`21`→か, `16`→Ａ, `67`→？, `82`→（ …）。
  半角系モード（ｱｲｳ/abc/ABC/123/記号）では同じ位置から半角で出力する: ｱｲｳ はかなを半角カタカナへ
  （`21`→ｶ, `61`→ﾊ, `69`→ｰ, `04`→ﾞ で `21 04`→ｶﾞ, `05`→ﾟ で `61 05`→ﾊﾟ）、abc/ABC は全角英字を ASCII へ
  （abc は Shift を尊重して `16`→a/A、ABC は大文字、`67`→?, `60`→/, `76`→¥, `82`→(, `84`→), `87`→# 等）、
  記号は記号・句読点を ASCII へ、123 は半角数字。`80`（空セル）は従来通り何も出さない。
  ポケベルの `#` は上記の通り半角系モードだけで半角句読点ループになる。

### 4.3 IME クイックメニュー（左ソフト長押し ~600ms）

| # | 項目 | 動作 |
|---|---|---|
| 1 | 入力方式 | ケータイ → ポベル → 通常 を巡回（`Prefs.AQUOS_KEYPAD`、`aquosConfigure` 即時反映） |
| 2 | ZenzLite v2 | ON / OFF（`config.toml` の `zenzlite` を保存、`reloadOptions` でリランカーを即切替） |
| 3 | 候補の行数 | 2 → 3 → 4 行（既定 3、`Prefs.AQUOS_ROWS` 即時反映） |
| 4 | 設定を開く | `SettingsActivity` を起動 |

D-pad 上下＋中央、または `1`〜`4` で直接実行。Back / クリア / 右ソフト / 左ソフトで閉じる。
入力中は左ソフト長押しも無効（neutral）。

### 4.4 ステータスバーと候補 UI

- 画面下に **複数行候補グリッド**（3列 × 2/3/4 行、既定 3 行、`styleAquosCell` で選択ハイライト）。
- その上の **1行ステータスバー**: `モードバッジ（あ漢 / あ / ア / ｱ / abc / ａｂｃ / 123 / １２３ / 記 / ABC / ＡＢＣ）`
  `/ 入力方式（ケータイ・ポベル・通常）` `/ ZL2:ON|OFF` `/ ⇧` `/ 右端: 文字種メニュー・クイックメニュー・
  pending・キーコードログ`。
- 候補グリッド D-pad 左右＝前後候補、上下＝3列単位で行移動、中央＝確定。

### 4.5 設定画面（`SettingsActivity`：ボタン前提・12キージャンプ）

- かんたん設定（AQUOS）ページは `1 2 3 4 5 6 7 8 9 * 0 #` のバッジ付き 12 行。
  物理キーでその行へジャンプ＋即トグル（`Native.aquosJumpIndex`）。
  1 候補の表示行数（2/3/4） / 2 入力方式（ケータイ/ポベル/通常） / 3 **ZenzLite v2** ON/OFF /
  4 既定の文字種（あ漢〜ＡＢＣ 11種） / 5 候補の文字サイズ / 6 ライブ変換 / 7 予測変換 /
  8 学習 / 9 **クリア長押しで全消去**（既定 OFF＝連続削除） / * 文字キー確認ログ /
  0 そのほかのキーボード設定 / # このアプリについて。
- 文字キー（Shift）の機種独自キーコード登録: キーを押して `押したキー: KEYCODE_… (NNN)` を確認し、
  「文字キー（Shift）の割り当て」で登録（標準は SWITCH_CHARSET=204 / LANGUAGE_SWITCH=205）。
- メニュー（左ソフト/MENU）: かんたん設定 / ホーム / AQUOS設定をリセット。

---

## 5. 変更ファイル一覧（2026-12-24 合流分）

### Rust（`crates/`）

- `zenz/src/kernels/quantized.rs`: IQ4_XS 量子化器 `Iq4XsMatrix::from_f32_row_major / from_f32_rows`、
  行デコード `dequantize_row / dequantize_row_add` を追加（zenzlite-v2 から移植）。
  x86_64 専用の `*_cols_single` に `#[cfg(target_arch = "x86_64")]`。
- `zenz/src/model/weights.rs`: `pack_quantized(..., iq4_attn, iq4_mlp, n_positions, iq4_wte)`、
  `pack_iq4 / pack_iq4_mixed / pack_iq4_wte / pack_with_positions`、`EmbeddingTable::Iq4Xs`、
  `SWZENZ02` の wte/wte_t IQ4 共有、`wte` の `iq4_xs` ロード。
- `zenz/src/model.rs`: `EmbeddingTable::Iq4Xs` と前向き埋め込みデコード（位置は n_positions でクランプ）。
- `zenz/src/model/gguf.rs`: `EmbeddingTable::Iq4Xs` の match 追加。
- `zenz/src/lib.rs`: `Zenz::pack_iq4 / pack_iq4_mixed / pack_iq4_wte`。
- `zenz/src/bin/sweet-zenz-pack.rs`: `--iq4 / --iq4-mlp / --iq4-attn / --iq4-wte`、`SWEET_PACK_NPOS`。
- `zenz/src/kernels/math.rs`: armv7 で未使用になる `use super::*` に `#[allow(unused_imports)]`。
- `zenz/src/kernels/team.rs`: Android ビルド (`target_os = "android"`) のモデルワーカープールを
  `available_parallelism().clamp(1, 2)` の 2 スレッド上限に（Snapdragon 210 対策）。
- `android/src/zenzlite.rs`: **旧 PMI 表実装を全面的に置換**。`zenzlite::load(path)` が
  `Zenz::load` → `ZenzReranker::new` を返す薄いモジュール（`MODEL_FILE = "zenzlite.swz"`）。
  単体テスト 2 件（不正ファイル拒否・実辞書＋実モデルの文脈同音異義語 5 題）。
- `android/src/lib.rs`: `zenzlite_path()` / `wanted_zenzlite()` を `zenzlite.swz` に変更、
  `build()` で `zenzlite::load` を `with_reranker` に接続、`ActiveReranker::ZenzLite` 維持、
  `init()` の Rayon 2 スレッド上限は full Zenz / ZenzLite v2 共通と明記。
- `android/src/ffi.rs`: JNI `Java_io_github_sweetime_Native_aquosSetComposing` 追加、
  `aquosConfigure` / `aquosKey` のドキュメント更新。
- `android/src/aquos.rs`: **最終キー配分を全面実装**（11 モード、4×3 `MODE_MENU`、Shift トグル、
  `*`/`#` 文字入力固定、半角カナ濁点・半濁点・小文字、全角英数、左ソフト短/長、右ソフト絵文字/変換、
  クリア短/長（ClearAll シグナル）、レイアウト巡回、OS パススルー）。単体テスト 19 件。
- `android/examples/ajimee_bench.rs`, `zenzlite_eval.rs`: 新 `zenzlite::load`（v2）API に更新。

### Java（`android/app/src/io/github/sweetime/`）

- `SweetIme.java`: 左ソフト短/長（600ms タイマー）、クイックメニュー（入力方式 / ZenzLite v2 /
  候補行数 / 設定）、12キー文字種メニュー 4×3、右ソフト（絵文字・記号ピッカー / 変換）、
  Shift トグル＋`⇧` バッジ、`ZL2:ON|OFF`、クリア短押し1文字削除＋長押し連続削除（`clearStep` /
  `onClearRepeat`、設定 ON 時は全消去）、`aquosSetComposing` 同期、`aquosQuickOpen` 等のリセット、
  `onFinishInput` での `releaseMemory()` 追加。
- `Native.java`: `aquosSetComposing` 追加、`Aquos.shift` 追加、`modeCode` を 11 モードに更新。
- `Prefs.java`: 既定モード 0..10、`aquosModeLabel` 11 種、`AQUOS_CLEAR_LONG_ALL` 既定 false、
  `zenzlite` スイッチ説明を ZenzLite v2 に更新。
- `SettingsActivity.java`: 12キー行の ZenzLite v2 表記・既定文字種 11 種巡回・
  クリア長押し表記（OFF＝連続削除）、キーボード説明を新キー配分に全面更新、
  文字キー（Shift）割り当てカード、リセットの既定値修正。

### アセット・ビルド

- `data/system-aquos.dict`: `zenzlite-v2/dicts/d7000_k1024r.dict`（17,242,768 B）に差し替え
  （旧 29.55MB 版はビルド環境のアーカイブに保管）。
- `data/zenzlite.swz`: `zenzlite-v2/models/xsmall-iq4-wte4-p384.swz`（12,787,392 B）を同梱。
- `data/zenzlite.bin`（6,425,312 B）: 削除。
- `assets/licenses/zenz.txt`, `assets/licenses/mozc.txt`: 新規追加。
- `scripts/build-aquos.sh`: `assets/zenzlite.swz` 同梱、
  旧 `zenzlite.bin` と `zenzlite-context-notice.txt` のコピー削除、`-0 dict -0 swz` で両方無圧縮、
  `zenz.txt` / `mozc.txt` を同梱。

### パッケージ名変更とラベル（2026-12-24 追加分）

上流 SweetIME（`io.github.sweetime`）と並存インストールできるよう、applicationId と表示名だけを
変更（Java クラス・JNI シンボル・R クラスのパッケージは `io.github.sweetime` のまま維持し、
コンパイル済みコードとの整合を壊さない）。

- `android/app/AndroidManifest.xml`: `package="io.github.sweetime"` → `package="com.dttjp.sweetimelite"`。
  相対名だったコンポーネント（`.SettingsActivity` / `.ClipProvider` / `.UpdateSkipReceiver` /
  `.UpdateJob` / `.SweetIme`）はすべて明示的な完全修飾名 `io.github.sweetime.*` に変更
  （manifest の package 変更で相対名が `com.dttjp.sweetimelite.*` に化けてクラス不在になるのを防ぐ）。
  `ClipProvider` の `android:authorities` は上流と衝突しないよう `com.dttjp.sweetimelite.clips` に変更。
- `android/app/res/values/strings.xml`: `app_name` を `Sweet IME AQUOS3` → **`SweetIME Lite`**
  （アプリラベル・IME サービスラベル・IME ピッカー表示名に使用）。
- `android/app/src/io/github/sweetime/ClipProvider.java`: `AUTHORITY` を `com.dttjp.sweetimelite.clips` に。
- `android/app/src/io/github/sweetime/Updater.java`: アプリ内限定のカスタムアクション
  `ACTION_INSTALL_STATUS` / `EXTRA_INSTALL_TOKEN` を `com.dttjp.sweetimelite.*` にスコープ。
- `build-aquos.sh`: `aapt2 link` に `--custom-package io.github.sweetime` を追加。
  manifest package が `com.dttjp.sweetimelite` になっても `R.java` は `io.github.sweetime.R` に生成され、
  `package io.github.sweetime;` の各 Java ファイルからそのまま `R.*` を参照できる。
- 変更なし（検証で同一ハッシュを確認）: `libsweet_android.so`（`d9b015ea…3981`、JNI 53 エクスポート）、
  `assets/system.dict`（`3155feed…f4d0`）、`assets/zenzlite.swz`（`8a808e3f…ac0a`）。
- `dex` のクラスはすべて `io.github.sweetime.*`（R 含む、221 クラス）＋ d8 内部 1 件のみで、
  `com.dttjp.sweetimelite` パッケージのクラスは 0 件。文字列リテラルは
  `com.dttjp.sweetimelite.clips` / `com.dttjp.sweetimelite.INSTALL_STATUS` / `…INSTALL_TOKEN` に置換済み
  （旧 `io.github.sweetime.clips` は dex に存在しない）。
- **更新先（2026-12-24 更新）**: `Updater` は `android/app/res/values/strings.xml` の
  `sweetime_update_repo`（`DTT-JP/sweet-ime-lite`）が指す GitHub Releases を参照する。
  `release.yml` が添付する `SweetIME-Android.apk` と同じパッケージ・署名（`com.dttjp.sweetimelite`）なので、
  DTT-JP 側のリリースから更新できる。Public リポジトリ時のみ認証なしで更新確認できる。

---

## 6. インストール・確認手順

```
# 1) 端末を USB デバッグ有効にして接続（本ビルドは com.dttjp.sweetimelite なので
#    上流 io.github.sweetime と並存インストール可能。旧 fork 版 io.github.sweetime が
#    入っていてもアンインストール不要）
adb install -r downloads/SweetIME-AQUOS3-armv7a.apk
#    ZIP を端末にダウンロードした場合は、展開（またはファイル管理アプリで開く）して出てくる
#    SweetIME-AQUOS3-armv7a.apk をインストール

# 2) IME を有効化・選択（設定 → 言語と入力 → SweetIME Lite）

# 3) メモリ・ログ確認
adb shell dumpsys meminfo com.dttjp.sweetimelite
adb logcat -s SweetIME
#   初回起動時に filesDir へ system.dict（17.2MB）と zenzlite.swz（12.8MB）がコピーされる
adb shell ls -l /data/data/com.dttjp.sweetimelite/files/

# 4) 物理キーでの確認例（メモアプリ等の入力欄で）
#    - 未入力: 左ソフト短押し → 4×3 文字種メニュー（1 あいう / 2 アイウ / 3 ｱｲｳ / 4 あ漢 /
#      5 abc / 6 ａｂｃ / 7 123 / 8 １２３ / 9 記号 / * ABC / 0 ＡＢＣ / # 閉じる）
#    - 未入力: 左ソフト長押し（0.6秒）→ クイックメニュー（入力方式 / ZenzLite v2 / 候補行数 / 設定）
#    - 未入力: 右ソフト → 絵文字・記号ピッカー（もう一度で閉じる）
#    - 「文字」キー → ステータスバーの ⇧ が点灯 → abc で 2 → A → 次の 2 → b（Shift 自動OFF）
#    - あ漢: 1×3 → う、* → ゔ/ぅ/う、# → 逆送り、2 → か、「紙を」の後で かみ → 紙 が上位
#    - 右ソフト（入力中）→ 変換 / 次の候補、中央 → 確定、左ソフト（入力中）→ 何も起きない
#    - クリア短押し → 1文字削除、クリア長押し → 連続削除（設定で全消去にも変更可）
#    - カメラ・TV・通話・切断キー → IME が取らず OS に渡る
#    - 設定画面: 1〜9・*・0・# で該当行へジャンプ
```

---

## 7. 未検証・制約（正直な記載）

1. **実機 AQUOSケータイ3 での検証は未実施**（本環境に実機・エミュレータなし）。
   `dumpsys meminfo`、実機での体感速度、SHARP 独自の「文字」キーコード、ソフトキーの挙動は
   端末で要確認（設定の「文字キー確認ログ」でキーコードを確認・登録可能）。
2. **メモリは 50MB 境界ぎりぎり**: host x86_64 の VmHWM は lean 48.9〜49.3 MiB / std 49.3〜49.9 MiB
   （統合 `ajimee_bench` で 49.5 MiB）。Android の dalvik/フレームワーク分が乗ると 50MB を超える
   可能性がある。ZenzLite OFF または近傍の軽量構成（§3.3 表）へ差し替え可能。
3. **速度は host x86_64 の値**（平均 15.9 ms/変換, p95 45.8 ms）。ARMv7 の IQ4_XS カーネルは
   NEON/dotprod 非対応の generic 経路になり得るため、実機では大幅に遅い可能性がある。
4. **精度の選択バイアス**: 量子化・クラスタ数・cost 閾値の選択は AJIMEE-Bench 200 件の
   結果を見て行った（学習・蒸留は AJIMEE 非使用）。別の非公開データでの追試が望ましい。
5. 旧 ZenzLite PMI 表の蒸留スクリプト（`contrib/aquos/zenzlite-distill.rs`）と旧
   `contrib/aquos/dictcompact.rs` は参考として残っているが、現在のビルド経路では使わない。

---

## 8. 再現手順

```sh
# このリポジトリのルートで（ANDROID_HOME / ANDROID_NDK_HOME / JAVA_HOME を設定済みにする）
bash scripts/fetch-assets.sh

# ホストテスト（27件）
cargo test -p sweet-android --lib

# 署名付き APK ビルド（armv7-linux-androideabi / API 27 → build/aquos/out/SweetIME-AQUOS3-armv7a.apk）
bash scripts/build-aquos.sh

# 統合サニティチェック（アプリ実コード経路 × AJIMEE 200件。評価データは azooKey/AJIMEE-Bench から）
cargo build --release -p sweet-android --example ajimee_bench
./target/release/examples/ajimee_bench data/system-aquos.dict \
    evaluation_items.json zenzlite:data/zenzlite.swz
```

- 新しい辞書・モデルの再生成手順は [ZENZLITE_V2_REPORT.md](ZENZLITE_V2_REPORT.md) §8 参照
  （`tools/cluster_pos.py` → `recluster` → `sweet-zenz-pack --iq4-wte` + `SWEET_PACK_NPOS=384`）。

---

## 9. 2026-12-24 (2) 追加修正: 実機 OS ソフトキー・決定キー・単一ケータイ設定・画面回転

- **実機 AQUOSケータイ3 の OS ソフトキー API**: `SoftkeyBar.java` を新規追加。
  `com.nextfp.android.util.NfpSoftkeyGuide`（無ければ SharpSoftkeyGuide / SoftkeyGuide /
  KCfpSoftkeyGuide）をリフレクションで取得し、`SettingsActivity` ウィンドウと
  `SweetIme` ウィンドウの両方で、OS 画面下の 3 スロット（左=F1 メール / 中=決定 / 右=F2 インターネット）
  にラベルを設定（設定: 戻る/選択/閉じる、IME: 文字種/確定/記号・空/確定/変換・閉じる/決定/閉じる）。
  ネイティブ対応時はアプリ内の偽ソフトキーバーを非表示。診断文字列を
  `[#] このアプリについて・診断` と logcat `SweetIME` に出力。
  実機のプロプライエタリなクラスの実在・挙動は未検証（診断表示で確認可能）。
- **決定キー修正**:
  - SettingsActivity: 行を `focusableInTouchMode(true)` にし、`focusIndex` を自前管理。
    `dispatchKeyEvent` で決定/ENTER/NUMPAD_ENTER・左右ソフト・BACK・数字を横取りし
    ACTION_DOWN(repeat=0) 処理 + ACTION_UP 消費（二重発火なし）。タッチモードでも
    フォーカスが効かず「決定できない/何も動かない」状態を解消。
  - SweetIme: `handleCenterKey()` を追加。pending 確定 → 候補/読み確定 →
    直接モードプレビュー確定 → 候補選択 → アイドル時 `performEditorAction` /
    `sendDownUpKeyEvents(ENTER)`（無音で握り潰さない）。
- **実測キーコード表 (#1061)**: `AquosKeys.java` + `aquos.rs`。
  左ソフト メール=F1(131) / 右ソフト インターネット=F2(132) / 文字(Shift)=F3(133) /
  カメラ・テレビ=F4(134)→OSパススルー / 外画面点灯=F9(139)→OSパススルー /
  通話=CALL(5)→OSパススルー / 戻る・クリア=BACK(4) / 決定=DPAD_CENTER(23) /
  0〜9=KEYCODE_0(7)〜KEYCODE_9(16) / *=17 / #=18。
  旧 SH-06G の F2=カメラ・F4=ブラウザや F4=設定ショートカットは削除。
  `SWITCH_CHARSET=95`, `LANGUAGE_SWITCH=204`（従来の 204/205 表記を修正）。
- **単一「ケータイ設定」画面**: 旧 HOME / AI モデルダウンローダー / テーマ / 変換 /
  学習 / レポート等を削除し、12 キー（1〜9・*・0・#）のメニューに集約:
  1 入力方式（ケータイ/ポケベル/通常）、2 ZenzLite v2、3 候補の行数、
  4 学習機能、5 クリア長押し、6 文字キー（Shift）割当＋キーコード確認、
  7 試し打ち、8 キーボード管理・有効化、9 キーボードを切り替え、
  * ユーザー辞書、0 アップデート確認、# このアプリについて・診断。
  白背景 #FFFFFF / ヘッダー #1F2937 / 1px 区切り #D6DBE0 / 42dp 行 /
  選択バー #1565C0・白文字。
- **画面回転**: Manifest `SettingsActivity` に `configChanges` 追加（向き固定なし）。
  `onConfigurationChanged` でシステムバー再適用・SoftkeyBar 再取得・フォーカス/ラベル更新。
  SweetIme は横向きで候補行を最大 2 行、行高 22〜24dp に縮小、オーバーレイ高 200dp。
  `onEvaluateFullscreenMode()` は `aquosUi()` で常に false のまま。
- 検証: `cargo test -p sweet-android --lib` 44 passed、`tools/aquos_keys_test.sh` 141 checks、
  `tools/java_parser_test.sh` 88 checks、`tools/verify_jni.py` 56/56、API27 ガード 0。
  新 APK: 34,559,219 bytes / SHA-256 `00c0d0ff9aa5459a14ea1014a67cf921ee4492094c5f7c0f76cae04836cd27c2`、
  ZIP: 21,261,924 bytes / `1dd4a24e8cf3e8edc222ab0720ee1d3b7eadec5bf97065bd699d9afafef527e5`。
  詳細はビルド環境の検証ログ末尾。

---

## 10. 2026-12-25 実機検証: SG805SH/NP805SH の OS ソフトキー（純正丸 @SK_AUTO_SELECT と中央ラベル規則）

実機 SHARP SG805SH/NP805SH（コード名 Jorge、Android 8.1 / SDK 27）で
`com.nextfp.android.util.NfpSoftkeyGuide` の実体を確認し、SoftkeyBar を作り直した。

- **Manifest**: `<uses-library android:name="com.nextfp.android.util" android:required="false" />`
  を `<application>` の内側に追加（`<manifest>` 直下だと aapt2 が失敗する）。
- **Reflection**: `/system/framework/com.nextfp.android.util.jar` は `classes.dex` のみで
  `.class` が無いため javac の classpath には使えず、リフレクションが正攻法。
- **定数**: インデックスは `NfpSoftkeyGuide` 自身に定義 —
  `INDEX_CSK = 0`（中央）、`INDEX_SK1 = 1`（左）、`INDEX_SK2 = 2`（右）、
  `INDEX_SK3 = 3`、`INDEX_SK4 = 4`、`FLAG_KEEP_STATE = 1`。
  定数クラスは `com.nextfp.android.app.NfpConstants`（`...util.NfpConstants` は誤り）。
  3 ボタン判定は `PackageManager.hasSystemFeature("com.nextfp.android.util.nfpsoftkeyguide.3button")`。
- **純正丸（中央）**: CSK のテキストを `"@SK_AUTO_SELECT"` にすると SystemUI が純正の丸アイコンを描く。
  **`""` を渡すとバー全体が透明化、`null` は中央が黒い空白になる（実機検証済み）**。
  だから中央は絶対に空文字・null にせず、純正にしたいときは必ず `"@SK_AUTO_SELECT"` を渡す。
  `State.unsetOperation(CSK)` はクライアント側の状態を戻すだけで表示は戻らないので使わない。
- **反映順序**: `translucent(false)`（不透明）→ 全スロット `setText` → `setEnabled` → `show()` → `invalidate()`。
  半透明にする場合も `translucent(true)` を先に呼んでから `setText`、最後に `show()`/`invalidate()`。
- **無効スロット**: 空ラベルにせず非空テキスト＋`setEnabled(idx, false)`（グレー表示）。
- **中央ボタンの規則（ユーザー指定）**:
  **上下左右キーで選択が動くときは純正丸（`@SK_AUTO_SELECT`）、そうでないときは文字表示。**
  - 純正丸: `SettingsActivity` の 12 キーメニューと全サブ画面リスト（D-pad ↑/↓）、
    `SweetIme` の候補グリッド（2 件以上・pending なし）、絵文字パネル、文字種メニュー、
    クイックメニュー、クリップボード一覧。
  - 文字表示: 入力中・変換中・pending 中・直接入力プレビュー中（確定）、
    候補 1 件（確定）、アイドル入力欄（改行 / 検索 / 送信 / 完了 / 移動 / 次へ / 前へ / 決定 を
    `EditorInfo` の Enter アクションから決定）、設定の EditText 編集中（改行 / 決定など）、
    選択行の無い画面（決定・無効）。
- **フォールバック**: NextFP 以外の端末では `@SK_AUTO_SELECT` を解釈しないため、中央は文字「決定」に落とす。
  `SoftkeyBar` が未対応ならアプリ内の 1 行フォールバックバーを表示する。
- **診断**: `SoftkeyBar.diagnostic()` が `3button=yes/no`・スロット・メソッド・現在モード
  （`native-csk` / `text-csk`）を返す。設定の「このアプリについて・診断」と logcat `SweetIME` に出る。
