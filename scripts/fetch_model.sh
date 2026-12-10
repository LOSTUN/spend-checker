#!/usr/bin/env bash
# Downloads the on-device embedding models, each pinned to one revision, and verifies checksums.
#   models/bge-small/{model.onnx,vocab.txt}  BAAI/bge-small-en-v1.5 int8 (MIT) — shipped in the APK
#   models/minilm/{model.onnx,vocab.txt}     all-MiniLM-L6-v2 int8 (Apache-2.0) — previous model, eval only
# Both folders are git-ignored. Both models use the same uncased BERT vocab.txt (git blob fb140275).
set -euo pipefail
cd "$(dirname "$0")/.."

fetch() { # $1 base url, $2 remote path, $3 out dir, $4 local name
  if [ ! -f "$3/$4" ]; then
    echo "Downloading $2 ..."
    curl -fL --retry 3 -o "$3/$4.part" "$1/$2"
    mv "$3/$4.part" "$3/$4"
  fi
}

model() { # $1 repo, $2 revision, $3 onnx path, $4 out dir (models/<name>), checksums in models/<name>.sha256
  local base="https://huggingface.co/$1/resolve/$2"
  mkdir -p "$4"
  fetch "$base" "$3" "$4" "model.onnx"
  fetch "$base" "vocab.txt" "$4" "vocab.txt"
  # model.onnx: the LFS sha256 Hugging Face publishes for this revision; vocab.txt: pinned sha256 + git blob id.
  (cd "$4" && shasum -a 256 -c "../$(basename "$4").sha256")
  [ "$(git hash-object "$4/vocab.txt")" = "fb140275c155a9c7c5a3b3e0e77a9e839594a938" ] || { echo "$4/vocab.txt blob id mismatch"; exit 1; }
  echo "Model ready in $4"
}

model "Xenova/bge-small-en-v1.5" "ea104dacec62c0de699686887e3f920caeb4f3e3" "onnx/model_quantized.onnx" "models/bge-small"
model "sentence-transformers/all-MiniLM-L6-v2" "1110a243fdf4706b3f48f1d95db1a4f5529b4d41" "onnx/model_qint8_arm64.onnx" "models/minilm"
