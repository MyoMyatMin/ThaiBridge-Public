# Install ThaiBridge Public Preview 1

Download `SHA256SUMS.txt` with your installer. From the download directory, verify just the installer you selected:

```sh
# Android
awk '$2 == "thaibridge-0.3.0-preview.1.apk"' SHA256SUMS.txt | shasum -a 256 -c -
# macOS
awk '$2 == "ThaiBridge-0.3.0-preview.1.dmg"' SHA256SUMS.txt | shasum -a 256 -c -
```

Continue after your installer reports `OK`.

## Android

1. Use an ARM64 device running Android 9 or later. Open the APK from your downloads and grant installation permission to the file opener if prompted.
2. For a previous ThaiBridge install, finish the active session and install over the existing package. Version code 5 uses the accepted Android 0.2 signing certificate. Stop if Android reports a signing mismatch. Keep your existing installation and data intact.
3. In ThaiBridge, select **Model setup** on Home or **Settings → Import model files**. For the release Edge archive, extract it and copy its `edge-export` folder to local phone storage. Choose **Import Edge** and select that folder. For the optional Whisper archive, extract it and choose **Import Whisper**, then select `ggml-base-q5_1.bin`. [Sources and file checksums](guides/MODEL-SETUP.md)
4. Allow microphone access and the recording notification when prompted. Start a short recording. ThaiBridge writes finalized segments into local History.

## Apple Silicon macOS

1. Use macOS 15 or later. Quit older ThaiBridge versions, open the verified DMG, and drag **ThaiBridge 0.3.0 Preview 1** into **Applications**. The app uses ad-hoc signing and is unnotarized. If macOS blocks the launch, follow Apple’s **Privacy & Security → Open Anyway** instructions only for the verified installer. Managed Macs can restrict this option. [Apple launch guidance](https://support.apple.com/en-us/102445)
2. Follow the app prompt for **Screen & System Audio Recording** access. Reopen the app if requested.
3. Select an application to capture. The bundled Typhoon ASR Edge model works offline.

For the upgrade, fresh import and recovery test cases, see the [manual acceptance guide](guides/THAIBRIDGE-0.3-PREVIEW.md).
