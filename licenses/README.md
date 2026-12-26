# Third-party licenses and attribution

Project-owned source code is licensed under [Apache 2.0](../LICENSE). Public 0.5.1 BYOM installers and release archives do **not** bundle or redistribute Typhoon model weights. Users prepare Typhoon models locally from official upstream sources via [`tools/prepare-models.py`](../tools/README.md).

| Component | Terms and where to find the notices |
| --- | --- |
| Typhoon ASR Edge & Typhoon ASR Edge Streaming (user-prepared locally — **not distributed** in 0.5.1 BYOM public assets) | CC BY-SA 4.0 (weights) / Apache 2.0 (model code), with upstream Hugging Face model cards also linking [OpenTyphoon Terms and Conditions](https://opentyphoon.ai/tac). Credit Typhoon Team and SCB 10X. [Attribution and conversion reference](THIRD-PARTY-NOTICES.txt) · [CC BY-SA 4.0 text](MODELS-CC-BY-SA-4.0.txt) |
| OpenAI Whisper Base weights and the whisper.cpp GGML Base Q5_1 artifact (optional Android archive) | MIT. Keep the OpenAI copyright and permission notice and credit the pinned converted artifact. [Upstream weights license](MODELS-OPENAI-MIT.txt) · [Converter notices](ANDROID-NOTICES.txt) |
| Typhoon Rust engine and target dependencies (including `sha2`, `digest`, `cpufeatures`) | Engine Apache 2.0. The two ARM64 target graphs resolve permissive Apache, MIT, BSD, Zlib, Unicode and related terms. [Target license inventory](runtime/rust-licenses.tsv) · [Engine notices](THIRD-PARTY-NOTICES.txt) · [Rust standard library](RUST-STANDARD-LIBRARY.html) |
| Android JNI inference and toolchain components | whisper.cpp and ggml MIT, Kotlin standard library Apache 2.0, and Android NDK r28c runtime notices. [Android notices](ANDROID-NOTICES.txt) · [r28c toolchain notices](runtime/ndk-r28c/NOTICE.toolchain) |

See [RELEASE-NOTICES-0.5.1.txt](RELEASE-NOTICES-0.5.1.txt) and the [project notice](../NOTICE). Models remain outside the source repository.
