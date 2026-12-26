#!/bin/bash
# Local-only ARM64 targets. Reuse the verified probe ABI without rebuilding it.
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
  *) echo "Usage: $0 [debug|personal-preview|candidate-0.2|refined-0.2|preview-0.3]" >&2; exit 2 ;;
esac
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
studio=${THAIBRIDGE_ANDROID_STUDIO:-/Applications/Android Studio.app/Contents}
export JAVA_HOME=${JAVA_HOME:-"$studio/jbr/Contents/Home"}
export PATH="$JAVA_HOME/bin:$PATH"
kotlin="$studio/plugins/Kotlin/kotlinc"
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
tools="$sdk/build-tools/36.0.0"
android="$sdk/platforms/android-34/android.jar"
probe="$root/artifacts/wo002b1"
abi=lib/arm64-v8a/libthaibridge_edge.so
if [[ "${1:-debug}" != preview-0.3 ]]; then
  (cd "$probe" && printf '%s  %s\n' 15860c4d9d5b151295f59be3d21c04321455a2c4110b0044821da7fece25087e "$abi" | shasum -a 256 -c)
fi
mkdir -p "$out"
tmp=$(mktemp -d "$out/build.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/dex" "$tmp/lib/arm64-v8a"
if [[ "${1:-debug}" == preview-0.3 ]]; then
  bash "$src/native/build-preview.sh" "$tmp/lib/arm64-v8a"
else
  # B4 uses the B3 release binary. Verify its source APK before extracting.
  b3="$root/artifacts/wo003-b3/thaibridge-b3-debug.apk"
  printf '%s  %s\n' f4ca2bd4aac85ad1c98598f145ca8d2ce61c91a98b70c5b3117ab109d4f22913 "$b3" | shasum -a 256 -c
  unzip -p "$b3" lib/arm64-v8a/libthaibridge_whisper.so > "$tmp/lib/arm64-v8a/libthaibridge_whisper.so"
  cp "$probe/$abi" "$tmp/$abi"
fi
mkdir -p "$tmp/assets/licenses"
cp "$root/artifacts/src/whisper.cpp/LICENSE" "$tmp/assets/licenses/whisper.cpp.txt"
manifest="$src/AndroidManifest.xml"
smoke=("$src"/smoke/*.kt)
resources=()
if [[ -d "$src/res" ]]; then
  "$tools/aapt2" compile --dir "$src/res" -o "$tmp/app-res.zip"
  resources+=("$tmp/app-res.zip")
fi
if [[ "${1:-debug}" == personal-preview || "${1:-debug}" == candidate-0.2 || "${1:-debug}" == refined-0.2 || "${1:-debug}" == preview-0.3 ]]; then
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
java -cp "$kotlin/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -kotlin-home "$kotlin" \
  -no-reflect -jvm-target 1.8 -classpath "$android:$tmp/r-classes.jar" -d "$tmp/classes.jar" \
  "$root/prototype/wo002b1/src/Edge.kt" "$src"/core/*.kt "$src"/src/*.kt "${smoke[@]+${smoke[@]}}"
"$tools/d8" --release --min-api 28 --lib "$android" --output "$tmp/dex" "$tmp/classes.jar" "$tmp/r-classes.jar" "$kotlin/lib/kotlin-stdlib.jar"
(cd "$tmp/dex" && zip -q -0 "$tmp/unsigned.apk" classes*.dex)
(cd "$tmp" && zip -q -0 unsigned.apk "$abi" lib/arm64-v8a/libthaibridge_whisper.so assets/licenses/whisper.cpp.txt)
"$tools/zipalign" -f -P 16 4 "$tmp/unsigned.apk" "$tmp/aligned.apk"
"$tools/apksigner" sign "${signing_args[@]}" --out "$tmp/product.apk" "$tmp/aligned.apk"
fingerprint=$("$tools/apksigner" verify --print-certs "$tmp/product.apk" |
  sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
if [[ -n "${THAIBRIDGE_ANDROID_EXPECTED_CERT_SHA256:-}" &&
      "$fingerprint" != "$THAIBRIDGE_ANDROID_EXPECTED_CERT_SHA256" ]]; then
  echo "Signing certificate did not match the expected upgrade certificate." >&2
  exit 1
fi
"$tools/aapt2" dump permissions "$tmp/product.apk" > "$tmp/permissions.txt"
grep -Fx "package: org.thaibridge.app" "$tmp/permissions.txt"
if grep -q android.permission.INTERNET "$tmp/permissions.txt"; then exit 1; fi
mv "$tmp/product.apk" "$artifact"
shasum -a 256 "$artifact"
