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

# Verify existing artifacts as well as fresh downloads before any build can reuse them.
verify_sha256() {
    local artifact_path="$1"
    local expected_sha256="$2"
    local actual_sha256
    actual_sha256=$(shasum -a 256 "$artifact_path" | cut -d ' ' -f 1)
    if [[ "$actual_sha256" != "$expected_sha256" ]]; then
        echo "Checksum mismatch: $artifact_path" >&2
        return 1
    fi
}
verify_sha256 libs/sherpa-onnx.aar 4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50
verify_sha256 src/main/assets/model/model.int8.onnx 68c9c943840f7d9cf3e8a4970ba50f404feb5277f611fa82b7e72267786fa84a
verify_sha256 src/main/assets/model/tokens.txt 6fed8c6c248516f38e7faa19404b57413e8ce259f1cbc1fa4aebc86eac32fdfd
