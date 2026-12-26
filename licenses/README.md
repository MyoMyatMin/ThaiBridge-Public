# Third-party licenses and attribution

Project-owned source code is licensed under [Apache 2.0](../LICENSE). Third-party components and model weights retain their own terms.

| Released component | Terms and where to find the notices |
| --- | --- |
| Typhoon ASR Edge weights and format-converted export | CC BY-SA 4.0. Credit Typhoon Team and SCB 10X, identify the pinned source and describe the format conversion. The same terms apply to the separate Edge ZIP and the copy bundled in the macOS DMG. [Credits and conversion](THIRD-PARTY-NOTICES.txt) · [Model license](MODELS-CC-BY-SA-4.0.txt) |
| OpenAI Whisper Base weights and the whisper.cpp GGML Base Q5_1 artifact | MIT. Keep the OpenAI copyright and permission notice and credit the pinned converted artifact. [Upstream weights license](MODELS-OPENAI-MIT.txt) · [Converter notices](ANDROID-NOTICES.txt) |
| Typhoon Rust engine and target dependencies | Engine Apache 2.0. The two ARM64 target graphs resolve permissive Apache, MIT, BSD, Zlib, Unicode and related terms. The combined graph includes build-time dependencies. [Target license inventory](runtime/rust-licenses.tsv) · [Engine notices](THIRD-PARTY-NOTICES.txt) · [Rust standard library](RUST-STANDARD-LIBRARY.html) |
| Android JNI inference and toolchain components | whisper.cpp and ggml MIT, Kotlin standard library Apache 2.0, and Android NDK r28c runtime notices. [Android notices](ANDROID-NOTICES.txt) · [r28c toolchain notices](runtime/ndk-r28c/NOTICE.toolchain) |

The release notices ZIP carries the extended inventory for the 0.3 binaries. The legacy notice headers identify the earlier inventory and the new runtime records identify the inputs reviewed for 0.3. Models remain outside the source repository. The project license covers project-owned source code. See the [project notice](../NOTICE).
