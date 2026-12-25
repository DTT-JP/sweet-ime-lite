#!/usr/bin/env bash
# Fetches the v3 dictionary and ZenzLite model needed by scripts/build-aquos.sh
# into data/ and verifies their SHA-256 (see data/assets.json for all profiles).
#
# The binaries are not committed to git. By default they are fetched from
# Hugging Face DTT-JP/sweet-ime-lite-assets; ASSETS_BASE_URL can select another
# compatible host. Optional profiles for the in-app 「辞書・モデル切替」 screen:
#   sw02_d7000_k1024r.dict     -> data/system-aquos.dict   (14,175,519 B)  SWDICT02
#   v3_xsmall-iq4wte-p192.swz  -> data/zenzlite.swz        (12,394,176 B)  xsmall p192
# Optional profiles downloaded from the settings screen (not fetched here):
#   sw02_d5500_k1024r.dict (4.8 MB), sw02_d4750_k512.dict (2.2 MB),
#   v3_sweetzenz-iq4wte-p384.swz (49.4 MB)
#
# Usage:
#   bash scripts/fetch-assets.sh                  # download from Hugging Face
#   bash scripts/fetch-assets.sh --from=DIR       # copy from a local folder instead
#   bash scripts/fetch-assets.sh --with-full-dict # also data/system.dict; requires a local file or ASSETS_FULL_DICT_URL
#   bash scripts/fetch-assets.sh --force          # re-fetch even when a valid file already exists
#
# Hosting switch (one environment variable; optional because Hugging Face is the default):
#   ASSETS_BASE_URL=https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main \
#     bash scripts/fetch-assets.sh
#   A GitHub Release can also be used by setting ASSETS_BASE_URL to its download URL,
#   e.g. https://github.com/DTT-JP/sweet-ime-lite/releases/download/assets-v3.
#   https://hf.co/DTT-JP/sweet-ime-lite-assets/resolve/main also works (curl -L follows it).
#
# Environment:
#   ASSETS_BASE_URL  host base URL (default: Hugging Face)
#   ASSETS_FULL_DICT_URL  direct URL for optional system.dict (not on the default host)
#   GITHUB_TOKEN     optional token, for a private GitHub repository
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DATA="$ROOT/data"
BASE_URL="${ASSETS_BASE_URL:-https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main}"
BASE_URL="${BASE_URL%/}"
FULL_DICT_URL="${ASSETS_FULL_DICT_URL:-}"
FROM=""
WITH_FULL=0
FORCE=0

usage() {
  awk 'NR == 1 { next } /^#/ { sub(/^# ?/, ""); print; next } { exit }' "$0"
}

while [ $# -gt 0 ]; do
  case "$1" in
    --from) FROM="${2:-}"; shift 2 ;;
    --from=*) FROM="${1#--from=}"; shift ;;
    --with-full-dict) WITH_FULL=1; shift ;;
    --force) FORCE=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown argument: $1 (try --help)" >&2; exit 2 ;;
  esac
done

if [ -n "$FROM" ] && [ ! -d "$FROM" ]; then
  echo "ERROR: --from のフォルダが見つかりません: $FROM" >&2
  exit 1
fi

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    python3 -c 'import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$1"
  fi
}

# destination file name | hosted asset name | SHA-256 | bytes
FILES=(
  "system-aquos.dict|sw02_d7000_k1024r.dict|63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff|14175519"
  "zenzlite.swz|v3_xsmall-iq4wte-p192.swz|735dbca22ef4f599c6c352a70c41e6aff7462b657847a83b7b40dec572ec201f|12394176"
)
if [ "$WITH_FULL" = "1" ]; then
  if [ -z "$FROM" ] && [ -z "$FULL_DICT_URL" ]; then
    full_dict_sha=""
    if [ "$FORCE" != "1" ] && [ -f "$DATA/system.dict" ]; then
      full_dict_sha="$(sha256_of "$DATA/system.dict")"
    fi
    if [ "$full_dict_sha" != "3431e97fe8d9575f767ddc1a7888ef3c525a32deaa871d1733c489d87d781e03" ]; then
      echo "ERROR: --with-full-dict requires a verified data/system.dict or ASSETS_FULL_DICT_URL; the default host does not provide system.dict." >&2
      exit 1
    fi
  fi
  FILES+=("system.dict|system.dict|3431e97fe8d9575f767ddc1a7888ef3c525a32deaa871d1733c489d87d781e03|86552617")
fi

if [ -z "$FROM" ] && ! command -v curl >/dev/null 2>&1; then
  echo "ERROR: curl が見つかりません。--from=DIR でローカルからコピーしてください。" >&2
  exit 1
fi

mkdir -p "$DATA"

for spec in "${FILES[@]}"; do
  IFS='|' read -r dest asset sha bytes <<< "$spec"
  target="$DATA/$dest"

  if [ -f "$target" ] && [ "$FORCE" != "1" ]; then
    got="$(sha256_of "$target")"
    if [ "$got" = "$sha" ]; then
      echo "OK (already present): data/$dest"
      continue
    fi
    echo "WARN: data/$dest の SHA-256 が違うため取得し直します ($got)"
  fi

  rm -f "$target.part"
  if [ -n "$FROM" ]; then
    src=""
    for cand in "$FROM/$asset" "$FROM/$dest"; do
      if [ -f "$cand" ]; then src="$cand"; break; fi
    done
    if [ -z "$src" ]; then
      echo "ERROR: $FROM に $asset（または $dest）がありません。" >&2
      exit 1
    fi
    echo "Copying $src"
    cp "$src" "$target.part"
  else
    if [ "$dest" = "system.dict" ] && [ -n "$FULL_DICT_URL" ]; then
      url="$FULL_DICT_URL"
    else
      url="$BASE_URL/$asset"
    fi
    echo "Downloading $url"
    auth=()
    case "$url" in
      https://github.com/*|https://api.github.com/*)
        if [ -n "${GITHUB_TOKEN:-}" ]; then
          auth=(-H "Authorization: Bearer $GITHUB_TOKEN")
        fi
        ;;
    esac
    if ! curl -fsSL --retry 3 --retry-delay 2 --proto '=https' "${auth[@]}" -o "$target.part" "$url"; then
      rm -f "$target.part"
      echo "ERROR: ダウンロードに失敗しました: $url" >&2
      echo "       ダウンロード元URLに $asset があるか確認してください（data/assets.json）。" >&2
      exit 1
    fi
  fi

  got="$(sha256_of "$target.part")"
  if [ "$got" != "$sha" ]; then
    rm -f "$target.part"
    echo "ERROR: $asset の SHA-256 が一致しません: got $got, expected $sha" >&2
    exit 1
  fi
  sz="$(wc -c < "$target.part" | tr -d ' ')"
  if [ "$sz" != "$bytes" ]; then
    rm -f "$target.part"
    echo "ERROR: $asset のサイズが一致しません: got $sz, expected $bytes" >&2
    exit 1
  fi
  mv "$target.part" "$target"
  echo "OK: data/$dest <- $asset ($sz bytes, sha256 ${sha:0:8}...)"
done

echo "Assets ready in $DATA"
