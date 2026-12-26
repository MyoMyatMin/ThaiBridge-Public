#!/bin/bash
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$src/.." && pwd)
native=${THAIBRIDGE_MAC_EDGE_LIB:-"$repo/artifacts/macos-0.4-development/build/rust/aarch64-apple-darwin/release/libtyphoon_asr.a"}
model=${THAIBRIDGE_EDGE_MODEL:-"$repo/artifacts/edge-export"}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
xcrun clang -O2 -arch arm64 -mmacosx-version-min=15.0 -c "$repo/shared/audio/vad.c" -o "$tmp/vad.o"
xcrun swiftc -swift-version 5 -target arm64-apple-macos15.0 -module-cache-path "$tmp/modules" \
  -import-objc-header "$src/Bridge.h" "$src/Sources/Storage.swift" "$src/Sources/Capture.swift" \
  "$src/Tests/VadCaptureTests.swift" "$tmp/vad.o" "$native" -framework Accelerate -framework ScreenCaptureKit \
  -o "$tmp/vad-tests"
"$tmp/vad-tests" "$model"
