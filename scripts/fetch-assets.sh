#!/usr/bin/env bash
# Fetches the v3 dictionary and ZenzLite model needed by scripts/build-aquos.sh
# into data/ and verifies their SHA-256 (see data/assets.json for all profiles).
#
# The binaries are not committed to git. By default:
#   - dictionaries come from Hugging Face DTT-JP/sweet-ime-lite-assets
#   - models come from their dedicated Hugging Face repository
#     (DTT-JP/zenzlite-v3-xsmall-iq4xs)
# Both repositories are in the SweetIME Lite collection:
#   https://huggingface.co/collections/dtt-jp/sweetime-lite-6b2e3657d9826b02a58eca7a
#   sw02_d7000_k1024r.dict     -> data/system-aquos.dict   (14,175,519 B)  SWDICT02
#   v3_xsmall-iq4wte-p192.swz  -> data/zenzlite.swz        (12,394,176 B)  xsmall p192
# Optional profiles downloaded from the settings screen (not fetched here):
#   sw02_d5500_k1024r.dict (4.8 MB), sw02_d4750_k512.dict (2.2 MB),
#   v3_xsmall-iq4xs-p192-imatrix-w3apf.swz (12.4 MB), v3_xsmall-q8wte-p192.swz (14.0 MB),
#   v3_sweetzenz-iq4wte-p384.swz (49.4 MB)
#   (dictionaries: DTT-JP/sweet-ime-lite-assets; models: dedicated model repos)
#
# Usage:
#   bash scripts/fetch-assets.sh                  # download from Hugging Face
#   bash scripts/fetch-assets.sh --from=DIR       # copy from a local folder instead
#   bash scripts/fetch-assets.sh --with-full-dict # also data/system.dict (86 MB, optional, for tests)
#   bash scripts/fetch-assets.sh --force          # re-fetch even when a valid file already exists
#
# Hosting switches (environment variables):
#   ASSETS_BASE_URL  base URL for dictionaries
#                    (default https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main)
#   MODEL_BASE_URL   base URL for the default model
#                    (default https://huggingface.co/DTT-JP/zenzlite-v3-xsmall-iq4xs/resolve/main)
#   The short form https://hf.co/<repo>/resolve/main works too (hf.co redirects to huggingface.co).
#   With ASSETS_BASE_URL unset, data/system.dict (--with-full-dict) falls back to the GitHub Release.
#
# Environment:
#   ASSETS_BASE_URL  alternative host base URL for dictionaries (Hugging Face, etc.)
#   MODEL_BASE_URL   alternative host base URL for the default model (Hugging Face, etc.)
#   ASSETS_REPO      owner/name of the GitHub Release repo for system.dict (default:
#                    $GITHUB_REPOSITORY, then `git remote origin`, then DTT-JP/sweet-ime-lite)
#   ASSETS_TAG       release tag that holds system.dict (default: assets-v1)
#   GITHUB_TOKEN     optional token, for a private GitHub repository
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DATA="$ROOT/data"
TAG="${ASSETS_TAG:-assets-v1}"
REPO="${ASSETS_REPO:-${GITHUB_REPOSITORY:-}}"
DEFAULT_DICT_BASE="https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main"
DEFAULT_MODEL_BASE="https://huggingface.co/DTT-JP/zenzlite-v3-xsmall-iq4xs/resolve/main"
DICT_BASE_URL="${ASSETS_BASE_URL:-$DEFAULT_DICT_BASE}"
MODEL_BASE_URL="${MODEL_BASE_URL:-$DEFAULT_MODEL_BASE}"
DICT_BASE_URL="${DICT_BASE_URL%/}"
MODEL_BASE_URL="${MODEL_BASE_URL%/}"
DEFAULT_REPO="DTT-JP/sweet-ime-lite"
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

# dest file name | asset name | SHA-256 | bytes | source (dict | model | release)
FILES=(
  "system-aquos.dict|sw02_d7000_k1024r.dict|63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff|14175519|dict"
  "zenzlite.swz|v3_xsmall-iq4wte-p192.swz|735dbca22ef4f599c6c352a70c41e6aff7462b657847a83b7b40dec572ec201f|12394176|model"
)
if [ "$WITH_FULL" = "1" ]; then
  FILES+=("system.dict|system.dict|3431e97fe8d9575f767ddc1a7888ef3c525a32deaa871d1733c489d87d781e03|86552617|release")
fi

if [ -z "$FROM" ] && [ -z "$REPO" ]; then
  origin="$(git -C "$ROOT" remote get-url origin 2>/dev/null || true)"
  if [ -n "$origin" ]; then
    REPO="$(printf '%s' "$origin" | sed -E 's#^git@github\.com:##; s#^https?://github\.com/##; s#\.git$##')"
  fi
fi
if [ -z "$FROM" ] && [ -z "$REPO" ]; then
  REPO="$DEFAULT_REPO"
fi

if [ -z "$FROM" ] && ! command -v curl >/dev/null 2>&1; then
  echo "ERROR: curl が見つかりません。--from=DIR でローカルからコピーしてください。" >&2
  exit 1
fi

mkdir -p "$DATA"

for spec in "${FILES[@]}"; do
  IFS='|' read -r dest asset sha bytes source <<< "$spec"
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
    case "$source" in
      dict)
        url="$DICT_BASE_URL/$asset"
        ;;
      model)
        url="$MODEL_BASE_URL/$asset"
        ;;
      *)
        if [ -n "${ASSETS_BASE_URL:-}" ]; then
          url="$DICT_BASE_URL/$asset"
        else
          if [ -z "$REPO" ]; then
            echo "ERROR: リポジトリが分かりません。ASSETS_REPO=owner/name を設定するか --from=DIR を使ってください。" >&2
            exit 1
          fi
          url="https://github.com/$REPO/releases/download/$TAG/$asset"
        fi
        ;;
    esac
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
      case "$source" in
        dict) echo "       ASSETS_BASE_URL ($DICT_BASE_URL) に $asset があるか確認してください（data/assets.json）。" >&2 ;;
        model) echo "       MODEL_BASE_URL ($MODEL_BASE_URL) に $asset があるか確認してください（data/assets.json）。" >&2 ;;
        *) echo "       Release '$TAG' に $asset がアップロードされているか確認してください（data/assets.json）。" >&2 ;;
      esac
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
