#!/bin/bash
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
xcrun clang -c "$src/Tests/unused-asr.c" -o "$work/unused-asr.o"
xcrun swiftc -swift-version 5 -target arm64-apple-macos15.0 -module-cache-path "$work/modules" \
  -import-objc-header "$src/Bridge.h" \
  "$src/Sources/Storage.swift" "$src/Sources/Vocabulary.swift" "$src/Tests/VocabularyTests.swift" \
  "$work/unused-asr.o" -o "$work/vocab-tests"
"$work/vocab-tests"
