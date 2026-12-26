#!/bin/bash
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/../../.." && pwd)
source="$root/prototype/streaming/bridge"
work="$root/artifacts/wo006-streaming/capture-bridge"
mkdir -p "$work"
receipt=$(mktemp -d "$work/receipt.XXXXXX")
runtime="$work/runtime"
revision=0974c697eea4070981d3eb13adced1e06113a1d3
if [[ ! -d "$runtime/engine" ]]; then
    mkdir -p "$runtime"
    git -C "$root/artifacts/src/typhoon-asr-inference" archive "$revision" engine | tar -xf - -C "$runtime"
fi
crate="$runtime/engine/crates/typhoon-asr"
module="$crate/src/capture_bridge"
mkdir -p "$module"
sed 's/^use typhoon_asr::/use crate::/' "$root/prototype/streaming/adapter.rs" > "$module/adapter.rs"
cp "$source/worker.rs" "$source/ffi.rs" "$module/"
printf 'mod adapter;\nmod worker;\nmod ffi;\n#[cfg(test)]\nmod tests;\n' > "$module/mod.rs"
cp "$source/tests.rs" "$module/tests.rs"
grep -q '^mod capture_bridge;$' "$crate/src/lib.rs" || printf '\nmod capture_bridge;\n' >> "$crate/src/lib.rs"
if ! grep -q '^sha2 = ' "$crate/Cargo.toml"; then
    sed -i '' '/^\[dependencies\]/a\
sha2 = "=0.11.0"
' "$crate/Cargo.toml"
fi

# Merge already-cached entries into an isolated Cargo home without modifying either cache.
export CARGO_HOME="$work/cargo-home"
python3 - "$CARGO_HOME" "$root/artifacts/cargo-home" "$HOME/.cargo" <<'PY'
import os
import sys
from pathlib import Path
dst, *caches = map(Path, sys.argv[1:])
for cache in caches:
    for folder in ("cache", "index"):
        base = cache / "registry" / folder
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
export CARGO_TARGET_DIR="$work/target"
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
ndk="$sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin"
manifest="$runtime/engine/Cargo.toml"
build=(cargo rustc --manifest-path "$manifest" --offline --release --no-default-features -p typhoon-asr --lib --crate-type staticlib -j 4)

mkdir -p "$receipt/android" "$receipt/macos"
linker="$ndk/aarch64-linux-android28-clang"
"$linker" -O2 -fPIC -Wall -Wextra -Werror -c "$root/shared/audio/vad.c" -o "$receipt/android/vad.o"
"$ndk/llvm-ar" rcs "$receipt/android/libthaibridge_stream_vad.a" "$receipt/android/vad.o"
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$linker" "${build[@]}" --target aarch64-linux-android -- -L "native=$receipt/android"
"${PYTHON3:-python3}" - "$root/artifacts/src/typhoon-asr-inference" "$revision" "$runtime/engine/Cargo.lock" <<'PYLOCK'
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
"$linker" -shared -fPIC -Wall -Wextra -Werror -Wl,--no-undefined,--exclude-libs,ALL,-z,max-page-size=16384 \
    -I"$source" "$source/jni.c" "$CARGO_TARGET_DIR/aarch64-linux-android/release/libtyphoon_asr.a" \
    -ldl -lm -llog -o "$receipt/android/libthaibridge_capture_dev.so"
"$ndk/llvm-readelf" -h -s "$receipt/android/libthaibridge_capture_dev.so" > "$receipt/android/elf.txt"
grep -q 'Machine:.*AArch64' "$receipt/android/elf.txt"
"$ndk/llvm-nm" -D "$receipt/android/libthaibridge_capture_dev.so" > "$receipt/android/symbols.txt"
grep -q 'Java_org_thaibridge_dev_streaming_StreamingCapture_offerNative' "$receipt/android/symbols.txt"
grep -q 'Java_org_thaibridge_dev_streaming_StreamingCapture_ingestNative' "$receipt/android/symbols.txt"

studio=${THAIBRIDGE_ANDROID_STUDIO:-/Applications/Android Studio.app/Contents}
java="${JAVA_HOME:-$studio/jbr/Contents/Home}/bin/java"
kotlin="$studio/plugins/Kotlin/kotlinc"
"$java" -cp "$kotlin/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -kotlin-home "$kotlin" \
    -no-reflect -jvm-target 1.8 -classpath "$sdk/platforms/android-34/android.jar" \
    -d "$receipt/android/bindings.jar" "$source/StreamingCapture.kt" "$source/AndroidStreamingSession.kt" \
    "$root/prototype/wo002b1/src/Edge.kt" "$root"/android/product/core/*.kt \
    "$root/android/product/src/Microphone.kt" "$root/android/product/src/Product.kt"

xcrun clang -arch arm64 -mmacosx-version-min=15.0 -O2 -Wall -Wextra -Werror \
    -c "$root/shared/audio/vad.c" -o "$receipt/macos/vad.o"
xcrun ar rcs "$receipt/macos/libthaibridge_stream_vad.a" "$receipt/macos/vad.o"
"${build[@]}" --locked --target aarch64-apple-darwin -- -L "native=$receipt/macos"
printf '#include "%s"\n#include "%s"\n' "$root/macos/Bridge.h" "$source/bridge.h" > "$receipt/macos/check-bridge.h"
xcrun swiftc -swift-version 5 -target arm64-apple-macos15.0 -module-cache-path "$receipt/swift-cache" \
    -import-objc-header "$root/macos/Bridge.h" -typecheck "$root"/macos/Sources/*.swift
xcrun clang -arch arm64 -mmacosx-version-min=15.0 -c "$root/macos/Tests/unused-asr.c" -o "$receipt/macos/unused-asr.o"
xcrun swiftc -swift-version 5 -target arm64-apple-macos15.0 -module-cache-path "$receipt/swift-cache" \
    -import-objc-header "$receipt/macos/check-bridge.h" "$source/StreamingCapture.swift" "$source/Smoke.swift" \
    "$source/MacStreamingSession.swift" "$root/macos/Sources/Capture.swift" "$root/macos/Sources/Storage.swift" \
    "$receipt/macos/unused-asr.o" \
    "$CARGO_TARGET_DIR/aarch64-apple-darwin/release/libtyphoon_asr.a" \
    -framework Accelerate -framework ScreenCaptureKit -o "$receipt/macos/smoke"
env -u TYPHOON_ATT_CONTEXT TYPHOON_PATCH=off "$receipt/macos/smoke" "$root/artifacts/wo006-streaming/edge-streaming-f32" \
    | tee "$receipt/macos/smoke.txt"
cp "$source/tests.rs" "$module/tests.rs"
RUSTFLAGS="-Lnative=$receipt/macos" cargo test --manifest-path "$manifest" --offline --locked \
    --target aarch64-apple-darwin --no-default-features -p typhoon-asr --lib capture_bridge::tests -j 4 \
    | tee "$receipt/macos/queue-tests.txt"
printf 'Evidence directory %s\n' "$receipt"
