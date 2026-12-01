#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
sherpa_version=2.0.3
model=sherpa-onnx-streaming-zipformer-small-ctc-zh-int8-2025-04-01
workspace=$(mktemp -d)
trap 'rm -rf "$workspace"' EXIT

mkdir -p libs src/main/assets/model
if [[ ! -s libs/sherpa-onnx.aar ]]; then
    curl -fL --retry 3 "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpa_version/sherpa-onnx-$sherpa_version.aar" -o "$workspace/sherpa.aar"
    (cd "$workspace" && echo "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50  sherpa.aar" | shasum -a 256 -c -)
    mv "$workspace/sherpa.aar" libs/sherpa-onnx.aar
fi

if [[ ! -s src/main/assets/model/model.int8.onnx || ! -s src/main/assets/model/tokens.txt ]]; then
    curl -fL --retry 3 "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$model.tar.bz2" -o "$workspace/model.tar.bz2"
    (cd "$workspace" && echo "b3b309f7ce4a737195fcc6963ea19b0653a7d3401580af5ae0d3e284cbb71f0b  model.tar.bz2" | shasum -a 256 -c -)
    tar -xjf "$workspace/model.tar.bz2" -C "$workspace"
    install -m 644 "$workspace/$model/model.int8.onnx" "$workspace/$model/tokens.txt" src/main/assets/model/
fi
