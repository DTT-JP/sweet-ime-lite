# バージョン規約（SweetIME Lite）

SweetIME Lite は上流 **Sweet IME**（`frost-1256/sweet-ime`）の AQUOSケータイ3 向け fork です。
この fork 自体のリリース番号と、追従している上流のリリース番号を 1 つのタグにまとめて表します。

## 1. 形式

```text
v<LiteMajor>.<LiteMinor>.<LitePatch>-sw<UpstreamMajor>.<UpstreamMinor>.<UpstreamPatch>
```

- `Lite…` — この fork（`DTT-JP/sweet-ime-lite`、パッケージ `com.dttjp.sweetimelite`、表示名 `SweetIME Lite`）の SemVer。
- `sw…` — ベースにしている上流 Sweet IME のバージョン（`Cargo.toml` の `[workspace.package] version` と、
  その上流が扱う辞書形式で「上流 2.4.0 系」のツリーであることを示す）。

例: **`v3.0.2-sw2.4.0`**

| 部分 | 意味 |
|---|---|
| `v3.0.2` | SweetIME Lite のリリース番号（`Cargo.toml` の `3.0.2`） |
| `-sw2.4.0` | 上流 Sweet IME 2.4.0 のコンバータ／辞書形式・2.4.0 系データに追従していることを示す |

- **versionCode** = `LiteMajor * 10000 + LiteMinor * 100 + LitePatch`
  （例: `3.0.2-sw2.4.0` → `30002`）
- **Git タグ** = `v<versionName>`（例: `v3.0.2-sw2.4.0`）
- APK の `versionName` は先頭の `v` を除いた `3.0.2-sw2.4.0`。

### 過去の番号との関係

| タグ／versionName | versionCode | 位置づけ |
|---|---:|---|
| `v3.0.2-sw2.4.0` | 30002 | 現行。ライブ変換タイムアウト改善＋ZL 発火診断、ケータイ向け前方一致予測（最大 12 件） |
| `v3.0.0-aquos3` | 30000 | v3 アセット導入（SWDICT02 辞書、辞書・モデル切替）。この時点までは `-aquos3` 表記 |
| `v2.4.0-aquos3` | 20400 | 上流 v2.4.0 ベースの AQUOSケータイ3 初版（`-aquos3` 表記） |

`-aquos3` は旧表記です。`v3.0.2-sw2.4.0` 以降は `-sw<上流>` 形式に統一します。

### 自動採番（`.github/workflows/release.yml`）

- `main` への push（または `workflow_dispatch` の `version` 入力）でバージョンを決定します。
- `workflow_dispatch` では `v3.0.2-sw2.4.0` / `3.0.2-sw2.4.0` のどちらでも指定できます。
- 自動決定は `Cargo.toml` の core バージョンと最新タグを比較します。
  - core が上がっていれば `Cargo.toml` の値を採用し、最新タグに `-sw…` が付いていれば同じ `-sw…` を引き継ぎます
    （例: 最新 `v3.0.1-sw2.4.0`、`Cargo.toml` `3.0.2` → `3.0.2-sw2.4.0`）。
  - core が同じなら LitePatch を +1（`-sw…` を保持）。
  - 旧 `-aquos3` タグからの移行時は従来どおり `-aquos3` を付けます。
- `v<versionName>` のタグとして GitHub Release が作られ、`SweetIME-Android.apk` /
  `SweetIME-Lite-<version>-armv7a.zip` / `SHA256SUMS.txt` が添付されます。

## 2. 辞書形式 SWDICT02 と SWDICT01 互換

- Lite の辞書は **`SWDICT02`**（8 バイト詰めエントリ＋ u8 連接行列）です。
  - マジックは `SWDICT02`。ローダは **`SWDICT01` と `SWDICT02` を自動判別**して読めます。
  - `d7000`（509,260 語・POS 1,015 クラスタ）で `SWDICT02` は **14.18 MB**（`sw02_d7000_k1024r.dict`）、
    同じ内容の `SWDICT01` は 17.24 MB（`d7000_k1024r.dict`）。
  - 200 件の AJIMEE-Bench 出力が `SWDICT01` と完全一致することを単体テスト
    `swdict02_matches_swdict01_on_the_same_entries` で確認しています。
  - 「ケータイ設定 → [2] 辞書・モデル切替」で `SWDICT01` の辞書ファイルを読み込ませても動作します
    （互換入力として利用可能）。逆に `SWDICT02` は旧 v2.4.0 のローダでは読めません。
- **表記ゆれのメモ**: チャットで Lite 辞書を `SWLDICT01` と呼んだことがありますが、リポジトリ・実装・
  本ドキュメントの正式名は **`SWDICT01`** / **`SWDICT02`** です（`SWLDICT01` は別形式はありません）。

## 3. 上流 v2.4.0 のどこを取り込んでいるか

上流 v2.4.0 のツリーをベースにしつつ、AQUOSケータイ3（1GB RAM・8GB ストレージ・APK 約 31 MB 目標）に
合わせて、載せないものを明確にしています。

| 上流 v2.4.0 の要素 | 状態 | 補足 |
|---|---|---|
| コンバータ v2 ポリシー（`crates/engine/src/engine_v2.rs`、既定） | **有効** | `SWEET_ENGINE=v1` で旧ポリシーに切替可能（デスクトップと同じ） |
| 同音異義語の連続／文脈処理（`homophone_repetitions`・`repeated_kanji_reading`・rerank pool） | **有効** | 上流のロジックをそのまま利用 |
| `SWDICT01` 辞書ローダ | **有効** | 上流形式を互換読み込み |
| Zenz / ZenzLite リランカー経路（`.swz`、`ZenzReranker`） | **有効** | 同梱は `v3_xsmall-iq4wte-p192.swz`（12.39 MB）。`v3_sweetzenz-iq4wte-p384.swz`（49.4 MB）は任意ダウンロード |
| フル辞書 `system.dict`（86.55 MB） | **同梱しない** | ホストの研究・テスト用（存在すれば任意で使う）。APK には入れない |
| `context_stats`（`SWCTX001` / `SWPAIR01` のコーパス統計テーブル、約 **117.7 MB**＝118 MB） | **コードはあるが同梱・生成しない** | `crates/engine/src/converter/context_stats.rs` と `paths.rs` の `system.ctx` 読み込みは残るが、AQUOSケータイ3 ではストレージ・メモリ（50 MiB 目標）を超えるため APK にも `data/` にも入れない。`system.ctx` が無いので実行時は使われない |
| デスクトップ向けフロントエンド（Windows TSF / fcitx5 / IBus / macOS） | **ビルド対象外** | Android IME（`android/`・`crates/android`）のみサポート |

## 4. Lite 独自の追加

- 辞書形式 **`SWDICT02`**（上流 v2.4.0 にはない拡張。`SWDICT01` 互換）
- 実行時「辞書・モデル切替」（`AssetStore` / `AssetCatalog` / `Native.switchAssets`）
- ZenzLite v3 モデル（`v3_xsmall-iq4wte-p192.swz` / 任意 `v3_sweetzenz-iq4wte-p384.swz`）
- AQUOSケータイ3 専用キー配分・候補 UI・OS ソフトキーバー連携・ケータイ設定
- `v3.0.2` での ZL 発火診断（`ZlDiagnostics`）とケータイ向け前方一致予測（最大 12 件）

## 5. バージョンを上げるときの手順

1. `Cargo.toml` の `[workspace.package] version` を上げる（例: `3.0.2`）。
2. `Cargo.lock` の作業クレートのバージョンを合わせる（`cargo metadata` / `cargo build` で更新）。
3. `scripts/build-aquos.sh` の既定 `VERSION` / `VERSION_CODE` を更新する。
   - ビルドは `aapt2 link --replace-version` で `VERSION` / `VERSION_CODE` を
     `AndroidManifest.xml` の `versionCode` / `versionName` より優先して注入し、
     ビルド後に `aapt2 dump badging` で一致を検証する（不一致なら失敗）。
     manifest の値は既定値扱い。`--replace-version` が無いと manifest の値が勝ち、
     どのリリース APK も 3.0.2-sw2.4.0 のままになる（v3.0.3 で起きた不具合）。
   - リリース workflow の `version` job が計算した値は `_android.yml` が
     ビルド後に APK の versionName / versionCode と照合する。
4. `README.md` のバージョン表と変更履歴、`docs/VERSIONING.md` の表を更新する。
5. `tools/asset_catalog_test.sh` などバージョン文字列を検査するテストがあれば合わせる。
6. 検証一式を通し、タグ `v<versionName>` を付けてリリースする（`main` マージ時は `release.yml` が自動採番）。
