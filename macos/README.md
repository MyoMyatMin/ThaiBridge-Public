# ThaiBridge for macOS (`0.5.1` BYOM)

The **0.5.1 Public Preview (BYOM)** release (`build 11`, bundle `org.thaibridge.macos.preview`) runs on Apple Silicon with macOS 15 or later. It shares the local session, vocabulary, preference, and imported-model stores under `Application Support/ThaiBridge/` with earlier previews. Quit an older version before opening the new build.

[Install guide](../docs/INSTALL.md#2-apple-silicon-macos-051-byom-build-11) · [Local model prep tool](../tools/README.md) · [Build from pinned sources](../docs/guides/BUILD-0.5.1.md) · [Privacy and recovery](../docs/PRIVACY.md)

## Features

- **Bring Your Own Model (BYOM):** Public DMG contains **zero** bundled Typhoon weights or embedded keyword classifiers (~2.2 MiB download). Import locally prepared, SHA-256-verified **Typhoon ASR Edge (batch)** and optional **Typhoon ASR Edge Streaming** folders in **Models**; imported models are copied into private app storage and preserved across upgrades.
- **Selected-application audio capture** via ScreenCaptureKit (requires **Screen & System Audio Recording** access) with offline recognition, VAD adaptive segmentation, Custom Vocabulary Manager (`Keyword = p1 | p2 | p3`), and Transcript Merging.
- **Optional Floating Live Captions** (`960 ms` streaming look-ahead) with **Transcript** and **Compact** display modes, adjustable text size, **Copy all**, **Send to** (`ChatGPT`, `Gemini`, `Copy with prompt`), optional **Save**, and **Retry** on temporary interruptions.

## Notes

- The app uses local ad-hoc signing and is unnotarized. When upgrading over an earlier ad-hoc build, remove the stale ThaiBridge entry in **System Settings → Privacy & Security → Screen & System Audio Recording** (`−`), add the new app (`+`), and quit/reopen ThaiBridge.
- Selecting a browser can include audio from its other tabs.
- OS sleep or source termination can interrupt capture. Pending batch audio is discarded on restart while readable finalized transcript sections remain available.
