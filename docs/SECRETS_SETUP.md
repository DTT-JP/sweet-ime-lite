# 初期セットアップ — 人の手が必要な手順だけ（SECRETS_SETUP.md）

このリポジトリは GitHub Actions で「検証 → ビルド → 署名 → Release」まで自動です。
最初に一度だけ必要な作業は、次の **6 ステップ** だけです（手順 2 で作った `main` は何も起動しません）。

## 0. 用意するもの

- GitHub アカウント（`DTT-JP` オーガニゼーション、または個人アカウント）
- 署名キーストア `aquos3.keystore`（PKCS12 / alias `sweetaquos3` / 証明書 SHA-256 `d241696d…0d5b`）
- 辞書とモデルは Hugging Face の公開リポジトリ `DTT-JP/sweet-ime-lite-assets` から取得します。
- この ZIP を展開したフォルダ（`sweet-ime-lite/`）

---

## 1. GitHub にリポジトリを作る

- 名前: **`sweet-ime-lite`**（変える場合は手順 5 の 1 行も合わせて変更）
- 公開範囲: **Public を推奨**（アプリ内アップデート確認が認証なしで GitHub Releases を読むため）
- README・.gitignore などは**追加せず空のまま**作成（このリポジトリに同梱済み）

## 2. 最初の push（`main`）

```sh
cd sweet-ime-lite
git init -b main
git add -A
git commit -m "Initial commit: SweetIME Lite (AQUOSケータイ3 fork)"
git remote add origin https://github.com/DTT-JP/sweet-ime-lite.git
git push -u origin main
```

- `main` への push ではワークフローは何も動きません（`pr-*` は PR 時、`dev-release` は `dev` push 時、
  `release` はタグ `v*` push 時）。
- このあと手順 3（Secrets）を済ませてから、手順 6 で `dev` を作って push します。
- いつもの流れ: 作業ブランチ → PR to `dev`（`pr-dev.yml`）→ `dev` にマージ（`dev-release.yml`）→
  PR `dev` → `main`（`pr-main.yml`）→ リリースはタグ `v*` を push（`release.yml`）。

## 3. Secrets を 4 つ登録する

リポジトリ → **Settings → Secrets and variables → Actions → New repository secret**

| Secret 名 | 内容 |
|---|---|
| `KEYSTORE_BASE64` | `aquos3.keystore` を Base64 にした 1 行の文字列 |
| `KEYSTORE_PASSWORD` | キーストアのパスワード |
| `KEY_ALIAS` | キーのエイリアス（`sweetaquos3`） |
| `KEY_PASSWORD` | キーのパスワード（PKCS12 ならキーストアと同じ） |

Base64 の作り方:

```sh
# Linux
base64 -w0 aquos3.keystore > keystore.b64

# macOS
base64 -i aquos3.keystore -o keystore.b64

# Windows PowerShell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("aquos3.keystore")) | Set-Content -NoNewline keystore.b64
```

`keystore.b64` の中身をそのまま `KEYSTORE_BASE64` に貼り付けます。
**`aquos3.keystore` と `keystore.b64` は絶対にコミットしないでください**（`.gitignore` 済み）。

- `pr-dev.yml` / `pr-main.yml` は Secrets を使わずデバッグ署名でビルドします。
- `dev-release.yml` は Secrets があればリリース鍵、無ければデバッグ鍵で署名します。
- `release.yml` は **Secrets 必須**（未登録なら分かりやすいエラーで停止します）。

## 4. 辞書とモデルを取得する

ビルド時の辞書・モデルは Hugging Face の公開リポジトリに置いています。

- 辞書: `DTT-JP/sweet-ime-lite-assets`
- モデル: 専用モデルリポジトリ `DTT-JP/zenzlite-v3-xsmall-iq4xs`（Collection **SweetIME Lite**: <https://huggingface.co/collections/dtt-jp/sweetime-lite-6b2e3657d9826b02a58eca7a>）

`scripts/fetch-assets.sh` はこの URL を既定値として使うため、通常は追加設定なしで取得できます。
取得するファイル名・サイズ・SHA-256 は [`../data/assets.json`](../data/assets.json) に記載されています。

別の公開ホストを使う場合のみ、`ASSETS_BASE_URL`（辞書）・`MODEL_BASE_URL`（モデル）を設定します。
GitHub Actions ではリポジトリ変数、ローカルでは環境変数として指定します。

```sh
ASSETS_BASE_URL=https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main \
MODEL_BASE_URL=https://huggingface.co/DTT-JP/zenzlite-v3-xsmall-iq4xs/resolve/main \
  bash scripts/fetch-assets.sh
```

- `ASSETS_BASE_URL` / `MODEL_BASE_URL` は公開ファイルを置いたディレクトリのベース URL を指定してください（`https://hf.co/<repo>/resolve/main` の短縮形も可）。
- 独自の GitHub Release を使う場合は `ASSETS_BASE_URL` に Release のダウンロード URL
  （例: `https://github.com/DTT-JP/sweet-ime-lite/releases/download/assets-v3`）を設定し、
  `data/assets.json` に記載された名前でアセットを添付します。
- `system.dict`（任意のフル辞書）は既定の Hugging Face ホストに無いため、`ASSETS_FULL_DICT_URL` かローカル生成で用意します（[`../data/README.md`](../data/README.md)）。

## 5. アプリ内アップデートの参照先を確認（1 行）

`android/app/res/values/strings.xml`:

```xml
<string name="sweetime_update_repo">DTT-JP/sweet-ime-lite</string>
```

- 既定値は `DTT-JP/sweet-ime-lite` です。リポジトリ名を変えた場合だけ、この 1 行を書き換えれば OK
  （`Updater.java` の変更は不要）。
- アプリ内アップデートは Release のアセット名 **`SweetIME-Android.apk`** を探します
  （`release.yml` がこの名前で添付します）。
- リポジトリが Private だとアプリからのアップデート確認は認証なしで失敗します（Public 推奨）。
- 設定画面のリンク（ソースコード・最新のリリース・Issues）、`.github/ISSUE_TEMPLATE/`、
  `CONTRIBUTING.md` / `SECURITY.md` / `PRIVACY.md` の案内先も **`DTT-JP/sweet-ime-lite`** に揃えてあります。
  上流 Sweet IME（`frost-1256/sweet-ime`）への言及は README / LICENSE / 由来の注記だけです。

## 6. `dev` ブランチを作って push ／ 最初のリリース

```sh
git switch -c dev
git push -u origin dev      # → dev-release.yml（Pre-release dev-<sha>）

git switch main
git tag v2.4.0-aquos3
git push origin v2.4.0-aquos3  # → release.yml（GitHub Release）
```

→ `dev` の push では `dev-release.yml` が Pre-release `dev-<sha>` を作ります
（Secrets 未登録でもデバッグ署名で通ります）。
`release.yml` が完了すると GitHub Release に次が付きます:

- `SweetIME-Android.apk`（リリース署名済み）
- `SweetIME-Lite-2.4.0-aquos3-armv7a.zip`（APK を 1 つ入れた ZIP。スマホのブラウザやファイル管理アプリで扱いやすい形）
- `SHA256SUMS.txt`

手動実行（Actions → Release → Run workflow）でも可。`version` を入力すると再リリースできます。

---

## トラブルシュート

| 症状 | 対応 |
|---|---|
| `リリース用キーストア (KEYSTORE_BASE64) が未設定です` | 手順 3 の Secrets を登録 |
| アセットのダウンロードに失敗する | URL とファイル名を確認し、ホストが公開か確認。既定ホストは `DTT-JP/sweet-ime-lite-assets` |
| `data/system-aquos.dict の SHA-256 が一致しません` | 取得したファイルが正しいか、[`../data/assets.json`](../data/assets.json) と照合 |
| `main へマージできるのは、このリポジトリの dev ブランチからの PR だけです` | `dev` から PR を出す |
| `aquos_keys_test.sh` が `android.jar が見つかりません` | `ANDROID_HOME` を設定（CI では SDK セットアップ済み） |
