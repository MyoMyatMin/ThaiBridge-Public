#!/bin/bash
set -euo pipefail
root=$(cd "$(dirname "$0")/../../.." && pwd)
src="$root/artifacts/src/whisper.cpp"
test "$(git -C "$src" rev-parse HEAD)" = 371b5a7561823ab2bb32142d2751e35e7534727b
# Native sources must match the pinned upstream revision.
test -z "$(git -C "$src" status --porcelain -- . ':!bindings/javascript/package.json')"
studio=${THAIBRIDGE_ANDROID_STUDIO:-/Applications/Android Studio.app/Contents}
java_home=${JAVA_HOME:-"$studio/jbr/Contents/Home"}
source_file="$root/android/product/native/whisper_jni.cpp"
headers=(-I"$src/include" -I"$src/ggml/include")

case "$1" in
  android)
    sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
    ndk="$sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64"
    archives="$root/artifacts/android-whisper"
    (cd "$archives" && shasum -a 256 -c <<'HASHES'
66218c45cc52f86005447454b85818119abf856db1f33cc3217f7be8e8a2c0b6  src/libwhisper.a
93eb0babd3a9fbeb59cd7c4f43cabd48cc3cb6039e91bef98275180d6c2b731f  ggml/src/libggml.a
9aa99884d6c5c38536ca17c209e509946e556d55b12a542389bbebbc00d38fb0  ggml/src/libggml-cpu.a
f19dba7e0bda99296f454be5f23ab05fc1ad719d8930b0e5c55c0cfae00b87ee  ggml/src/libggml-base.a
HASHES
    )
    "$ndk/bin/aarch64-linux-android28-clang++" -std=c++17 -O2 -shared -fPIC -fvisibility=hidden \
      -Wall -Wextra -Werror "${headers[@]}" "$source_file" -static-libstdc++ \
      -Wl,--no-undefined,--exclude-libs,ALL,--gc-sections,-z,max-page-size=16384 \
      "$archives/src/libwhisper.a" "$archives"/ggml/src/{libggml,libggml-cpu,libggml-base}.a \
      -llog -ldl -lm -o "$2"
    "$ndk/bin/llvm-strip" --strip-unneeded "$2"
    ;;
  mac)
    libs="$root/artifacts/build-whisper/bin"
    clang++ -std=c++17 -O2 -dynamiclib -DTHAIBRIDGE_WHISPER_HOST_TEST -Wall -Wextra -Werror "${headers[@]}" \
      -I"$java_home/include" -I"$java_home/include/darwin" "$source_file" \
      -L"$libs" -lwhisper -Wl,-rpath,"$libs" -o "$2"
    ;;
  *) exit 2 ;;
esac
