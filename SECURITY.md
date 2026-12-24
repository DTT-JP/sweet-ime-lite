# Security policy — SweetIME Lite

SweetIME Lite は、オフライン日本語入力（IME）[Sweet IME](https://github.com/frost-1256/sweet-ime)（MIT）の
AQUOSケータイ3（Android 8.1 / API 27 / `armeabi-v7a`）向け fork です。
このリポジトリのセキュリティ報告は **`DTT-JP/sweet-ime-lite`** 宛てにお願いします。

## Supported versions

Security fixes go into `main` and ship in stable or pre-release builds from
that branch. Older releases may not receive fixes.

## Reporting a vulnerability

Please report privately through GitHub Security Advisories:

https://github.com/DTT-JP/sweet-ime-lite/security/advisories/new

Do not open a public issue for an unfixed vulnerability. Include the version,
the device/OS, and reproduction steps. We aim to acknowledge within 7 days.

## Verifying a release

この fork のリリース（`.github/workflows/release.yml`）は、タグ `v*` ごとに次のファイルを GitHub Releases へ公開します:

- `SweetIME-Android.apk` — リリース用キーストア（Secrets の `KEYSTORE_BASE64`）で署名した APK
- `SweetIME-Lite-<version>-armv7a.zip` — 上記 APK を 1 つ入れた ZIP
- `SHA256SUMS.txt` — APK と ZIP の SHA-256 一覧

取得したファイルは手元で照合できます:

```sh
sha256sum -c SHA256SUMS.txt
```

APK の署名証明書は `apksigner` で確認できます（証明書 SHA-256 の先頭は `d241696d…`、末尾 `…0d5b`）:

```sh
apksigner verify --verbose --print-certs SweetIME-Android.apk
```

### 上流 Sweet IME の署名（参考）

デスクトップ版の上流 Sweet IME は、`SHA256SUMS` に対して P-384 ECDSA（`SHA256SUMS.p384`）、
ML-DSA-65（`SHA256SUMS.mldsa`）、Ed25519（`SHA256SUMS.sig`）の署名と Sigstore bundle、
GitHub build provenance attestation を公開しています。この fork の CI は Android 版のみをビルドするため、
上流の署名鍵・attestation は使用していません。上流の手順は上流リポジトリ
（`frost-1256/sweet-ime`）の `SECURITY.md` を参照してください。

## Signing keys

リポジトリに同梱する `crates/sign`（`sweet-sign`）は、上流と同じ鍵ユーティリティです。
この fork の Android リリースでは次の 4 つの Secrets を使います（詳細は [`docs/SECRETS_SETUP.md`](docs/SECRETS_SETUP.md)）:

| Secret 名 | 内容 |
|---|---|
| `KEYSTORE_BASE64` | `aquos3.keystore` を Base64 にした文字列 |
| `KEYSTORE_PASSWORD` | キーストアのパスワード |
| `KEY_ALIAS` | キーのエイリアス（`sweetaquos3`） |
| `KEY_PASSWORD` | キーのパスワード |

**`aquos3.keystore`・`keystore.b64`・秘密鍵は絶対にコミットしないでください**（`.gitignore` 済み）。

### 鍵ユーティリティ（`sweet-sign`）

```sh
# P-384
cargo run --locked -p sweet-sign -- p384-keygen p384.key p384.pub
cargo run --locked -p sweet-sign -- p384-sign p384.key SHA256SUMS SHA256SUMS.p384
cargo run --locked -p sweet-sign -- p384-verify p384.pub SHA256SUMS SHA256SUMS.p384

# ML-DSA-65
cargo run --locked -p sweet-sign -- keygen mldsa.seed mldsa.pub
cargo run --locked -p sweet-sign -- sign mldsa.seed SHA256SUMS SHA256SUMS.mldsa
cargo run --locked -p sweet-sign -- verify mldsa.pub SHA256SUMS SHA256SUMS.mldsa

# Legacy Ed25519
openssl genpkey -algorithm ED25519 -out sweet-ime-signing.pem
openssl pkey -in sweet-ime-signing.pem -pubout -outform DER | tail -c 32 | base64 -w0
openssl pkeyutl -sign -rawin -inkey sweet-ime-signing.pem -in SHA256SUMS -out SHA256SUMS.sig.bin
base64 -w0 SHA256SUMS.sig.bin > SHA256SUMS.sig
```

The ML-DSA implementation is libcrux, whose field arithmetic, NTT polynomial
arithmetic and serialization are formally verified with hax/F*. Keep the
private keys offline or in protected secrets, and rotate a key if it may have
leaked.

## Limits without paid code-signing certificates

Android リリースは APK 自身のリリース署名（`apksigner`）と `SHA256SUMS.txt` が信頼の起点です。
Windows Authenticode と Apple Developer ID / notarization はこの fork では使用していません
（上流のデスクトップ版の記載を引き継いでいます）。
