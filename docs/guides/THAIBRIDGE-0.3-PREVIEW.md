# Install and manually test 0.3.0 Public Preview 1

From the folder containing all release assets and SHA256SUMS.txt, run:

```sh
shasum -a 256 -c SHA256SUMS.txt
```

If you downloaded only one installer, use the single-file verification in the [installation guide](../INSTALL.md). Use short, authorized Thai speech for acceptance. Keep any shared screenshots or notes free of private transcript text.

## Android in-place upgrade

1. In 0.2, finish any recording and note two existing session titles, your default model, one custom prompt and the installed-model states. If you need an independent text copy of a session, export it locally before updating.
2. Install the signed APK over the existing `org.thaibridge.app` package. With the phone connected over ADB, run `adb -s <current-device-serial> install -r thaibridge-0.3.0-preview.1.apk` (replace the placeholder with the serial shown by `adb devices -l`). The preview advances Android version code from 4 to 5 with the same signer. Stop on a signing or version error. Keep the existing app and its data installed.
3. Open the app. Verify the noted History entries, model settings, custom prompt and imported models. Open an existing transcript and check timestamps and text. Check both themes and bottom tabs.
4. With wireless connectivity off, record a few seconds of Thai speech with the default Edge model. Pause and resume, stop, and verify finalized text, session model details and local copy/export. Restore connectivity if you need external destination apps.
5. In **Use with AI**, check payload preview, selected-section scope, English and Burmese prompts, and the ChatGPT/Gemini destination selector. Use a harmless synthetic transcript for any external-app check. Verify **Copy & open** leaves the payload for you to paste.
6. On a spare device or a separate empty profile, verify the Home setup prompt before recording. Import the [pinned Edge files](MODEL-SETUP.md), then start a short recording. Check that corrupt or incomplete copies are rejected. If you already use Whisper, confirm it remains selectable as Experimental and choosing it for one session leaves the default intact.

## macOS on Apple Silicon

1. Quit any earlier ThaiBridge version. Open the verified DMG and drag **ThaiBridge 0.3.0 Preview 1** into Applications. Keep the earlier preview available. The app is ad-hoc signed. If macOS requests approval, use its normal **Privacy & Security → Open Anyway** flow for the verified candidate.
2. Launch. Verify 0.2 sessions and preferences are visible. If requested, grant **Screen & System Audio Recording** permission, then reopen the preview if macOS prompts.
3. Select one application with short, authorized Thai audio. Start, pause, resume, bookmark and stop. Check the transcript and reopen it. Verify search, edit/reset, local export and AI Assist using harmless text. Audio selection is app-wide. Other tabs in the selected browser may be included.
4. For an optional interruption check, use a disposable session with a committed transcript section. Quit the preview during that session and relaunch. Check that the saved text remains readable and the session is marked interrupted. Unfinished audio cannot be recovered on macOS.
5. Record pass/fail and any permission or packaging issue. Malformed-file handling is covered by a synthetic regression suite. Keep your personal storage intact during testing.
