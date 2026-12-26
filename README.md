# ThaiBridge

Offline Thai speech-to-text for Android and Apple Silicon macOS using a **Bring Your Own Model (BYOM)** architecture.

ThaiBridge records from the Android microphone or from a selected Mac application and transcribes locally on device once you import your verified models. Public installers do **not** bundle Typhoon ASR model weights. Prepare official upstream Typhoon ASR Edge (batch) and optional Typhoon ASR Edge Streaming models locally with [`tools/prepare-models.py`](tools/README.md), then import the verified folders into ThaiBridge. Use **Copy**, **Export**, or explicit external handoff (**Google Translate**, **ChatGPT**, **Gemini**) when you want to work with the text elsewhere.

| Platform | What it does | Requirements |
| --- | --- | --- |
| Android (`0.5.1`) | Microphone capture with VAD segmentation, keyword boosting & Custom Vocabulary Manager, transcript merging, optional Quick Conversation streaming, verified model import, and optional interrupted-session audio recovery | ARM64, Android 9 or later (`API 28+`), zero `INTERNET` permission |
| macOS (`0.5.1` BYOM) | Selected-application audio capture with VAD segmentation, Custom Vocabulary Manager, transcript merging, optional Floating Live Captions (`Transcript` / `Compact`), verified local batch & streaming model import, bookmarks, editing, and AI Assist | Apple Silicon, macOS 15 or later |

## Get started (BYOM)

1. Download the macOS BYOM DMG (`ThaiBridge-0.5.1-macos.dmg`) or Android APK and verify it against `SHA256SUMS.txt` from the release.
2. Prepare verified local Typhoon models from official upstream sources using [`tools/prepare-models.py`](tools/README.md) (never downloads silently; verifies upstream and exported SHA-256 checksums).
3. Follow the [installation guide](docs/INSTALL.md) to import your verified model folder(s) and grant capture permission.

### Android interface

[Browse the monochrome UI mockups](docs/previews/android-monochrome.html) for Home, recording, transcript history, and AI handoff.

## Privacy and model choices

Runtime transcription runs 100% offline once your local models are imported. Batch **Typhoon ASR Edge** is the default meeting model on both platforms. **Typhoon ASR Edge Streaming** is an optional separate model for Android Quick Conversation and macOS Floating Live Captions. **Whisper Base Q5_1** (MIT) remains an optional experimental batch model on Android. Each saved session records its model attribution.

Quick Conversation turns and Floating Live Captions stay temporary in memory until you explicitly choose **Save**. External handoff (**Google Translate**, **ChatGPT**, **Gemini**, or Android Share) always requires an explicit user action; ThaiBridge never transmits audio or text on its own. [Privacy and recovery details](docs/PRIVACY.md)

## Preview status

**0.5.1 Public Preview (BYOM) is experimental.** Both public platforms use Bring Your Own Model so no Typhoon weights are bundled in public installers or release archives. An initial live microphone test of Android `0.5.1` Quick Conversation (`960 ms` mode) succeeded on a physical Redmi Note 11 Pro 4G; longer endurance sessions, thermal behavior, and broader device compatibility have not yet been validated. The Mac app uses ad-hoc signing and is unnotarized, and selecting a browser can include audio from its other tabs. Streaming keyword boosting, in-app machine translation, speaker diarization, and voice enhancement are not included.

- [0.5.1 Public Preview release notes](docs/guides/RELEASE-NOTES-0.5.1.md) (all changes since public 0.3)
- [Local model preparation tool](tools/README.md) · [Offline model setup & checksums](docs/guides/MODEL-SETUP.md)
- [Build 0.5.1 from pinned sources](docs/guides/BUILD-0.5.1.md) · [Third-party attribution](licenses/README.md)
- [Contributing](CONTRIBUTING.md) · [Security reporting](SECURITY.md)

## License

Project-owned source code is licensed under [Apache 2.0](LICENSE). No Typhoon model weights are distributed in this repository or in public BYOM installers; upstream Typhoon models remain subject to CC BY-SA 4.0 and [OpenTyphoon Terms and Conditions](https://opentyphoon.ai/tac). Optional Whisper Base Q5_1 retains MIT. [Third-party terms](licenses/README.md)
