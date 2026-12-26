#!/bin/bash
# Build the pinned ARM64 runtimes without embedding the checkout path.
set -euo pipefail
root=$(cd "$(dirname "$0")/../../.." && pwd)
output=${1:?Provide an output directory}
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
ndk="$sdk/ndk/28.2.13676358"
llvm="$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin"
cmake="$sdk/cmake/3.22.1/bin"
runtime="$root/artifacts/src/typhoon-asr-inference"
revision=0974c697eea4070981d3eb13adced1e06113a1d3
whisper="$root/artifacts/src/whisper.cpp"
target=aarch64-linux-android
cargo_cache=${THAIBRIDGE_CARGO_HOME:-"$root/artifacts/cargo-home"}
build="$root/artifacts/android-0.3-native"
source="$build/typhoon-$revision"
jobs=${THAIBRIDGE_BUILD_JOBS:-4}

[[ "$(git -C "$runtime" rev-parse "$revision^{commit}")" == "$revision" ]]
[[ "$(git -C "$whisper" rev-parse HEAD)" == 371b5a7561823ab2bb32142d2751e35e7534727b ]]
[[ -z "$(git -C "$whisper" status --porcelain -- . ':!bindings/javascript/package.json')" ]]
mkdir -p "$output" "$source"
if [[ ! -f "$source/engine/Cargo.toml" ]]; then
  git -C "$runtime" archive "$revision" engine | tar -xf - -C "$source"
fi
crate="$source/engine/crates/typhoon-asr"
cmp -s "$root/prototype/wo002b1/native/edge.rs" "$crate/src/thaibridge_ffi.rs" ||
  cp "$root/prototype/wo002b1/native/edge.rs" "$crate/src/thaibridge_ffi.rs"
grep -q '^mod thaibridge_ffi;$' "$crate/src/lib.rs" || printf '\nmod thaibridge_ffi;\n' >> "$crate/src/lib.rs"
cp "$root/android/product/native/edge_keywords.rs" "$crate/src/thaibridge_keywords.rs"
grep -q '^mod thaibridge_keywords;$' "$crate/src/lib.rs" || printf '\nmod thaibridge_keywords;\n' >> "$crate/src/lib.rs"
remap_flags=$(printf '%s\037%s\037%s\037%s' \
  --remap-path-prefix "$cargo_cache=./cargo" --remap-path-prefix "$root=./thaibridge")
CARGO_ENCODED_RUSTFLAGS="$remap_flags" CARGO_HOME="$cargo_cache" CARGO_TARGET_DIR="$build/rust" \
  CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$llvm/aarch64-linux-android28-clang" \
  cargo rustc --manifest-path "$crate/Cargo.toml" --offline --locked --release \
    --no-default-features --target "$target" --lib --crate-type staticlib -j "$jobs"
"$llvm/aarch64-linux-android28-clang" -shared -fPIC "-ffile-prefix-map=$root=./thaibridge" \
  -Wall -Wextra -Werror -Wl,--exclude-libs,ALL,-z,max-page-size=16384 \
  -o "$output/libthaibridge_edge.so" "$root/prototype/wo002b1/native/jni.c" \
  "$root/android/product/native/edge_keywords_jni.c" \
  "$build/rust/$target/release/libtyphoon_asr.a" -ldl -lm -llog

archives="$build/whisper"
"$cmake/cmake" -S "$whisper" -B "$archives" -G Ninja \
  -DCMAKE_MAKE_PROGRAM="$cmake/ninja" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release \
  "-DCMAKE_C_FLAGS=-ffile-prefix-map=\"$root\"=./thaibridge -ffile-prefix-map=\"$ndk\"=./ndk" \
  "-DCMAKE_CXX_FLAGS=-ffile-prefix-map=\"$root\"=./thaibridge -ffile-prefix-map=\"$ndk\"=./ndk" \
  -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BLAS=OFF -DGGML_LLAMAFILE=OFF \
  -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_SERVER=OFF -DWHISPER_BUILD_TESTS=OFF
"$cmake/cmake" --build "$archives" --target whisper --parallel "$jobs"
"$llvm/aarch64-linux-android28-clang++" -std=c++17 -O2 -shared -fPIC -fvisibility=hidden \
  "-ffile-prefix-map=$root=./thaibridge" -Wall -Wextra -Werror -I"$whisper/include" -I"$whisper/ggml/include" \
  "$root/android/product/native/whisper_jni.cpp" -static-libstdc++ \
  -Wl,--no-undefined,--exclude-libs,ALL,--gc-sections,-z,max-page-size=16384 \
  "$archives/src/libwhisper.a" "$archives"/ggml/src/{libggml,libggml-cpu,libggml-base}.a \
  -llog -ldl -lm -o "$output/libthaibridge_whisper.so"
"$llvm/llvm-strip" --strip-unneeded "$output/libthaibridge_edge.so" "$output/libthaibridge_whisper.so"
