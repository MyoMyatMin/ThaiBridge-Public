# Build prerequisites for 0.3.0 Public Preview 1

Use an Apple Silicon Mac, Xcode with a macOS SDK supporting macOS 15, Rust 1.96.0, and the Rust targets `aarch64-apple-darwin` and `aarch64-linux-android`. Android uses Android Studio's Kotlin compiler and Java runtime, SDK Platform 34, Build Tools 36.0.0, NDK 28.2.13676358 and SDK CMake 3.22.1. Put Cargo on PATH. If the standard SDK or Android Studio paths differ, set `ANDROID_HOME` or `THAIBRIDGE_ANDROID_STUDIO`.

Stage pinned clean checkouts before building. The Android 0.3 build compiles both native runtimes from source. No earlier private APK or native probe binary is needed.

| Checkout | Staging path | Commit |
| --- | --- | --- |
| [Typhoon Rust](https://github.com/pongib/typhoon-asr-inference) | `artifacts/src/typhoon-asr-inference` | `0974c697eea4070981d3eb13adced1e06113a1d3` |
| [whisper.cpp](https://github.com/ggml-org/whisper.cpp) | `artifacts/src/whisper.cpp` | `371b5a7561823ab2bb32142d2751e35e7534727b` |

From the source root, prepare the pinned input files:

```sh
mkdir -p artifacts/src artifacts/cargo-home
git clone https://github.com/pongib/typhoon-asr-inference.git artifacts/src/typhoon-asr-inference
git -C artifacts/src/typhoon-asr-inference checkout --detach 0974c697eea4070981d3eb13adced1e06113a1d3
git clone https://github.com/ggml-org/whisper.cpp.git artifacts/src/whisper.cpp
git -C artifacts/src/whisper.cpp checkout --detach 371b5a7561823ab2bb32142d2751e35e7534727b
rustup target add --toolchain 1.96.0 aarch64-apple-darwin aarch64-linux-android
export RUSTUP_TOOLCHAIN=1.96.0
export THAIBRIDGE_CARGO_HOME="$PWD/artifacts/cargo-home"
typhoon_manifest=artifacts/src/typhoon-asr-inference/engine/Cargo.toml
printf '%s  %s\n' b9c3f8b3d769dfbdb3a1580af43b190abca5c44a076fb745fa09c2a4b38c1e3f \
  artifacts/src/typhoon-asr-inference/engine/Cargo.lock | shasum -a 256 -c -
CARGO_HOME="$THAIBRIDGE_CARGO_HOME" cargo fetch --locked --target aarch64-linux-android --manifest-path "$typhoon_manifest"
CARGO_HOME="$THAIBRIDGE_CARGO_HOME" cargo fetch --locked --target aarch64-apple-darwin --manifest-path "$typhoon_manifest"
```

Use a prepared Cargo cache at the path in THAIBRIDGE_CARGO_HOME for an offline setup. The builds use pinned local checkouts and the locked cache.

## Android signing and build

Store a locally controlled keystore outside the source candidate, with access restricted to its owner (for example, mode `0600`). Use the existing signer for an update of a ThaiBridge preview. Supply `THAIBRIDGE_ANDROID_KEYSTORE` and `THAIBRIDGE_ANDROID_STORE_PASSWORD` through the local environment or a secret manager. For a separate key password or a multi-key store, also supply `THAIBRIDGE_ANDROID_KEY_PASSWORD` or `THAIBRIDGE_ANDROID_KEY_ALIAS`. Keep credentials out of shell history and build logs. Use `THAIBRIDGE_ANDROID_EXPECTED_CERT_SHA256` to enforce the installed signer. For the official 0.2 preview, its certificate fingerprint is `2b8eea447ce4aa28e734ffaf94ebd67a493ef3d07cb09269c25d3d08aa4a36e7`. Local developer builds can supply their own signer and are separate from the official in-place update path.

```sh
bash android/product/build.sh preview-0.3
```

## macOS build and packaging

Stage the [verified model export](MODEL-SETUP.md) at `artifacts/edge-export` or set `THAIBRIDGE_EDGE_MODEL` to its path.

```sh
bash macos/test-recovery.sh
bash macos/build.sh
bash macos/package-preview.sh
```

The packaging script verifies the ad-hoc app signature, stages an Applications shortcut and creates the disk image. Build outputs go under ignored `artifacts/`. These steps specify pinned inputs and an offline build once prepared. Signed artifacts and disk images can vary with signing configuration, SDK, and filesystem metadata.
