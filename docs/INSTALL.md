# Install ThaiBridge 0.5.1 Public Preview (BYOM)

ThaiBridge uses a **Bring Your Own Model (BYOM)** distribution for public releases. Public installers do **not** bundle Typhoon ASR model weights. Prepare verified model folders locally using [`tools/prepare-models.py`](../tools/README.md) before your first recording.

Download `SHA256SUMS.txt` with your installer and verify the checksum first:

```sh
# macOS (0.5.1 BYOM, build 11)
awk '$2 == "ThaiBridge-0.5.1-macos.dmg"' SHA256SUMS.txt | shasum -a 256 -c -
# Android (0.5.1 BYOM, versionCode 12)
awk '$2 == "thaibridge-0.5.1-preview.1.apk"' SHA256SUMS.txt | shasum -a 256 -c -
```

Continue only after your installer reports `OK`.

## 1. Prepare Local Models (Once per Machine)

Follow [`tools/README.md`](../tools/README.md) or [Offline model setup](guides/MODEL-SETUP.md) to convert the official upstream Typhoon checkpoints into verified four-file folders:

- Batch meeting model: `edge-export/` (`config.json`, `model.safetensors`, `tokenizer.json`, `vocab.json`)
- Optional streaming model (Quick Conversation & Floating Live Captions): `edge-streaming-f32/` (`config.json`, `model.safetensors`, `tokenizer.json`, `vocab.json`)

## 2. Apple Silicon macOS (`0.5.1` BYOM, `build 11`)

1. Use an Apple Silicon Mac running macOS 15 or later. Quit older ThaiBridge versions, open the verified `ThaiBridge-0.5.1-macos.dmg`, and drag **ThaiBridge 0.5.1 Preview** into **Applications**.
   - The app uses local ad-hoc signing and is unnotarized. If macOS blocks the launch, follow Apple’s **Privacy & Security → Open Anyway** instructions only for the verified installer. [Apple launch guidance](https://support.apple.com/en-us/102445)
2. **Upgrading from an earlier preview:** Existing sessions, manual edits, custom vocabulary, preferences, and any previously imported models in `Application Support/ThaiBridge/` are preserved.
   - **Ad-hoc Screen Recording permission note:** If you previously granted **Screen & System Audio Recording** to an older ad-hoc ThaiBridge build and macOS denies access after upgrading, open **System Settings → Privacy & Security → Screen & System Audio Recording**, remove the stale ThaiBridge entry (`−`), add the new app from `/Applications` (`+`), then quit and reopen ThaiBridge.
3. **Import local models:** On a fresh BYOM install, Home shows a **Model setup required** prompt. Open **Models** (or click **Import Edge folder…** on Home) and select your verified `edge-export/` folder. To use optional **Floating Live Captions**, also click **Import streaming folder…** and select your verified `edge-streaming-f32/` folder. ThaiBridge validates exact byte sizes and SHA-256 checksums and copies the models into private app storage so future upgrades preserve them.
4. Select a running application to capture and start transcribing offline.

## 3. Android (`0.5.1` BYOM, `versionCode = 12`)

1. Use an ARM64 device running Android 9 (`API 28`) or later. Open the APK from your downloads and grant installation permission to the file opener if prompted.
2. **Upgrading from 0.3 / 0.4.x / 0.5.0 / 0.5.1 personal preview:** Finish any active recording, then install over `org.thaibridge.app`. `versionCode = 12` preserves the original release signing certificate. Stop if Android reports a signing mismatch. Existing sessions, manual edits, keyword boosts, custom vocabulary, preferences, prompts, and imported models are preserved.
3. **Import local models:** Copy your verified `edge-export/` folder (and optional `edge-streaming-f32/` folder) to local phone storage.
   - Batch Edge: **Model setup** on Home or **Settings → Import model files → Import Edge** → select `edge-export/`.
   - Optional keyword boosting verifiers (BYOM): The public APK does not bundle acoustic keyword verifiers. If you want Edge keyword boosting, prepare `kws_verifier.json` and `kws_verifier_stage1.json` locally with `tools/prepare-models.py batch --with-keyword-verifiers` and either import them alongside `edge-export/` or import the folder directly from **Settings → Custom vocabulary → Import verifiers folder…**.
   - Optional Streaming (Quick Conversation): **Quick Conversation → Import streaming pack** → select `edge-streaming-f32/`.
   - Optional experimental Whisper (MIT): extract `whisper-base-q5_1-android-0.3.0-preview.1.zip` and choose **Import Whisper** → select `ggml-base-q5_1.bin`.
4. Allow microphone access and the recording notification when prompted.
