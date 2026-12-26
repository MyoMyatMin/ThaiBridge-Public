#!/bin/bash
# Local ARM64 product builds. Development checks produce an unsigned APK.
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
src="$root/android/product"
out="$root/artifacts/wo003-b5-hotfix"
artifact="$out/thaibridge-b5-hotfix-debug.apk"
case "${1:-debug}" in
  debug)
    :
    ;;
  personal-preview)
    out="$root/artifacts/wo003-b6"
    artifact="$out/thaibridge-0.1-personal-preview.apk"
    [[ ! -e "$artifact" ]] || { echo "Preview APK already exists: $artifact" >&2; exit 1; }
    ;;
  candidate-0.2|refined-0.2)
    out="$root/artifacts/android-0.2"
    artifact="$out/thaibridge-0.2-candidate.apk"
    if [[ "$1" == refined-0.2 ]]; then
      artifact="$out/thaibridge-0.2-refined.apk"
      [[ ! -e "$artifact" ]] || { echo "Refined APK already exists: $artifact" >&2; exit 1; }
    fi
    ;;
  preview-0.3)
    out="$root/artifacts/releases/0.3.0-preview.1"
    artifact="$out/thaibridge-0.3.0-preview.1.apk"
    [[ ! -e "$artifact" ]] || { echo "Preview APK already exists: $artifact" >&2; exit 1; }
    ;;
  dev-0.4)
    out="${THAIBRIDGE_ANDROID_DEV_OUTPUT:-$root/artifacts/android-0.4-development}"
    artifact="$out/thaibridge-0.4-development-unsigned.apk"
    ;;
  dev-0.5-conversation)
    out="${THAIBRIDGE_ANDROID_DEV_OUTPUT:-$root/artifacts/android-0.5-conversation-dev}"
    artifact="$out/thaibridge-0.5-conversation-dev-unsigned.apk"
    ;;
  personal-0.4|personal-0.4-unsigned)
    out="$root/artifacts/releases/0.4.0-personal-preview"
    artifact="$out/thaibridge-0.4.0-personal-preview.apk"
    if [[ "$1" == personal-0.4-unsigned ]]; then
      artifact="$out/thaibridge-0.4.0-personal-preview-unsigned.apk"
    fi
    [[ ! -e "$artifact" ]] || { echo "Personal preview artifact already exists." >&2; exit 1; }
    ;;
  personal-0.4-merge-ui|personal-0.4-merge-ui-unsigned)
    out="$root/artifacts/releases/0.4.1-personal-preview"
    artifact="$out/thaibridge-0.4.1-personal-preview.apk"
    if [[ "$1" == *-unsigned ]]; then
      artifact="$out/thaibridge-0.4.1-personal-preview-unsigned.apk"
    fi
    [[ ! -e "$artifact" ]] || { echo "Personal preview artifact already exists." >&2; exit 1; }
    ;;
  personal-0.5|personal-0.5-unsigned)
    out="$root/artifacts/releases/0.5.0-personal-preview"
    artifact="$out/thaibridge-0.5.0-personal-preview.apk"
    if [[ "$1" == *-unsigned ]]; then
      artifact="$out/thaibridge-0.5.0-personal-preview-unsigned.apk"
    fi
    [[ ! -e "$artifact" ]] || { echo "Personal preview artifact already exists." >&2; exit 1; }
    ;;
  personal-0.5.1|personal-0.5.1-unsigned)
    out="$root/artifacts/releases/0.5.1-personal-preview"
    artifact="$out/thaibridge-0.5.1-personal-preview.apk"
    if [[ "$1" == *-unsigned ]]; then
      artifact="$out/thaibridge-0.5.1-personal-preview-unsigned.apk"
    fi
    [[ ! -e "$artifact" ]] || { echo "Personal preview artifact already exists." >&2; exit 1; }
    ;;
  public-0.5.1|public-0.5.1-unsigned)
    out="$root/artifacts/releases/0.5.1-public-byom"
    artifact="$out/thaibridge-0.5.1-public-byom.apk"
    if [[ "$1" == *-unsigned ]]; then
      artifact="$out/thaibridge-0.5.1-public-byom-unsigned.apk"
    fi
    [[ ! -e "$artifact" ]] || { echo "Public BYOM artifact already exists: $artifact" >&2; exit 1; }
    ;;
  *) echo "Usage: $0 [debug|personal-preview|candidate-0.2|refined-0.2|preview-0.3|dev-0.4|dev-0.5-conversation|personal-0.4|personal-0.4-unsigned|personal-0.4-merge-ui|personal-0.4-merge-ui-unsigned|personal-0.5|personal-0.5-unsigned|personal-0.5.1|personal-0.5.1-unsigned|public-0.5.1|public-0.5.1-unsigned]" >&2; exit 2 ;;
esac
target=${1:-debug}
unsigned=false
if [[ "$target" == dev-0.4 || "$target" == dev-0.5-conversation || "$target" == personal-0.4*-unsigned || "$target" == personal-0.5*-unsigned || "$target" == public-0.5.1-unsigned ]]; then unsigned=true; fi
modern=false
if [[ "$target" == preview-0.3 || "$target" == dev-0.4 || "$target" == dev-0.5-conversation || "$target" == personal-0.4* || "$target" == personal-0.5* || "$target" == public-0.5.1* ]]; then modern=true; fi
keywords=false
if [[ "$target" == dev-0.4 || "$target" == dev-0.5-conversation || "$target" == personal-0.4* || "$target" == personal-0.5* ]]; then keywords=true; fi
streaming=false
if [[ "$target" == dev-0.5-conversation || "$target" == personal-0.5* || "$target" == public-0.5.1* ]]; then streaming=true; fi
if ! "$unsigned"; then
    signer=${THAIBRIDGE_ANDROID_KEYSTORE:?Set THAIBRIDGE_ANDROID_KEYSTORE to your local signing keystore}
    : "${THAIBRIDGE_ANDROID_STORE_PASSWORD:?Export THAIBRIDGE_ANDROID_STORE_PASSWORD before building}"
    [[ -f "$signer" && ! -L "$signer" && -O "$signer" ]] || { echo "Use a regular keystore file owned by the current user." >&2; exit 1; }
    mode=$(stat -f '%Lp' "$signer")
    (( (8#$mode & 077) == 0 )) || { echo "Restrict keystore permissions to the owner." >&2; exit 1; }
    export THAIBRIDGE_ANDROID_STORE_PASSWORD
    signing_args=(--ks "$signer" --ks-pass env:THAIBRIDGE_ANDROID_STORE_PASSWORD)
    if [[ -n "${THAIBRIDGE_ANDROID_KEY_ALIAS:-}" ]]; then
      signing_args+=(--ks-key-alias "$THAIBRIDGE_ANDROID_KEY_ALIAS")
    fi
    if [[ -n "${THAIBRIDGE_ANDROID_KEY_PASSWORD:-}" ]]; then
      export THAIBRIDGE_ANDROID_KEY_PASSWORD
      signing_args+=(--key-pass env:THAIBRIDGE_ANDROID_KEY_PASSWORD)
    fi
fi
studio=${THAIBRIDGE_ANDROID_STUDIO:-/Applications/Android Studio.app/Contents}
export JAVA_HOME=${JAVA_HOME:-"$studio/jbr/Contents/Home"}
export PATH="$JAVA_HOME/bin:$PATH"
kotlin="$studio/plugins/Kotlin/kotlinc"
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
tools="$sdk/build-tools/36.0.0"
android="$sdk/platforms/android-34/android.jar"
probe="$root/artifacts/wo002b1"
abi=lib/arm64-v8a/libthaibridge_edge.so
if ! "$modern"; then
  (cd "$probe" && printf '%s  %s\n' 15860c4d9d5b151295f59be3d21c04321455a2c4110b0044821da7fece25087e "$abi" | shasum -a 256 -c)
fi
mkdir -p "$out"
tmp=$(mktemp -d "$out/build.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/dex" "$tmp/lib/arm64-v8a"
if "$modern"; then
  bash "$src/native/build-preview.sh" "$tmp/lib/arm64-v8a"
else
  # B4 uses the B3 release binary. Verify its source APK before extracting.
  b3="$root/artifacts/wo003-b3/thaibridge-b3-debug.apk"
  printf '%s  %s\n' f4ca2bd4aac85ad1c98598f145ca8d2ce61c91a98b70c5b3117ab109d4f22913 "$b3" | shasum -a 256 -c
  unzip -p "$b3" lib/arm64-v8a/libthaibridge_whisper.so > "$tmp/lib/arm64-v8a/libthaibridge_whisper.so"
  cp "$probe/$abi" "$tmp/$abi"
fi
llvm_bin="$sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin"
android_clang="$llvm_bin/aarch64-linux-android28-clang"
"$android_clang" -shared -fPIC -O2 "-ffile-prefix-map=$root=./thaibridge" -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 \
  -I"$root/shared/audio" "$root/shared/audio/vad.c" "$src/native/vad_jni.c" \
  -o "$tmp/lib/arm64-v8a/libthaibridge_audio.so"
"$llvm_bin/llvm-strip" --strip-unneeded "$tmp/lib/arm64-v8a/libthaibridge_audio.so"
if "$streaming"; then
  # Build the pinned Rust streaming capture bridge for Android ARM64 offline without embedding private paths.
  stream_src="$root/prototype/streaming/bridge"
  stream_work="$root/artifacts/wo006-streaming/capture-bridge"
  stream_rt="$stream_work/runtime"
  stream_rev=0974c697eea4070981d3eb13adced1e06113a1d3
  stream_crate="$stream_rt/engine/crates/typhoon-asr"
  stream_mod="$stream_crate/src/capture_bridge"
  mkdir -p "$stream_mod"
  sed 's/^use typhoon_asr::/use crate::/' "$root/prototype/streaming/adapter.rs" > "$stream_mod/adapter.rs"
  cp "$stream_src/worker.rs" "$stream_src/ffi.rs" "$stream_mod/"
  printf 'mod adapter;\nmod worker;\nmod ffi;\n' > "$stream_mod/mod.rs"
  grep -q '^mod capture_bridge;$' "$stream_crate/src/lib.rs" || printf '\nmod capture_bridge;\n' >> "$stream_crate/src/lib.rs"
  if ! grep -q '^sha2 = ' "$stream_crate/Cargo.toml"; then
    sed -i '' '/^\[dependencies\]/a\
sha2 = "=0.11.0"
' "$stream_crate/Cargo.toml"
  fi
  "$android_clang" -O2 -fPIC "-ffile-prefix-map=$root=./thaibridge" -Wall -Wextra -Werror \
    -c "$root/shared/audio/vad.c" -o "$tmp/stream_vad.o"
  "$llvm_bin/llvm-ar" rcs "$tmp/libthaibridge_stream_vad.a" "$tmp/stream_vad.o"
  # Rust applies --remap-path-prefix last-match-wins: list general prefixes first, specific last.
  stream_remap=$(printf '%s\037%s\037%s\037%s\037%s\037%s\037%s\037%s' \
    --remap-path-prefix "$HOME=./user" \
    --remap-path-prefix "$HOME/.rustup=./rustup" \
    --remap-path-prefix "$root=./thaibridge" \
    --remap-path-prefix "$stream_work/cargo-home=./cargo")
  CARGO_ENCODED_RUSTFLAGS="$stream_remap" CARGO_HOME="$stream_work/cargo-home" CARGO_TARGET_DIR="$stream_work/target" \
    CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$android_clang" \
    cargo rustc --manifest-path "$stream_rt/engine/Cargo.toml" --offline --release --no-default-features \
      -p typhoon-asr --lib --crate-type staticlib --target aarch64-linux-android -j 4 \
      -- -L "native=$tmp"
  "$android_clang" -shared -fPIC "-ffile-prefix-map=$root=./thaibridge" -Wall -Wextra -Werror \
    -Wl,--no-undefined,--exclude-libs,ALL,--gc-sections,-z,max-page-size=16384 \
    -I"$stream_src" "$stream_src/jni.c" \
    "$stream_work/target/aarch64-linux-android/release/libtyphoon_asr.a" \
    -ldl -lm -llog -o "$tmp/lib/arm64-v8a/libthaibridge_capture_dev.so"
  "$llvm_bin/llvm-strip" --strip-unneeded "$tmp/lib/arm64-v8a/libthaibridge_capture_dev.so"
fi
mkdir -p "$tmp/assets/licenses"
if "$keywords"; then
  bash "$src/native/stage-keyword-verifiers.sh" "$root/artifacts/src/typhoon-asr-inference" "$tmp/assets/edge-keywords"
fi
cp "$root/artifacts/src/whisper.cpp/LICENSE" "$tmp/assets/licenses/whisper.cpp.txt"
manifest="$src/AndroidManifest.xml"
smoke=("$src"/smoke/*.kt)
resources=()
if [[ -d "$src/res" ]]; then
  "$tools/aapt2" compile --dir "$src/res" -o "$tmp/app-res.zip"
  resources+=("$tmp/app-res.zip")
fi
if [[ "${1:-debug}" == personal-preview || "${1:-debug}" == candidate-0.2 || "${1:-debug}" == refined-0.2 || "${1:-debug}" == preview-0.3 || "$modern" == true ]]; then
  manifest="$tmp/AndroidManifest.xml"
  vcode="2"
  vname="0.2"
  if [[ "${1:-debug}" == candidate-0.2 ]]; then
    vcode="3"
  elif [[ "$1" == refined-0.2 ]]; then
    vcode="4"
  elif [[ "$1" == preview-0.3 ]]; then
    vcode="5"
    vname="0.3.0"
  elif [[ "$1" == dev-0.4 ]]; then
    vcode="6"
    vname="0.4-dev"
  elif [[ "$1" == dev-0.5-conversation ]]; then
    vcode="9"
    vname="0.5.0-dev-conversation"
  elif [[ "$target" == public-0.5.1* ]]; then
    vcode="12"
    vname="0.5.1"
  elif [[ "$target" == personal-0.5.1* ]]; then
    vcode="11"
    vname="0.5.1-personal-preview"
  elif [[ "$target" == personal-0.5* ]]; then
    vcode="10"
    vname="0.5.0-personal-preview"
  elif [[ "$target" == personal-0.4-merge-ui* ]]; then
    vcode="8"
    vname="0.4.1-personal-preview"
  elif [[ "$target" == personal-0.4* ]]; then
    vcode="7"
    vname="0.4.0-personal-preview"
  fi
  sed -e "s/android:versionCode=\"1\"/android:versionCode=\"$vcode\"/" \
    -e "s/android:versionName=\"0.2\"/android:versionName=\"$vname\"/" \
    -e 's|android:debuggable="true"|android:debuggable="false" android:dataExtractionRules="@xml/preview_data_extraction"|' \
    -e '/<instrumentation /,/android:label=.*\/>/d' "$src/AndroidManifest.xml" > "$manifest"
  "$tools/aapt2" compile --dir "$src/preview-res" -o "$tmp/preview-res.zip"
  resources+=("$tmp/preview-res.zip")
  smoke=()
fi
mkdir -p "$tmp/gen" "$tmp/r-classes"
"$tools/aapt2" link -I "$android" --manifest "$manifest" --java "$tmp/gen" -o "$tmp/unsigned.apk" "${resources[@]+${resources[@]}}"
javac -source 1.8 -target 1.8 -classpath "$android" -d "$tmp/r-classes" "$tmp/gen/org/thaibridge/app/R.java"
jar cf "$tmp/r-classes.jar" -C "$tmp/r-classes" .
extra_kt=()
if "$streaming"; then
  extra_kt+=("$root/prototype/streaming/bridge/StreamingCapture.kt" "$root/prototype/streaming/bridge/AndroidStreamingSession.kt")
fi
java -cp "$kotlin/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -kotlin-home "$kotlin" \
  -no-reflect -jvm-target 1.8 -classpath "$android:$tmp/r-classes.jar" -d "$tmp/classes.jar" \
  "$root/prototype/wo002b1/src/Edge.kt" "$src"/core/*.kt "$src"/src/*.kt "${extra_kt[@]+${extra_kt[@]}}" "${smoke[@]+${smoke[@]}}"
"$tools/d8" --release --min-api 28 --lib "$android" --output "$tmp/dex" "$tmp/classes.jar" "$tmp/r-classes.jar" "$kotlin/lib/kotlin-stdlib.jar"
(cd "$tmp/dex" && zip -q -0 "$tmp/unsigned.apk" classes*.dex)
(cd "$tmp" && zip -q -0 unsigned.apk "$abi" lib/arm64-v8a/libthaibridge_whisper.so lib/arm64-v8a/libthaibridge_audio.so assets/licenses/whisper.cpp.txt)
if "$streaming"; then
  (cd "$tmp" && zip -q -0 unsigned.apk lib/arm64-v8a/libthaibridge_capture_dev.so)
fi
if "$keywords"; then
  (cd "$tmp" && zip -q -0 unsigned.apk assets/edge-keywords/*.json)
fi
"$tools/zipalign" -f -P 16 4 "$tmp/unsigned.apk" "$tmp/aligned.apk"
verify_public_apk() {
  local apk_file=$1
  if [[ "$target" != public-0.5.1* ]]; then return 0; fi
  local inspect="$tmp/public-audit"
  rm -rf "$inspect" && mkdir -p "$inspect"
  unzip -q "$apk_file" -d "$inspect"
  if find "$inspect" -iname 'kws_verifier*.json' -o -iname '*.safetensors' -o -iname '*.nemo' | grep -q .; then
    echo "Public BYOM audit FAILED: restricted model or verifier asset found in APK." >&2
    exit 1
  fi
  if strings "$inspect"/lib/arm64-v8a/*.so | grep -E '/Users/|/home/|/Desktop/' | head -n 5 | grep -q .; then
    echo "Public BYOM audit FAILED: private host build path found in native .so inside APK:" >&2
    strings "$inspect"/lib/arm64-v8a/*.so | grep -E '/Users/|/home/|/Desktop/' | head -n 5 >&2
    exit 1
  fi
}

if "$unsigned"; then
  "$tools/aapt2" dump permissions "$tmp/aligned.apk" > "$tmp/permissions.txt"
  grep -Fx "package: org.thaibridge.app" "$tmp/permissions.txt"
  if grep -q android.permission.INTERNET "$tmp/permissions.txt"; then exit 1; fi
  verify_public_apk "$tmp/aligned.apk"
  mv "$tmp/aligned.apk" "$artifact"
  if [[ "$target" == personal-0.5*-unsigned || "$target" == public-0.5.1-unsigned ]]; then
    (cd "$out" && shasum -a 256 "${artifact##*/}" | tee "${artifact##*/}.sha256")
  else
    shasum -a 256 "$artifact"
  fi
  printf 'Built %s\n' "$artifact"
  exit 0
fi
"$tools/apksigner" sign "${signing_args[@]}" --out "$tmp/product.apk" "$tmp/aligned.apk"
fingerprint=$("$tools/apksigner" verify --print-certs "$tmp/product.apk" |
  sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
if [[ "$target" == personal-0.4* || "$target" == personal-0.5* || "$target" == public-0.5.1 ]]; then
  previous="$root/artifacts/releases/0.3.0-preview.1"
  (cd "$previous" && shasum -a 256 -c thaibridge-0.3.0-preview.1.apk.sha256)
  expected=$("$tools/apksigner" verify --print-certs "$previous/thaibridge-0.3.0-preview.1.apk" |
    sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
  [[ -n "$expected" && "$fingerprint" == "$expected" ]] || { echo "Personal preview signer differs from the accepted 0.3 APK." >&2; exit 1; }
fi
if [[ -n "${THAIBRIDGE_ANDROID_EXPECTED_CERT_SHA256:-}" &&
      "$fingerprint" != "$THAIBRIDGE_ANDROID_EXPECTED_CERT_SHA256" ]]; then
  echo "Signing certificate did not match the expected upgrade certificate." >&2
  exit 1
fi
"$tools/aapt2" dump permissions "$tmp/product.apk" > "$tmp/permissions.txt"
grep -Fx "package: org.thaibridge.app" "$tmp/permissions.txt"
if grep -q android.permission.INTERNET "$tmp/permissions.txt"; then exit 1; fi
verify_public_apk "$tmp/product.apk"
mv "$tmp/product.apk" "$artifact"
if [[ "$target" == personal-0.4* || "$target" == personal-0.5* || "$target" == public-0.5.1 ]]; then
  (cd "$out" && shasum -a 256 "${artifact##*/}" | tee "${artifact##*/}.sha256")
else
  shasum -a 256 "$artifact"
fi
