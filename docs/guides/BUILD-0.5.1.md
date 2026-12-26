# Build Prerequisites for ThaiBridge 0.5.1 Public Preview (BYOM)

Use an Apple Silicon Mac, Xcode with a macOS SDK supporting macOS 15, Rust 1.96.0 (with targets `aarch64-apple-darwin` and `aarch64-linux-android`), and Python 3.11+ (`tomllib`). Android builds use Android Studio's Kotlin compiler and Java runtime, SDK Platform 34, Build Tools 36.0.0, NDK `28.2.13676358`, and SDK CMake `3.22.1`. Put Cargo on `PATH`. If your SDK or Android Studio paths differ, set `ANDROID_HOME` or `THAIBRIDGE_ANDROID_STUDIO`.

## 1. Stage Pinned Upstream Sources

| Checkout | Staging path | Commit |
| --- | --- | --- |
| [Typhoon Rust](https://github.com/pongib/typhoon-asr-inference) | `artifacts/src/typhoon-asr-inference` | `0974c697eea4070981d3eb13adced1e06113a1d3` |
| [whisper.cpp](https://github.com/ggml-org/whisper.cpp) | `artifacts/src/whisper.cpp` | `371b5a7561823ab2bb32142d2751e35e7534727b` |

```sh
mkdir -p artifacts/src artifacts/cargo-home
git clone https://github.com/pongib/typhoon-asr-inference.git artifacts/src/typhoon-asr-inference
git -C artifacts/src/typhoon-asr-inference checkout --detach 0974c697eea4070981d3eb13adced1e06113a1d3
git clone https://github.com/ggml-org/whisper.cpp.git artifacts/src/whisper.cpp
git -C artifacts/src/whisper.cpp checkout --detach 371b5a7561823ab2bb32142d2751e35e7534727b
rustup target add --toolchain 1.96.0 aarch64-apple-darwin aarch64-linux-android
export RUSTUP_TOOLCHAIN=1.96.0
export THAIBRIDGE_CARGO_HOME="$PWD/artifacts/cargo-home"
```

Pre-populate the Cargo cache (`artifacts/cargo-home`) with the upstream `typhoon-asr-inference/engine/Cargo.lock` crates plus `sha2 = "=0.11.0"` (used by the streaming capture bridge for native SHA-256 verification).

## 2. Host Unit & Regression Tests

```sh
# Local model preparation tool tests (offline)
python3 -B tools/test_prepare_models.py

# Android core, VAD, vocabulary, merge, Quick Conversation, and UI state tests
bash android/product/test-vad.sh

# macOS BYOM model import, recovery, merge, vocabulary, and live-captions state tests
bash macos/test-byom.sh
bash macos/test-recovery.sh
bash macos/test-merge.sh
bash macos/test-vocabulary.sh
bash macos/test-captions.sh
```

## 3. macOS 0.5.1 Public BYOM Build & DMG Packaging (`build 11`)

No Typhoon model files or keyword verifier assets are required to build the public BYOM macOS installer:

```sh
bash macos/build-captions-dev.sh public-0.5.1
bash macos/package-preview.sh public-0.5.1
```

This produces `artifacts/releases/0.5.1-public-byom/ThaiBridge-0.5.1-macos.dmg` (~2.2 MiB, zero bundled model weights), verifies the local ad-hoc signature, and validates the DMG checksum with `hdiutil verify`.

## 4. Android 0.5.1 Public BYOM Build (`versionCode = 12`)

1. Initialize the streaming bridge runtime workspace (`artifacts/wo006-streaming/capture-bridge`) from the pinned upstream checkout (see `prototype/streaming/bridge/check.sh`).
2. Build an unsigned public BYOM ARM64 APK (`public-0.5.1-unsigned`, zero bundled model weights, zero bundled keyword verifiers, path-remapped and symbol-stripped native `.so` libraries, automated final-APK privacy audit) and sign it with your own keystore using Android Build Tools `apksigner`:

```sh
bash android/product/build.sh public-0.5.1-unsigned
```

To use the signed `public-0.5.1` target directly (which also enforces signing certificate parity against the public 0.3 release APK), stage the verified `thaibridge-0.3.0-preview.1.apk` and its `.sha256` file under `artifacts/releases/0.3.0-preview.1/` and supply `THAIBRIDGE_ANDROID_KEYSTORE` and `THAIBRIDGE_ANDROID_STORE_PASSWORD` via your local environment (never commit or log credentials):

```sh
bash android/product/build.sh public-0.5.1
```
