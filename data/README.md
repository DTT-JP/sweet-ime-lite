# data/

ビルド時に使う辞書・モデルの置き場です。バイナリは git にコミットしません（`.gitignore` の `/data/*.dict`・`/data/*.swz`）。
ファイル名・サイズ・SHA-256 のメタデータは [`assets.json`](assets.json) にまとめています。

`bash scripts/fetch-assets.sh` を実行すると、次のホストから取得して SHA-256 とサイズを検証したうえで `data/` に配置します:

1. **既定**: Hugging Face `DTT-JP/sweet-ime-lite-assets`。特別な設定は不要です。
2. **別のホストを使う場合**: 環境変数 `ASSETS_BASE_URL` にベース URL を指定します。

   ```sh
   ASSETS_BASE_URL=https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main \
     bash scripts/fetch-assets.sh
   ```

   GitHub Release を使う場合は `ASSETS_BASE_URL` に、その Release のダウンロード URL
   （例: `https://github.com/DTT-JP/sweet-ime-lite/releases/download/assets-v3`）を指定し、
   `assets.json` 記載のファイルを添付します。CI はリポジトリ変数 `ASSETS_BASE_URL` が空または未設定なら、
   既定の Hugging Face を使います。

| ファイル | サイズ | SHA-256 |
|---|---:|---|
| `system-aquos.dict`（`sw02_d7000_k1024r.dict`、SWDICT02） | 14,175,519 B | `63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff` |
| `zenzlite.swz`（`v3_xsmall-iq4wte-p192.swz`、xsmall p192） | 12,394,176 B | `735dbca22ef4f599c6c352a70c41e6aff7462b657847a83b7b40dec572ec201f` |
| `system.dict`（任意・フル辞書） | 86,552,617 B | `3431e97fe8d9575f767ddc1a7888ef3c525a32deaa871d1733c489d87d781e03` |

`system.dict` は既定の Hugging Face ホストでは配信していません。必要な場合は
`scripts/build-dictionary.ps1 -Output data/system.dict` で生成するか、`ASSETS_FULL_DICT_URL` にファイルの直接 URL を指定して
`bash scripts/fetch-assets.sh --with-full-dict` を実行してください。既存の `data/system.dict` は同コマンドで SHA-256 を検証します。

アプリ内の「辞書・モデル切替」で選べる任意プロファイル（`assets.json` の `profiles` / `hf_upload_files`）:

| 種類 | ファイル | サイズ | SHA-256 |
|---|---|---:|---|
| 軽量辞書 d5500 | `sw02_d5500_k1024r.dict` | 4,839,279 B | `e9569190f8b50b790be9bfccf46ed911dbe88c2bd2dec4d5a4a3addfaf4d81ec` |
| 超軽量辞書 d4750 | `sw02_d4750_k512.dict` | 2,171,528 B | `857e91b4667ad148047b41ad557d61d19a5fafe3fa2287f1c8eca6f05ba03313` |
| 高精度モデル p384 | `v3_sweetzenz-iq4wte-p384.swz` | 49,399,232 B | `adf5f65358f61770080f8c2d3d2b20847cd9379f8d92a4e65b7851cf8fe29a08` |

- 上流 Sweet IME と同じく、`data/` 直下に配置先のファイル名で置く構成です（ビルドスクリプトは `data/system-aquos.dict`・`data/zenzlite.swz` を読みます）。
- `scripts/build-aquos.sh` は `data/system-aquos.dict` と `data/zenzlite.swz` を `assets/system.dict`・`assets/zenzlite.swz` として APK に同梱します
  （初回起動時に `files/dicts/sw02_d7000_k1024r.dict` と `files/models/v3_xsmall-iq4wte-p192.swz` へコピー）。
- 任意プロファイルは APK に入れず、アプリから Hugging Face（`DTT-JP/sweet-ime-lite-assets`）を取得するか端末から読み込みます。
- `data/system.dict`（フル辞書）は任意です（上記の方法で用意します。無くても `cargo test` の該当テストはスキップされます）。
