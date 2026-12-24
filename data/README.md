# data/

ビルド時に使う辞書・モデルの置き場です。バイナリは git にコミットしません（`.gitignore` の `/data/*.dict`・`/data/*.swz`）。
ファイル名・サイズ・SHA-256 のメタデータは [`assets.json`](assets.json) にまとめています。

`bash scripts/fetch-assets.sh` を実行すると、次のどちらかから取得して SHA-256 とサイズを検証したうえで `data/` に配置します
（詳細は [`../ASSETS.md`](../ASSETS.md)）:

1. **既定**: このリポジトリ（`DTT-JP/sweet-ime-lite`）の GitHub Release **`assets-v1`**
2. **Hugging Face に切り替え**: 環境変数 `ASSETS_BASE_URL` を 1 つ設定するだけ

   ```sh
   ASSETS_BASE_URL=https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main \
     bash scripts/fetch-assets.sh
   ```

   `https://hf.co/DTT-JP/sweet-ime-lite-assets/resolve/main` の短縮形も使えます（`hf.co` は `huggingface.co` に転送）。
   CI ではリポジトリ変数 `ASSETS_BASE_URL` を設定すると `.github/workflows/_android.yml` がそのまま使います。

| ファイル | サイズ | SHA-256 |
|---|---:|---|
| `system-aquos.dict` | 17,242,768 B | `3155feed52073751f7a6767652ed395aab9e456f285c192cc0c287113259f4d0` |
| `zenzlite.swz` | 12,787,392 B | `8a808e3fa59f328238049b4305a53c51ec12f9df64ea307904622b618466ac0a` |
| `system.dict`（任意・フル辞書） | 86,552,617 B | `3431e97fe8d9575f767ddc1a7888ef3c525a32deaa871d1733c489d87d781e03` |

- 上流 Sweet IME と同じく、`data/` 直下に配置先のファイル名で置く構成です（ビルドスクリプトは `data/system-aquos.dict`・`data/zenzlite.swz` を読みます）。
- `scripts/build-aquos.sh` は `data/system-aquos.dict` と `data/zenzlite.swz` を `assets/system.dict`・`assets/zenzlite.swz` として APK に同梱します。
- `data/system.dict`（フル辞書）は任意です（`--with-full-dict` で取得。無くても `cargo test` の該当テストはスキップされます）。
