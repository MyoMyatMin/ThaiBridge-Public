#!/bin/bash
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$src/.." && pwd)
batch=${THAIBRIDGE_EDGE_MODEL:-"$repo/artifacts/edge-export"}
stream=${THAIBRIDGE_STREAMING_MODEL:-"$repo/artifacts/wo006-streaming/edge-streaming-f32"}
verifiers=${THAIBRIDGE_VERIFIER_DIR:-"$repo/artifacts/src/typhoon-asr-inference/models/typhoon-asr-edge"}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
xcrun clang -c "$src/Tests/unused-asr.c" -o "$work/unused-asr.o"
xcrun swiftc -swift-version 5 -module-cache-path "$work/modules" -import-objc-header "$src/Bridge.h" \
  "$src/Sources/Storage.swift" "$src/Tests/ByomModelTests.swift" "$work/unused-asr.o" -o "$work/byom-tests"
if [[ -f "$verifiers/kws_verifier.json" ]]; then
  "$work/byom-tests" "$batch" "$stream" "$verifiers"
else
  "$work/byom-tests" "$batch" "$stream"
fi
