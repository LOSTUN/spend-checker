#!/usr/bin/env bash
# Downloads the optional on-device AI model for the Insights summary, pinned to one revision, verifies
# checksums, and packs the zip testers copy to their phone (Insights -> "Add AI model").
#   models/llm/qwen0.5b/{model.onnx,tokenizer.json,config.json}   git-ignored
#   models/llm/spendchecker-llm-qwen0.5b.zip                         what testers import (~490 MB)
# Model: Qwen2.5-0.5B-Instruct (Apache-2.0), ONNX int8 export by onnx-community. int8 rather than q4:
# the q4 file keeps the 151k-token embedding table in fp32 and is larger (786 MB); q4f16 needs fp16 CPU kernels.
set -euo pipefail
cd "$(dirname "$0")/.."

REPO="onnx-community/Qwen2.5-0.5B-Instruct"
REV="22942cb7d7ba4cc81bb4673549ca4d4614469b5e"
OUT="models/llm/qwen0.5b"
BASE="https://huggingface.co/$REPO/resolve/$REV"
mkdir -p "$OUT"

fetch() { # $1 remote path, $2 local name
  if [ ! -f "$OUT/$2" ]; then
    echo "Downloading $1 ..."
    curl -fL --retry 3 -o "$OUT/$2.part" "$BASE/$1"
    mv "$OUT/$2.part" "$OUT/$2"
  fi
}
fetch "onnx/model_int8.onnx" "model.onnx"
fetch "tokenizer.json" "tokenizer.json"
fetch "config.json" "config.json"
(cd "$OUT" && shasum -a 256 -c "../../qwen0.5b.sha256")

# The zip carries a manifest so the app can check what it was given before trusting it.
cat > "$OUT/manifest.json" <<JSON
{
  "id": "qwen2.5-0.5b-instruct-int8",
  "source": "$REPO@$REV",
  "license": "Apache-2.0",
  "files": {
$(cd "$OUT" && for f in model.onnx tokenizer.json config.json; do printf '    "%s": "%s",\n' "$f" "$(shasum -a 256 "$f" | cut -d' ' -f1)"; done | sed '$ s/,$//')
  }
}
JSON
ZIP="models/llm/spendchecker-llm-qwen0.5b.zip"
rm -f "$ZIP"
# Stored, not deflated: the weights don't compress and the phone unpacks faster.
(cd "$OUT" && zip -q -0 "../$(basename "$ZIP")" manifest.json model.onnx tokenizer.json config.json)
ls -l "$ZIP"
echo "Model ready in $OUT; copy $ZIP to the phone and pick it in Insights."
