#!/usr/bin/env bash
# Downloads the official all-MiniLM-L6-v2 int8 ONNX model + vocab, pinned to one revision,
# and verifies checksums. Output: models/minilm/{model.onnx,vocab.txt} (git-ignored).
set -euo pipefail
cd "$(dirname "$0")/.."

REPO="sentence-transformers/all-MiniLM-L6-v2"
REV="1110a243fdf4706b3f48f1d95db1a4f5529b4d41"
BASE="https://huggingface.co/$REPO/resolve/$REV"
OUT="models/minilm"
mkdir -p "$OUT"

fetch() { # $1 remote path, $2 local name
  if [ ! -f "$OUT/$2" ]; then
    echo "Downloading $1 ..."
    curl -fL --retry 3 -o "$OUT/$2.part" "$BASE/$1"
    mv "$OUT/$2.part" "$OUT/$2"
  fi
}
fetch "onnx/model_qint8_arm64.onnx" "model.onnx"
fetch "vocab.txt" "vocab.txt"

# Checksums: model.onnx matches the LFS sha256 Hugging Face publishes for this revision;
# vocab.txt matches its git blob id, and both sha256 values are pinned in models/minilm.sha256.
(cd "$OUT" && shasum -a 256 -c ../minilm.sha256)
[ "$(git hash-object "$OUT/vocab.txt")" = "fb140275c155a9c7c5a3b3e0e77a9e839594a938" ] || { echo "vocab.txt blob id mismatch"; exit 1; }
echo "Model ready in $OUT"
