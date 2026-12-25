# SweetIME Lite — Sweet IME AQUOSケータイ3 fork

[![Release](https://img.shields.io/github/v/release/DTT-JP/sweet-ime-lite?include_prereleases&display_name=release)](https://github.com/DTT-JP/sweet-ime-lite/releases)
[![Issues](https://img.shields.io/github/issues/DTT-JP/sweet-ime-lite)](https://github.com/DTT-JP/sweet-ime-lite/issues)

AQUOSケータイ3（Snapdragon 210 / 1GB RAM / Android 8.1 Oreo・API 27 / `armeabi-v7a`）で
軽快に使えるよう調整した、オフライン日本語入力（IME）[Sweet IME](https://github.com/frost-1256/sweet-ime) の fork です。

- パッケージ: **`com.dttjp.sweetimelite`**（上流 Sweet IME `io.github.sweetime` と並存インストール可能）
- 表示名: **SweetIME Lite**
- versionName `3.0.2-sw2.4.0` / versionCode `30002` / minSdk **27** / targetSdk **36** / native-code `armeabi-v7a`
- ベース: `frost-1256/sweet-ime` `main`（上流 2.4.0、2026-12-24 取得）
- バージョン体系: `v<Lite>-sw<上流>`（例: `v3.0.2-sw2.4.0`）。詳しくは [`docs/VERSIONING.md`](docs/VERSIONING.md)
- ライセンス: MIT（[`LICENSE`](LICENSE) を保持。同梱データのライセンスは [`assets/licenses/`](assets/licenses/)）

> 上流の Windows / Linux（fcitx5・IBus）/ macOS 向けコードもリポジトリに含まれますが、
> この fork の CI・サポート対象は **Android（AQUOSケータイ3）のみ** です。

---

## バージョンと変更履歴

| バージョン | versionCode | 内容 |
|---|---:|---|
| **`v3.0.2-sw2.4.0`** | 30002 | 現行: ライブ変換タイムアウト改善＋ZL 発火診断、ケータイ向け前方一致予測（最大 12 件）、バージョン規約整理 |
| `v3.0.0-aquos3` | 30000 | v3 アセット: SWDICT02 辞書（SWDICT01 互換）＋「辞書・モデル切替」 |
| `v2.4.0-aquos3` | 20400 | 上流 v2.4.0 ベースの AQUOSケータイ3 初版 |

### v3.0.2-sw2.4.0 の変更

- **fix(zenzlite)**: ライブ変換の Enter 待ちを 900 ms 基準・直前 `refine()` 実測の 1.5 倍（[500, 1500] ms にクランプ）へ。
  テキストが変わらない場合も `apply_live` がスナップショットを返すようにし、「ZL稼働」バッジを正直に点灯。
  `ZlDiagnostics` が `last_ms` / `done` / `changed` / `unchanged` / `cancel` / `timeout` / `low_load_skip` を数え、
  tag `SweetIME` のログ（最初の 3 件と以降 16 件ごと）と「ケータイ設定 → [#] このアプリについて・診断」に表示。
  `auto_low_load` でライブ変換を飛ばした回も `Native.liveLowLoadBlocked` で診断に出す。
- **feat(predict)**: AQUOS の入力中候補を最大 12 件の前方一致予測に拡張（**学習履歴 ＞ ユーザー辞書 ＞ システム辞書**、重複除去）。
  パスワード欄・プライベートモードでは予測を一切出さず、学習履歴やユーザー辞書を漏らさない。
  完了キャッシュも 12 件対応にし、デスクトップの 5 件とスキャンを共有。
- **docs(versioning)**: [`docs/VERSIONING.md`](docs/VERSIONING.md) を追加（`v<Lite>-sw<上流>` 規約、SWDICT02/SWDICT01 互換、上流 v2.4.0 の採用／見送り一覧）。
- **chore(release)**: バージョンを `3.0.2-sw2.4.0`（versionCode `30002`）へ。`release.yml` は `v3.0.2-sw2.4.0` と `-sw` の自動採番に対応。

---

## 特長・この fork の変更点

- **12キー物理キーパッドに最適化** — 端末で実測したキーコード表（下記）にもとづくキー配分。
  `1 2 3 4 5 6 7 8 9 * 0 #` は文字種メニューが閉じている間 100% 文字入力（`*`・`#` をメニューに奪わせない）。
- **画面下の OS ソフトキー／中央決定キーに対応** — `SoftkeyBar.java` が AQUOS の OS ソフトキーバー
  （左=メール / 中=決定 / 右=インターネット）にラベルを反映。設定画面も 12 キーで行ジャンプ。
- **軽量オンデバイス AI「ZenzLite v2」同梱（v3）** — 14.18 MB の SWDICT02 POS 共クラスタ辞書（`sw02_d7000_k1024r`）
  ＋ 12.39 MB の IQ4_XS 量子化モデル（`v3_xsmall-iq4wte-p192`、n_positions 192）。辞書＋モデルで 26.57 MB、
  AJIMEE-Bench **71.0%**（v2 比 −11.5% のサイズで +0.5 pt）。
- **「辞書・モデル切替」** — ケータイ設定の [2] から、辞書（標準 d7000 / 軽量 d5500 / 超軽量 d4750）と
  モデル（なし / 標準 xsmall p192 / 最適化 xsmall p192 (w3_apf, 72.0%) / 混合精度 xsmall p192 (q8wte, 72.5%) / 高精度 sweetzenz p384）を実行中に切り替えられます。
  未取得のものは Hugging Face から SHA-256 検証つきで取得（辞書は `DTT-JP/sweet-ime-lite-assets`、モデルは専用モデルリポジトリ `DTT-JP/zenzlite-v3-xsmall-iq4xs`・`DTT-JP/zenzlite-v3-xsmall-q8wte`・`DTT-JP/zenzlite-v3-sweetzenz-small-iq4xs`）、端末のファイルを読み込むことも可能。
- **4×3 文字種メニュー**（11 モード）、**クイックメニュー**（左ソフト長押し）、
  **絵文字・記号ピッカー**（右ソフト）、**可変幅折り返しの候補グリッド**、**選択候補の仮表示**、画面回転対応。
- **APK 約 31 MB**（旧構成 34.6 MB から削減、高精度モデル 49.4 MB は APK に同梱せず任意ダウンロード）。

## 対応端末（実測前提）

| 項目 | 内容 |
|---|---|
| 端末 | AQUOSケータイ3（805SH / 806SH） |
| OS | Android 8.1 Oreo（API 27） |
| SoC / RAM | Snapdragon 210（MSM8909, 4×Cortex-A53）/ 1 GB |
| ストレージ / 画面 | 8 GB / 540×960 |
| ABI | `armeabi-v7a`（32bit） |

## 実測キーコード表（AQUOSケータイ3）

端末で実測した物理キーの `KeyEvent`（`android/app/src/io/github/sweetime/AquosKeys.java`）。

| 物理キー | KeyEvent | keyCode | IME での扱い |
|---|---|---:|---|
| メール（左ソフト） | `KEYCODE_F1` | 131 | 左ソフト（`SOFT_LEFT`=1 / `MENU`=82 もフォールバック） |
| インターネット（右ソフト） | `KEYCODE_F2` | 132 | 右ソフト（`SOFT_RIGHT`=2 もフォールバック） |
| 文字（Shift） | `KEYCODE_F3` | 133 | Shift（`SWITCH_CHARSET`=95 / `LANGUAGE_SWITCH`=204、機種独自コードは設定で登録可） |
| カメラ／テレビ | `KEYCODE_F4` | 134 | **OS パススルー** |
| 外画面点灯 | `KEYCODE_F9` | 139 | **OS パススルー** |
| 電話をかける | `KEYCODE_CALL` | 5 | **OS パススルー** |
| 決定 | `KEYCODE_DPAD_CENTER` | 23 | 決定・確定（`ENTER`=66 / `NUMPAD_ENTER`=160 も可） |
| 戻る／クリア | `KEYCODE_BACK` | 4 | 削除・戻る（`DEL`=67 / `FORWARD_DEL`=112 / `ESCAPE`=111 も可） |
| 上下左右 | D-pad | 19–22 | 候補グリッド移動（候補なしは OS へ） |
| `0`〜`9` | `KEYCODE_0`〜`9` | 7–16 | 文字入力（メニュー表示中はジャンプ） |
| `*` | `KEYCODE_STAR` | 17 | 文字入力：濁点・半濁点・小文字サイクル（pending なしは無動作） |
| `#` | `KEYCODE_POUND` | 18 | 文字入力：逆送り／句読点ヘルパー（モードは変えない） |

### 主な操作

| キー | 未入力時（メニュー閉） | 入力中・変換中 |
|---|---|---|
| 左ソフト **短押し** | 12キー文字種メニュー（4×3：`1` あいう / `2` アイウ / `3` ｱｲｳ / `4` **あ漢** / `5` abc / `6` ａｂｃ / `7` 123 / `8` １２３ / `9` 記号 / `*` ABC / `0` ＡＢＣ / `#` 閉じる） | 無効（誤取消防止） |
| 左ソフト **長押し**（約 0.6 秒） | クイックメニュー（入力方式 / ZenzLite v2 ON・OFF / 候補の行数 / 設定を開く） | 無効 |
| 右ソフト | 絵文字・記号ピッカーを開閉 | 変換（次の候補） |
| 中央（決定） | 候補の確定・改行 | 確定 |
| 文字（Shift） | Shift トグル（`⇧` 表示。abc / ａｂｃ の次の 1 文字だけ大文字→自動 OFF） | 同左 |
| `*` | 濁点・半濁点・小文字サイクル（`ﾊ`→`ﾊﾞ`→`ﾊﾟ`、全角英数は大小文字） | 同左 |
| `#` | 逆送り／句読点ヘルパー（`。`・`、`・空白 など） | 同左 |
| クリア／Back 短押し | 1 文字削除 | 変換取消・1 文字削除 |
| クリア／Back 長押し | 連続削除（120 ms ごと。設定「クリア長押しで全消去」ON なら全消去） | 同左 |
| カメラ・TV・通話・切断・音量・電源 etc. | **OS パススルー**（IME は取らない） | 同左 |

## 変換精度とメモリ（AJIMEE-Bench 実測）

AJIMEE-Bench（`JWTD_v2/v1/evaluation_items.json`、200 件）で実測した値です（[`docs/AJIMEE_RESULTS.md`](docs/AJIMEE_RESULTS.md)、
[`docs/ZENZLITE_V2_REPORT.md`](docs/ZENZLITE_V2_REPORT.md)）。**計測は host x86_64**（4 vCPU / 3.84 GiB）。
AQUOSケータイ3 実機でのレイテンシ・RSS は未計測です。

| 構成 | 辞書 | モデル | Acc@1 | mean MinCER | Top-10 | ピーク RSS (VmHWM) |
|---|---:|---:|---:|---:|---:|---:|
| フル辞書 単体 | 86.55 MB | — | 118/200 (59.0%) | 5.36% | 87.5% | 85.9 MiB |
| フル辞書 + zenz-v3.1-xsmall (F32) | 86.55 MB | 102.51 MB | 151/200 (75.5%) | 3.01% | 91.5% | 125.1 MiB |
| フル辞書 + sweet-zenz v1.2 small (Q8) | 86.55 MB | 98.93 MB | 176/200 (88.0%) | 1.32% | 94.5% | 195.5 MiB |
| コンパクト辞書 単体（旧 29.55 MB） | 29.55 MB | — | 98/200 (49.0%) | 7.34% | 78.0% | 33.9 MiB |
| コンパクト辞書 + 旧 ZenzLite（PMI 表・廃止） | 29.55 MB | 6.43 MB | 81/200 (40.5%) | 9.02% | 78.0% | 41.6 MiB |
| **ZenzLite v2（v2 出荷）: `d7000_k1024r` (SWDICT01) + `xsmall-iq4-wte4-p384`** | 17.24 MB | 12.79 MB | 141/200 (70.5%) | 4.55% | 83.0% | 49.3–49.9 MiB |
| **ZenzLite v3（本 fork 同梱）: `sw02_d7000_k1024r` (SWDICT02) + `v3_xsmall-iq4wte-p192`** | **14.18 MB** | **12.39 MB** | **142/200 (71.0%)** | **4.53%** | **83.5%** | **46.5–46.9 MiB** |
| v3 軽量辞書 `sw02_d5500_k1024r` + `v3_xsmall-iq4wte-p192` | 4.84 MB | 12.39 MB | 132/200 (66.0%) | 5.50% | 76.0% | 38.0 MiB |
| v3 超軽量辞書 `sw02_d4750_k512` + `v3_xsmall-iq4wte-p192` | 2.17 MB | 12.39 MB | 114/200 (57.0%) | 8.84% | 63.5% | 34.0–34.8 MiB |
| v3 高精度モデル `v3_sweetzenz-iq4wte-p384`（任意・49.4 MB）+ `sw02_d7000_k1024r` | 14.18 MB | 49.40 MB | 163/200 (81.5%) | 1.81% | 89.0% | 111.4 MiB |

- v3 の数値は `zenzlite-v3/` の研究レポート（`REPORT_V3.md`、AJIMEE-Bench 200 件・同一ハーネス）による。
  `SWDICT02` は u8 連接行列の量子化込みで SWDICT01 と 200 件の出力一致（0 件差）を確認。

- 公式 `sweet-cli eval-ajimee` でも 141/200（70.50%）・MinCER 4.55% で一致。
  アプリ実コード経路の統合ベンチ（`ajimee_bench`）では VmHWM 50,732–51,176 kB（49.5–50.0 MiB）、
  lean ビルドの研究ハーネスでは 48.9–49.3 MiB。
- 研究ハーネス（`docs/ZENZLITE_V2_REPORT.md`）では **Acc@1 70.5% @ 49–50 MiB RSS** を確認
  （200 件・71 構成の探索）。ただし 50 MiB の境界まで余裕は 0.3–1.1 MiB しかありません。
- **正直な注意**: 量子化方式・クラスタ数・cost 閾値の選択は 200 件の結果を見て行っています
  （重み学習・蒸留は AJIMEE 非使用）。xsmall の事前学習データに AJIMEE 由来文が含まれる可能性は排除できません。
- 重い場合は ZenzLite を OFF にするか、近傍の軽量構成（例: `d6950_k1024r` + 同モデル 69.5% @ 49.0 MiB、
  `d6850_k1024r` + 同モデル 69.0% @ 48.0 MiB）へ差し替えられます。

## リポジトリ構成

```text
.
├── .github/
│   ├── ISSUE_TEMPLATE/       # バグ報告・変換ミス・機能要望・設定アプリからの報告（DTT-JP/sweet-ime-lite 宛て）
│   ├── workflows/            # CI/CD（_android.yml + pr-dev / pr-main / dev-release / release）
│   ├── dependabot.yml
│   └── pull_request_template.md
├── android/app/              # Android 実装（Java・res・AndroidManifest.xml）
├── assets/                   # アイコン・ライセンス表記
├── contrib/aquos/            # 辞書圧縮・蒸留の参考ツール（旧 v1 手順含む）
├── crates/                   # Rust ワークスペース（engine / zenz / android など）
├── data/                     # 辞書・モデルの置き場（assets.json にメタデータ。バイナリは git 管理外）
├── docs/                     # 設計・実測レポート・セットアップ手順（上流の設計文書も保持）
├── scripts/
│   ├── build-aquos.sh        # AQUOSケータイ3 向け APK ビルド（Gradle 不使用）
│   └── fetch-assets.sh       # 辞書・モデルの取得（Hugging Face: 辞書は assets リポ / モデルは専用モデルリポ）
└── tools/                    # 自動検証ツール（JNI / API 27 / ソースガード / JVM テスト）
```

## ビルド方法

### 必要なもの

- Rust stable ＋ target `armv7-linux-androideabi`
- Android SDK: `platforms;android-36`、`platforms;android-27`、`build-tools;36.0.0`（`aapt2` / `d8` / `zipalign` / `apksigner`）
- Android NDK r27c（`ndk;27.2.12479018`）
- JDK 17 以上
- 辞書とモデル（`bash scripts/fetch-assets.sh` で取得。既定は Hugging Face で、辞書は `DTT-JP/sweet-ime-lite-assets`、
  モデルは専用モデルリポジトリ `DTT-JP/zenzlite-v3-xsmall-iq4xs` から。`ASSETS_BASE_URL` / `MODEL_BASE_URL` で上書き可。詳細は [`data/README.md`](data/README.md)）

### 手順

```sh
export ANDROID_HOME=~/Android/Sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/27.2.12479018
export JAVA_HOME=/usr/lib/jvm/temurin-17-jdk   # 環境に合わせて

bash scripts/fetch-assets.sh    # data/system-aquos.dict + data/zenzlite.swz（SHA-256 検証つき）
bash scripts/build-aquos.sh     # → build/aquos/out/SweetIME-Lite-v3-armv7a.apk + .sha256
```

- 署名: `KEYSTORE_PATH` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` を設定するとリリース鍵で署名します。
  未設定なら**デバッグ用キーストアを自動生成**して署名（PR・開発チェック用。リリースには使わない）。
- 主な環境変数: `VERSION`（既定 `3.0.2-sw2.4.0`）、`VERSION_CODE`（既定 `30002`）、`APK_NAME`、
  `WORK` / `OUT`（既定 `build/aquos/work`・`build/aquos/out`）、`ASSETS_VERIFY=0`（SHA-256 検証を省略）。

### テスト・検証（CI と同じもの）

```sh
# 1. Rust ホストテスト（辞書・モデルが必要なテストは fetch-assets.sh 後に実行）
cargo test -p sweet-android --lib     # 46 passed（aquos 19 件 + 既存 + zenzlite v3 2 件 + 辞書・モデル切替 1 件 + AQUOS 予測上限 1 件）
cargo test -p sweet-engine --lib      # 205 passed（SWDICT01/SWDICT02 互換・予測順序/プライベート抑止テスト含む）

# 2. JVM ホストテスト＋ソースガード
bash tools/aquos_keys_test.sh         # AquosKeysTest 141 checks + ガード
bash tools/java_parser_test.sh        # ParserTest 109 checks（Native.Aquos / State パーサ + ZlDiagnostics）
bash tools/asset_catalog_test.sh      # AssetCatalogTest 107 checks（v3 プロファイル定義）

# 3. APK ビルド後に .so / バイトコードを検証
python3 tools/verify_jni.py . build/aquos/work/lib/armeabi-v7a/libsweet_android.so
ANDROID27="$ANDROID_HOME/platforms/android-27/android.jar"
python3 tools/api27_verify.py build/aquos/work/classes "$ANDROID27" android/app/src
python3 tools/verify_api27_guards.py build/aquos/work/classes "$ANDROID27" android/app/src
```

## CI/CD（GitHub Actions）

```text
作業ブランチ ── PR ──▶ dev   pr-dev.yml      ─┐
dev へ push               dev-release.yml  ───┤
main への PR（dev のみ）    pr-main.yml      ───┼─▶ _android.yml（reusable）
タグ v* を push / 手動     release.yml      ───┘     1. Android SDK / NDK / Rust
                                                     2. scripts/fetch-assets.sh（HF: 辞書 assets リポ / モデル専用リポ）
                                                     3. cargo test（Rust）＋ JVM テスト＋ガード
                                                     4. scripts/build-aquos.sh（armv7 / API 27）
                                                     5. verify_jni / api27_verify / verify_api27_guards
                                                     6. apksigner verify / zipalign -c -p 4
                                                     7. APK ＋ SHA-256 を成果物に
```

| ワークフロー | トリガ | 内容 | 署名 | 出力 |
|---|---|---|---|---|
| `_android.yml` | `workflow_call` | 検証一式＋APK ビルド | Secrets があればリリース鍵／PR はデバッグ鍵 | APK ＋ SHA-256 |
| `pr-dev.yml` | PR → `dev` | 検証＋デバッグ APK | デバッグ | artifact `android-pr` |
| `pr-main.yml` | PR → `main`（`dev` からのみ） | 送り元チェック＋検証＋デバッグ APK | デバッグ | artifact `android-pr-main` |
| `dev-release.yml` | push → `dev` | 検証＋APK＋Pre-release | リリース鍵（無ければデバッグ鍵） | Pre-release `dev-<sha>` |
| `release.yml` | tag `v*` push / `workflow_dispatch` | 検証＋リリースビルド＋GitHub Release | **リリース鍵必須** | `SweetIME-Android.apk` / `SweetIME-Lite-<version>-armv7a.zip` / `SHA256SUMS.txt` |

**最初の一度だけ必要な設定**（リポジトリ作成・`git push`・Secrets 4 つ・`assets-v1` への辞書/モデル添付・
アップデート参照先の確認）は [`docs/SECRETS_SETUP.md`](docs/SECRETS_SETUP.md) にまとめています。

## インストール

1. GitHub Releases から `SweetIME-Android.apk`（または ZIP を展開した APK）をダウンロードして端末で開く。
   `adb install -r SweetIME-Android.apk` でも可。
2. **設定 → 言語と入力 → SweetIME Lite** を有効にして選択。
3. 初回起動時に `files/dicts/sw02_d7000_k1024r.dict`（14.2 MB）と `files/models/v3_xsmall-iq4wte-p192.swz`（12.4 MB）が
   APK の `assets/` からコピーされます（v2 の `files/system.dict`・`files/zenzlite.swz` は自動削除）。
   辞書とモデルは「ケータイ設定 → 2 辞書・モデル切替」で切り替えられます。

- 上流 Sweet IME（`io.github.sweetime`）とはパッケージ名が別なので並存インストールできます。
- 署名鍵が上流と異なるため、上流版への上書きインストールはできません。
- アプリ内アップデート確認は [`android/app/res/values/strings.xml`](android/app/res/values/strings.xml) の
  `sweetime_update_repo`（既定 `DTT-JP/sweet-ime-lite`）が指す GitHub Releases を参照します（Public リポジトリ時のみ）。

## リンク（すべて `DTT-JP/sweet-ime-lite`）

- **Issue を作る / 一覧**: <https://github.com/DTT-JP/sweet-ime-lite/issues>（[テンプレートを選ぶ](https://github.com/DTT-JP/sweet-ime-lite/issues/new/choose)）
- **リリース（APK）**: <https://github.com/DTT-JP/sweet-ime-lite/releases>
- **ソースコード**: <https://github.com/DTT-JP/sweet-ime-lite>
- **セキュリティ報告（非公開）**: <https://github.com/DTT-JP/sweet-ime-lite/security/advisories/new>
- **プライバシーポリシー**: [PRIVACY.md](PRIVACY.md) ／ **貢献ガイド**: [CONTRIBUTING.md](CONTRIBUTING.md)

## 既知の制約（正直な記載）

- **実機 AQUOSケータイ3 での検証は未実施**（ビルド環境に実機・エミュレータなし）。ロジック・ホストテスト・
  APK の静的検証までを確認済みです。実機での `dumpsys meminfo`・体感速度・OS ソフトキーバーの表示は端末で要確認。
- **メモリは 50 MiB 境界ぎりぎり**（ホスト実測 49.3–49.9 MiB）。Android の dalvik／フレームワーク分が乗ると
  50 MiB を超える可能性があります → ZenzLite OFF、または近傍の軽量構成へ差し替え可能。
- **速度は host x86_64 の値**（1 変換あたり平均 14–16 ms、p95 40–52 ms）。ARMv7 の IQ4_XS カーネルは実機未計測。
- 精度の選択バイアスは上記「変換精度とメモリ」の注意を参照。

## ドキュメント

| ファイル | 内容 |
|---|---|
| [`docs/DESIGN_AQUOS3.md`](docs/DESIGN_AQUOS3.md) | AQUOSケータイ3 fork の設計・キー配分・検証結果 |
| [`docs/VERSIONING.md`](docs/VERSIONING.md) | バージョン規約（`v<Lite>-sw<上流>`）、SWDICT02/SWDICT01 互換、上流 v2.4.0 の採用／見送り |
| [`docs/AJIMEE_RESULTS.md`](docs/AJIMEE_RESULTS.md) | AJIMEE-Bench 実測結果（5 構成＋診断） |
| [`docs/ZENZLITE_V2_REPORT.md`](docs/ZENZLITE_V2_REPORT.md) | ZenzLite v2 研究開発レポート（71 構成の探索） |
| [`docs/SECRETS_SETUP.md`](docs/SECRETS_SETUP.md) | 初期セットアップ（人の手が必要な手順だけ。Hugging Face 既定 / GitHub Release `assets-v1` 代替） |
| [`data/README.md`](data/README.md)・[`data/assets.json`](data/assets.json) | 辞書・モデルのファイル一覧・SHA-256・取得先（Hugging Face: 辞書 assets リポ / モデル専用リポ） |
| [`CONTRIBUTING.md`](CONTRIBUTING.md)・[`SECURITY.md`](SECURITY.md)・[`PRIVACY.md`](PRIVACY.md) | 貢献・セキュリティ・プライバシー（`DTT-JP/sweet-ime-lite` 宛て） |
| [`docs/ADVANCED.md`](docs/ADVANCED.md) ほか | 上流 Sweet IME のドキュメント（設定・エンジン比較など。未変更部分あり） |

## 上流・ライセンス

- 本リポジトリは [frost-1256/sweet-ime](https://github.com/frost-1256/sweet-ime)（MIT）の fork です。MIT ライセンスを
  [`LICENSE`](LICENSE) に保持しています。
- 同梱データのライセンス表記は APK 内 `assets/licenses/` に同梱:
  - `zenz.txt` — zenz-v3.1-xsmall（Miwa Keita、**CC BY-SA 4.0**）と本 fork の改変内容（IQ4_XS 化・wte 共有・wpe 192/384 行・SWZENZ02 化）
  - `mozc.txt` — Mozc OSS 辞書（Apache-2.0）と本 fork の変更（cost ≤ 7000 の 509,260 語、POS 共クラスタ 1,015）
  - `sudachidict.txt` / `gemoji.txt` / `emoji-data.txt` — 上流どおり
