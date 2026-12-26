#!/bin/bash
set -euo pipefail

src="$(cd "$(dirname "$0")" && pwd)"
repo="${THAIBRIDGE_REPO:-$(cd "$src/.." && pwd)}"
output="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.3.0-preview.1}"
build="$output/build"
runtime="$repo/artifacts/src/typhoon-asr-inference"
revision=0974c697eea4070981d3eb13adced1e06113a1d3
rust_source="$build/typhoon-$revision"
model="${THAIBRIDGE_EDGE_MODEL:-$repo/artifacts/edge-export}"
app="$output/ThaiBridge 0.3.0 Preview 1.app"
staged="$build/ThaiBridge 0.3.0 Preview 1.app"

test "$(uname -m)" = arm64
test "$(git -C "$runtime" rev-parse "$revision^{commit}")" = "$revision"
mkdir -p "$rust_source" "$staged/Contents/MacOS" "$staged/Contents/Resources/Edge"
if [[ ! -f "$rust_source/engine/Cargo.toml" ]]; then
  git -C "$runtime" archive "$revision" engine | tar -xf - -C "$rust_source"
fi
crate="$rust_source/engine/crates/typhoon-asr"
cmp -s "$repo/prototype/wo002b1/native/edge.rs" "$crate/src/thaibridge_ffi.rs" ||
  cp "$repo/prototype/wo002b1/native/edge.rs" "$crate/src/thaibridge_ffi.rs"
grep -q '^mod thaibridge_ffi;$' "$crate/src/lib.rs" || printf '\nmod thaibridge_ffi;\n' >> "$crate/src/lib.rs"
cargo_cache=${THAIBRIDGE_CARGO_HOME:-$repo/artifacts/cargo-home}
# Cargo accepts the unit separator so a checkout path can include spaces.
remap_flags=$(printf '%s\037%s\037%s\037%s' \
  --remap-path-prefix "$cargo_cache=./cargo" --remap-path-prefix "$repo=./thaibridge")
CARGO_ENCODED_RUSTFLAGS="$remap_flags" CARGO_HOME="$cargo_cache" CARGO_TARGET_DIR="$build/rust" \
  cargo rustc --manifest-path "$crate/Cargo.toml" --release --locked --offline \
    --no-default-features --target aarch64-apple-darwin --lib --crate-type staticlib -j 4

sdk="$(xcrun --sdk macosx --show-sdk-path)"
xcrun swiftc -O -swift-version 5 -target arm64-apple-macos15.0 -sdk "$sdk" \
  -file-prefix-map "$repo=./thaibridge" -module-cache-path "$build/swift-cache" \
  -import-objc-header "$src/Bridge.h" "$src"/Sources/*.swift \
  "$build/rust/aarch64-apple-darwin/release/libtyphoon_asr.a" \
  -framework Accelerate -framework Carbon -framework ScreenCaptureKit -o "$staged/Contents/MacOS/ThaiBridge"

strip -S "$staged/Contents/MacOS/ThaiBridge"

cp "$src/Info.plist" "$staged/Contents/Info.plist"
cp "$repo/licenses/THIRD-PARTY-NOTICES.txt" "$repo/licenses/RUST-STANDARD-LIBRARY.html" "$staged/Contents/Resources/"
cp "$runtime/LICENSE" "$staged/Contents/Resources/Typhoon-Rust-LICENSE.txt"
for name in config.json model.safetensors tokenizer.json vocab.json; do
  cp "$model/$name" "$staged/Contents/Resources/Edge/$name"
done
xcrun swift -module-cache-path "$build/swift-cache" "$src/make-icon.swift" "$staged/Contents/Resources/ThaiBridge.icns"
codesign --force --sign - "$staged"
codesign --verify --strict "$staged"
# Keep the previous runnable app until the replacement compiles and verifies.
if [[ -d "$app" ]]; then
  backup="$build/previous-$(date '+%Y%m%d%H%M%S')-$$.app"
  mv "$app" "$backup"
fi
mv "$staged" "$app"
printf 'Built %s\n' "$app"
