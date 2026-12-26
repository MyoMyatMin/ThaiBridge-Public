# ThaiBridge

Offline Thai speech-to-text for Android and Apple Silicon macOS.

ThaiBridge records from the Android microphone or from a selected Mac application. It transcribes locally with Typhoon ASR Edge and keeps transcripts in local session history. Use **Copy**, **Export**, or **Copy & open** when you want to work with the text elsewhere.

| Platform | What it does | Requirements |
| --- | --- | --- |
| Android | Microphone capture, timestamped transcripts, model import, and optional interrupted-session audio recovery | ARM64, Android 9 or later |
| macOS | Selected-application audio capture, bookmarks, transcript editing, and AI Assist | Apple Silicon, macOS 15 or later |

## Get started

1. Download the APK or DMG and verify it against `SHA256SUMS.txt` from the release.
2. Follow the [installation guide](docs/INSTALL.md) to grant capture permission and start a session.
3. On Android, [import a verified model](docs/guides/MODEL-SETUP.md) from local storage. The macOS DMG includes Typhoon ASR Edge.

### Android interface

[Browse the approved monochrome mockups](docs/previews/android-monochrome.html) for Home, recording, transcript history, and AI handoff.

<details>
<summary>Earlier preview screenshots of model settings and recording setup</summary>

<img src="docs/images/android-model-settings-0.1.png" alt="Earlier Android preview model settings with Edge and experimental Whisper" width="220">
<img src="docs/images/android-recording-setup-0.1.png" alt="Earlier Android preview recording setup and recovery consent" width="220">

</details>

## Privacy and model choices

Recognition runs offline once the model is available. Typhoon ASR Edge is the initial default on Android. Whisper Base Q5_1 is an experimental option. Each recording records its model attribution.

ChatGPT and Gemini handoff uses the clipboard and opens your chosen destination. You decide what to paste and submit. Android Share sends the selected text to the app you choose. Shared text and exported files are handled by their destination. [Privacy and recovery details](docs/PRIVACY.md)

## Preview status

**0.3.0 Public Preview 1 is experimental.** Personal acceptance testing is deferred. Thai–English technical terms may be misrecognized. On macOS, selecting a browser can include audio from its other tabs. The Mac app uses ad-hoc signing and is unnotarized. Broader device coverage and long-session behavior need further validation. Local translation, floating subtitles, and speaker diarization are future work.

- [Release notes](docs/guides/RELEASE-NOTES-0.3.md) and [manual acceptance guide](docs/guides/THAIBRIDGE-0.3-PREVIEW.md)
- [Build from pinned sources](docs/guides/BUILD-0.3.md) and [third-party attribution](licenses/README.md)
- [Contributing](CONTRIBUTING.md) and [security reporting](SECURITY.md)

## License

Project-owned source code is licensed under [Apache 2.0](LICENSE). The Edge export retains CC BY-SA 4.0, and Whisper Base Q5_1 retains MIT. [Third-party terms](licenses/README.md)
