#!/bin/bash
set -euo pipefail
umask 077

src="$(cd "$(dirname "$0")" && pwd)"
repo="${THAIBRIDGE_REPO:-$(cd "$src/.." && pwd)}"
label="ThaiBridge 0.5 Captions Dev"
bundle_id="org.thaibridge.macos.captions-dev"
short_version="0.5.0-dev"
build_number="${THAIBRIDGE_MAC_CAPTIONS_BUILD:-12}"
# Fresh versioned output path avoids macOS tccd caching an older identity for the same path.
output="${THAIBRIDGE_MAC_CAPTIONS_OUTPUT:-$repo/artifacts/macos-0.5-captions-dev-b${build_number}}"
bundle_models=true
if [[ "${1:-}" == personal-0.5 ]]; then
  label="ThaiBridge 0.5 Personal Preview"
  bundle_id="org.thaibridge.macos.preview"
  short_version="0.5.0"
  build_number="10"
  output="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.5-personal-preview}"
  [[ ! -e "$output/$label.app" ]] || { echo "Personal preview app already exists." >&2; exit 1; }
elif [[ "${1:-}" == public-0.5.1 ]]; then
  label="ThaiBridge 0.5.1 Preview"
  bundle_id="org.thaibridge.macos.preview"
  short_version="0.5.1"
  build_number="11"
  bundle_models=false
  output="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.5.1-public-byom}"
fi
build="$output/build"
runtime="$repo/artifacts/src/typhoon-asr-inference"
bridge_src="$repo/prototype/streaming/bridge"
revision=0974c697eea4070981d3eb13adced1e06113a1d3
rust_source="$build/typhoon-$revision"
model="${THAIBRIDGE_EDGE_MODEL:-$repo/artifacts/edge-export}"
app="$output/$label.app"
staged="$build/$label.app"

test "$(uname -m)" = arm64
test "$(git -C "$runtime" rev-parse "$revision^{commit}")" = "$revision"
mkdir -p "$rust_source" "$staged/Contents/MacOS" "$staged/Contents/Resources"
if "$bundle_models"; then
  mkdir -p "$staged/Contents/Resources/Edge"
fi

if [[ ! -f "$rust_source/engine/Cargo.toml" ]]; then
  git -C "$runtime" archive "$revision" engine | tar -xf - -C "$rust_source"
fi

crate="$rust_source/engine/crates/typhoon-asr"
# Batch Edge + keywords modules (unchanged from 0.4)
cmp -s "$repo/prototype/wo002b1/native/edge.rs" "$crate/src/thaibridge_ffi.rs" ||
  cp "$repo/prototype/wo002b1/native/edge.rs" "$crate/src/thaibridge_ffi.rs"
grep -q '^mod thaibridge_ffi;$' "$crate/src/lib.rs" || printf '\nmod thaibridge_ffi;\n' >> "$crate/src/lib.rs"
cp "$repo/android/product/native/edge_keywords.rs" "$crate/src/thaibridge_keywords.rs"
grep -q '^mod thaibridge_keywords;$' "$crate/src/lib.rs" || printf '\nmod thaibridge_keywords;\n' >> "$crate/src/lib.rs"

# Streaming capture bridge module
module="$crate/src/capture_bridge"
mkdir -p "$module"
sed 's/^use typhoon_asr::/use crate::/' "$repo/prototype/streaming/adapter.rs" > "$module/adapter.rs"
cp "$bridge_src/worker.rs" "$bridge_src/ffi.rs" "$module/"
printf 'mod adapter;\nmod worker;\nmod ffi;\n' > "$module/mod.rs"
grep -q '^mod capture_bridge;$' "$crate/src/lib.rs" || printf '\nmod capture_bridge;\n' >> "$crate/src/lib.rs"
if ! grep -q '^sha2 = ' "$crate/Cargo.toml"; then
  sed -i '' '/^\[dependencies\]/a\
sha2 = "=0.11.0"
' "$crate/Cargo.toml"
fi

if "$bundle_models"; then
  bash "$repo/android/product/native/stage-keyword-verifiers.sh" "$runtime" "$staged/Contents/Resources/EdgeKeywords"
fi

# Merge already-cached entries into an isolated Cargo home without modifying either cache.
cargo_home="$build/cargo-home"
mkdir -p "$cargo_home"
python3 - "$cargo_home" "$repo/artifacts/cargo-home" "$HOME/.cargo" <<'PY'
import os
import sys
from pathlib import Path
dst, *caches = map(Path, sys.argv[1:])
for cache in caches:
    for folder in ("cache", "index"):
        base = cache / "registry" / folder
        if not base.exists():
            continue
        for directory, _, files in os.walk(base):
            rel = Path(directory).relative_to(base)
            out = dst / "registry" / folder / rel
            out.mkdir(parents=True, exist_ok=True)
            for name in files:
                target = out / name
                if not target.exists():
                    source = Path(directory) / name
                    target.symlink_to(source)
PY

sdk="$(xcrun --sdk macosx --show-sdk-path)"
xcrun clang -O2 -arch arm64 -mmacosx-version-min=15.0 -Wall -Wextra -Werror \
  -c "$repo/shared/audio/vad.c" -o "$build/vad.o"
xcrun ar rcs "$build/libthaibridge_stream_vad.a" "$build/vad.o"

# Cargo accepts the unit separator so a checkout path can include spaces.
remap_flags=$(printf '%s\037%s\037%s\037%s' \
  --remap-path-prefix "$cargo_home=./cargo" --remap-path-prefix "$repo=./thaibridge")
CARGO_ENCODED_RUSTFLAGS="$remap_flags" CARGO_HOME="$cargo_home" CARGO_TARGET_DIR="$build/rust" \
  cargo rustc --manifest-path "$rust_source/engine/Cargo.toml" --release --offline \
    --no-default-features --target aarch64-apple-darwin -p typhoon-asr --lib --crate-type staticlib -j 4 \
    -- -L "native=$build"

# Verify pre-existing upstream dependency checksums remain unchanged.
"${PYTHON3:-python3}" - "$runtime" "$revision" "$rust_source/engine/Cargo.lock" <<'PYLOCK'
import pathlib
import subprocess
import sys
import tomllib

upstream, revision, lock_path = sys.argv[1:]
old = tomllib.loads(subprocess.check_output(
    ["git", "-C", upstream, "show", f"{revision}:engine/Cargo.lock"], text=True))
new = tomllib.loads(pathlib.Path(lock_path).read_text())
resolved = {(p["name"], p["version"]): p for p in new["package"]}
for package in old["package"]:
    if package.get("source"):
        current = resolved[(package["name"], package["version"])]
        assert current.get("checksum") == package.get("checksum"), package["name"]
PYLOCK

printf '#include "%s"\n#include "%s"\n' "$src/Bridge.h" "$bridge_src/bridge.h" > "$build/combined-bridge.h"

xcrun swiftc -O -swift-version 5 -target arm64-apple-macos15.0 -sdk "$sdk" \
  -D THAIBRIDGE_STREAMING \
  -file-prefix-map "$repo=./thaibridge" -module-cache-path "$build/swift-cache" \
  -import-objc-header "$build/combined-bridge.h" \
  "$src"/Sources/*.swift "$bridge_src/StreamingCapture.swift" "$bridge_src/MacStreamingSession.swift" \
  "$build/vad.o" "$build/rust/aarch64-apple-darwin/release/libtyphoon_asr.a" \
  -framework Accelerate -framework Carbon -framework ScreenCaptureKit \
  -o "$staged/Contents/MacOS/ThaiBridge"

xcrun strip -S "$staged/Contents/MacOS/ThaiBridge"

cp "$src/Info.plist" "$staged/Contents/Info.plist"
plutil -replace CFBundleIdentifier -string "$bundle_id" "$staged/Contents/Info.plist"
plutil -replace CFBundleShortVersionString -string "$short_version" "$staged/Contents/Info.plist"
plutil -replace CFBundleVersion -string "$build_number" "$staged/Contents/Info.plist"
plutil -replace CFBundleDisplayName -string "$label" "$staged/Contents/Info.plist"
plutil -replace CFBundleName -string "$label" "$staged/Contents/Info.plist"
plutil -replace NSScreenCaptureUsageDescription -string "$label uses ScreenCaptureKit to transcribe audio from the application you select. Live captions stay temporary in memory unless saved." "$staged/Contents/Info.plist"
plutil -replace NSAudioCaptureUsageDescription -string "$label captures digital audio from the selected application for offline transcription." "$staged/Contents/Info.plist"
cp "$repo/licenses/THIRD-PARTY-NOTICES.txt" "$repo/licenses/RUST-STANDARD-LIBRARY.html" "$staged/Contents/Resources/"
cp "$runtime/LICENSE" "$staged/Contents/Resources/Typhoon-Rust-LICENSE.txt"
if "$bundle_models"; then
  for name in config.json model.safetensors tokenizer.json vocab.json; do
    cp "$model/$name" "$staged/Contents/Resources/Edge/$name"
  done
fi
xcrun swift -module-cache-path "$build/swift-cache" "$src/make-icon.swift" "$staged/Contents/Resources/ThaiBridge.icns"
codesign --force --sign - "$staged"
codesign --verify --strict "$staged"

if [[ -d "$app" ]]; then
  backup="$build/previous-$(date '+%Y%m%d%H%M%S')-$$.app"
  mv "$app" "$backup"
fi
mv "$staged" "$app"
printf 'Built %s\n' "$app"
