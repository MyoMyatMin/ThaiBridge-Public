# ThaiBridge 0.3.0 Public Preview 1

This experimental prerelease follows the accepted Android and macOS 0.2 previews. Personal acceptance testing is deferred.

- **Android** uses version code 5 and the existing package and signer. Home guides users without models to verified local import. Typhoon ASR Edge is the default for a new install. Whisper Base Q5_1 remains Experimental. Existing sessions, settings, custom prompts and model paths are retained by the in-place update.
- **macOS** isolates damaged session data during startup. Readable transcript segments stay available, missing or damaged metadata can be reconstructed when text exists, and unfinished audio is discarded. The prior preview's shared session and preference locations are preserved.
- **Both platforms** transcribe locally. Explicit copy and external AI handoff remain available. See the [privacy details](../PRIVACY.md) and [manual acceptance sequence](THAIBRIDGE-0.3-PREVIEW.md).

**Limits.** Thai–English terminology, long sessions, broad device coverage and macOS cross-app isolation still need wider validation. Android first-run import requires local model files. macOS uses app-wide audio capture, ad-hoc signing, and no Apple notarization. An interrupted recording can lose audio that was never durably queued. Project-owned source uses [Apache 2.0](../../LICENSE). The Android model packages and bundled Mac model retain the terms in the [third-party notices](../../licenses/README.md).
