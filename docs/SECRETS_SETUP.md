# 初期セットアップ — 人の手が必要な手順だけ（SECRETS_SETUP.md）

このリポジトリは GitHub Actions で「検証 → ビルド → 署名 → Release」まで自動です。
最初に一度だけ必要な作業は、次の **6 ステップ** だけです（手順 2 で作った `main` は何も起動しません）。

## 0. 用意するもの

- GitHub アカウント（`DTT-JP` オーガニゼーション、または個人アカウント）
- 署名キーストア `aquos3.keystore`（PKCS12 / alias `sweetaquos3` / 証明書 SHA-256 `d241696d…0d5b`）
- 辞書とモデル: `d7000_k1024r.dict`（17,242,768 B）と `xsmall-iq4-wte4-p384.swz`（12,787,392 B）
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
- このあと手順 3（Secrets）と手順 4（`assets-v1`）を済ませてから、手順 6 で `dev` を作って push します。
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

## 4. 辞書とモデルを置く（Hugging Face 既定 / GitHub Release `assets-v1` 代替）

`scripts/fetch-assets.sh` と CI はここから取得します（30 MB を git に入れないため）。
既定は Hugging Face で、辞書は `DTT-JP/sweet-ime-lite-assets`、モデルは専用モデルリポジトリ
`DTT-JP/zenzlite-v3-xsmall-iq4xs` から取得します（Collection: <https://huggingface.co/collections/dtt-jp/sweetime-lite-6b2e3657d9826b02a58eca7a>）。
取得先はリポジトリ変数 `ASSETS_BASE_URL`（辞書）・`MODEL_BASE_URL`（モデル）で上書きできます（ローカルは環境変数）。

### 4-A. GitHub Release `assets-v1`（代替・任意）

**Web UI**: Releases → **Draft a new release**

1. **Choose a tag**: `assets-v1`（新規作成）
2. **Title**: `assets-v1: dictionary & ZenzLite v2 model`
3. **Set as a pre-release** にチェック
4. 次のファイル名で添付:
   - `d7000_k1024r.dict`（17,242,768 B / SHA-256 `3155feed…f4d0`）
   - `xsmall-iq4-wte4-p384.swz`（12,787,392 B / SHA-256 `8a808e3f…ac0a`）
5. **Publish release**（Draft のままだとダウンロードできません）

**CLI**:

```sh
gh release create assets-v1 d7000_k1024r.dict xsmall-iq4-wte4-p384.swz \
  --repo DTT-JP/sweet-ime-lite \
  --title "assets-v1: dictionary & ZenzLite v2 model" \
  --notes "CI and local builds fetch these files via scripts/fetch-assets.sh" \
  --prerelease
```

- 手元のファイル名が `system-aquos.dict` / `zenzlite.swz` の場合は、アップロード時にリネームするか
  `bash scripts/fetch-assets.sh --from=DIR` を使ってください。
- 詳しくは [`ASSETS.md`](../ASSETS.md)。

### 4-B. Hugging Face に置く（既定・辞書とモデルは別リポ）

容量・帯域を GitHub Releases に置きたくない場合の選択肢です。どちらを使っても SHA-256 検証は同じです。

```sh
# 1) Hugging Face に公開リポジトリ DTT-JP/sweet-ime-lite-assets を作り、
#    d7000_k1024r.dict と xsmall-iq4-wte4-p384.swz を Release と同じ名前のままでアップロード
# 2) リポジトリ → Settings → Secrets and variables → Actions → Variables → New repository variable
#    ASSETS_BASE_URL = https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main
# 3) ローカルでは: ASSETS_BASE_URL=https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main bash scripts/fetch-assets.sh
```

- 短縮形 `https://hf.co/DTT-JP/sweet-ime-lite-assets/resolve/main` でも動きます（`hf.co` は `huggingface.co` に転送）。
- 公開リポジトリにしてください（非公開リポジトリ用の認証は未対応）。
- モデルの取得先は `MODEL_BASE_URL`（既定 `https://huggingface.co/DTT-JP/zenzlite-v3-xsmall-iq4xs/resolve/main`）で上書きできます。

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
| `Downloading https://github.com/.../assets-v1/... failed` | 手順 4。Release は **Published** にする（Draft は不可）、タグは `assets-v1`、ファイル名を確認 |
| `ASSETS_BASE_URL` を設定したがダウンロードに失敗する | Hugging Face リポジトリが公開か、ファイル名が Release のアセット名（`d7000_k1024r.dict` / `xsmall-iq4-wte4-p384.swz`）と一致するかを確認。不要なら変数を空にすれば GitHub Release に戻る |
| `data/system-aquos.dict の SHA-256 が一致しません` | 添付ファイルの取り違え。`ASSETS.md` の表と照合 |
| `main へマージできるのは、このリポジトリの dev ブランチからの PR だけです` | `dev` から PR を出す |
| `aquos_keys_test.sh` が `android.jar が見つかりません` | `ANDROID_HOME` を設定（CI では SDK セットアップ済み） |
