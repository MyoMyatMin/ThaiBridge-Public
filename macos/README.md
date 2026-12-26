# ThaiBridge for macOS

The 0.3.0 Public Preview 1 candidate runs on Apple Silicon with macOS 15 or later. It shares the local session and preference stores with the 0.2 preview. Quit one version before opening the other.

[Install and manually test](../docs/guides/THAIBRIDGE-0.3-PREVIEW.md#macos-on-apple-silicon) · [Build and package](../docs/guides/BUILD-0.3.md#macos-build-and-packaging) · [Privacy and recovery](../docs/PRIVACY.md)

Capture uses ScreenCaptureKit and requires Screen & System Audio Recording access. The app records audio from a selected application and performs recognition locally with the bundled Typhoon ASR Edge export. If the selected application is a browser, its other tabs may be included. OS sleep or source termination can interrupt capture. Pending audio is discarded after interruption on restart. Readable finalized transcript sections remain available, including when another section is corrupt.
