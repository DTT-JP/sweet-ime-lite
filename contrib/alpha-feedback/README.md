# Conversion data feedback

Builds made with `SWEET_IME_ALPHA_FEEDBACK_URL` offer **変換データの提供** in the
settings on Windows, Linux (fcitx5), and Android. It is off by default. The
user reads the notice and the [privacy policy](../../PRIVACY.md) and
explicitly consents before any conversions are collected. No invitation is
needed, and stable releases can collect too.

The client batches up to 32 records per process, at roughly one-minute
intervals. A record contains the kana reading and confirmed text, with the
first candidate when the user selected a different candidate in the same
composition. The batch includes the build version and the privacy policy
version the user consented to. It contains no surrounding text, raw
keystrokes, app names, installation IDs, or device identifiers. Fields with
missing, unknown, or sensitive scopes are excluded. Records containing Latin
letters, digits, or control characters are discarded. Japanese text can
still contain personal information.

Unsent data is held in memory and can be lost when the app exits or an
upload fails. The client checks that consent is unchanged before each
upload. Revoking consent stops future collection and uploads. Requests
already in flight and data already received cannot be recalled.

## Privacy policy versions

The client stores the policy version with the consent and sends it with
each batch. When `PRIVACY.md` changes in a way users must agree to, bump
`POLICY_VERSION` in `crates/engine/src/alpha_feedback.rs`. Clients then stop
sending until the user consents again. Add the new version to `POLICIES` in
`worker.mjs` and deploy the Worker before releasing the client. Remove an old
version from `POLICIES` only when no supported release sends it.

## Abuse

Anyone can send a batch, because the client holds no secret. The Worker
limits each IP address to 20 requests a minute and accepts only the
validated fields. It uses the IP address only for that limit and does not
store it. Expect some junk in the data, and filter it before training.

## Deploy

Create a dedicated private R2 bucket, set its expiration, and deploy the
Worker from this directory. Keep public bucket access and request logging
disabled.

```sh
npx wrangler r2 bucket create sweet-ime-alpha-feedback
npx wrangler r2 bucket lifecycle add sweet-ime-alpha-feedback expire-feedback-v2 v2/ --expire-days 30
npx wrangler deploy
```

Set the GitHub repository variable `SWEET_IME_ALPHA_FEEDBACK_URL` to the
Worker's HTTPS URL plus `/v1/batches`. For a local build, set the same
environment variable before building `sweet-settings`, `sweet-tsf`, the
fcitx5 addon, or the APK. Without an endpoint, the option is hidden.

The Worker accepts POST requests and provides no read API. It stores
validated JSON under `v2/` in R2. View or download the batches through
authenticated Cloudflare account access. The R2 configuration and retention
rule must be active before distributing an enabled build.
