# Notes for coding agents

Pocket Pilot is a voice-note system: an **M5StickC Plus** records while its button is held and sends the audio over Bluetooth LE to an **Android app**. The app transcribes on the phone, files the note into a PARA second brain (optionally with Claude or Gemini) and mirrors it to Notion. The user-facing guide is [README.md](README.md). This file covers how to work on the code.

## Layout

| Path | What |
|---|---|
| `firmware/` | Stick firmware: PlatformIO, Arduino, M5Unified, NimBLE. `src/main.cpp` is the logic, `src/adpcm.h` the 4:1 audio codec |
| `app/` | The only app: React Native 0.88 (TypeScript UI in `app/src`) with a native Kotlin engine |
| `app/android/app/src/main/java/com/pocketpilot/app/core/` | Engine: BLE link, audio, speech recognition, AI filing, local brain, Notion, log. File table in [app/README.md](app/README.md) |
| `app/android/app/src/main/java/com/pocketpilot/app/` | Android glue: RN bridge (`PocketPilotModule`), keep-alive and boot, phone recording (`RecordService`, `RecordActivity`, `RecordWidget`) |
| `.github/workflows/` | `ci.yml` (every push and PR), `release.yml` (tags `v*`) |

There is no iOS app and no Flutter app. Don't add either back, and don't keep "legacy" copies of removed code.

## Setup on a new machine

- Node 22+, JDK 17, Android SDK (platform 37.0, build-tools 37.0.0, NDK 27.1.12297006, CMake 3.22.1), PlatformIO for firmware.
- Export `JAVA_HOME` (JDK 17) and `ANDROID_HOME` before Gradle. Gradle runs with `-Xmx4096m`; R8 runs out of memory at 2 GB.
- `cd app && npm ci`. The first Gradle run downloads the sherpa-onnx AAR (52 MB, SHA-256 checked) into `app/android/app/libs/`.
- **Release signing key:** `app/android/keys/` (`release.jks` + `keystore.properties`) is not in git and must be copied from the old machine by the user. Without it `scripts/build-release.sh` fails, and builds signed with another key can't update the installed app. Never commit it, print its passwords or add it as a CI secret.
- The repo uses **SHA-256 git objects**. `actions/checkout` can't handle that, so CI checks out with plain `git` (see the workflows). Keep that.

## Commands

```bash
cd firmware && pio test -e native                    # firmware unit tests
cd firmware && pio run -e m5stick-c-plus             # firmware build
cd app && npx tsc --noEmit && npm run lint && npm test
cd app/android && ./gradlew :app:testDebugUnitTest   # Kotlin unit tests
cd app && ./scripts/build-release.sh                 # signed APK -> app/dist/PocketPilot-<version>.apk
```

All of these run in CI except the signed build (CI builds a debug-signed release APK). Lint warnings about inline styles are known; errors are not allowed.

## Testing on the phone

- The test phone is a Xiaomi (HyperOS). Install with `adb install -r app/dist/PocketPilot-<version>.apk`; Xiaomi may show an "Install via USB" prompt on the phone that the user must tap, so an install can look stuck.
- Xiaomi blocks simulated taps (`adb shell input`), so UI actions need the user. Screenshots work: `adb exec-out screencap -p > shot.png`.
- Logs: `adb logcat -s PocketPilot`. The engine prints a status line on start (link, model, notes by stage, Notion).
- Wireless: Settings → Developer options → Wireless debugging → "Pair device with pairing code", then `adb pair <ip:port> <code>` and `adb connect <ip:port>` (the connect port differs from the pairing port and changes). Ask the user for these; don't store them in the repo.

## Rules for changes

- **Commits:** Conventional Commits (`type(scope): summary`, under 72 chars, imperative). No co-author or attribution trailers. Commit or push only when the user asks.
- **Secrets:** the user types API keys and Notion tokens into the app themselves. Never put keys, tokens, keystore passwords or personal data in code, tests, logs or commits. Scan the staged diff before committing.
- **Offline first:** everything is saved on the phone first; network work (AI filing, Notion) is queued and retried. A change made on the phone and not yet synced wins over Notion.
- **Notion:** the app adapts to the user's existing PARA workspace (close to Thomas Frank's template, but names and options may differ and change). It finds databases by name and relations, maps values onto existing select/status options via synonyms, re-reads the layout on start and every 10 minutes, and **never adds, renames or deletes** columns or options in databases it didn't create. Extra information goes into the page body.
- **AI filing:** the AI may only name places that exist; unsure notes go to the Inbox with a suggestion. No free-form tags or categories.
- **Recording:** the in-app button is hold-to-talk only (press = record, release = save). Recordings with no speech, or whose transcript is empty or only fillers, are deleted, not kept or tagged. The widget is tap-to-start/tap-to-save because widgets can't detect holds. Other triggers use the `com.pocketpilot.app.TOGGLE_RECORDING` intent.
- **UI copy:** short labels only. The user dislikes helper paragraphs and explanatory text in the app.
- **APK size matters.** Release builds use R8 and resource shrinking, store native libs compressed and drop unused sherpa-onnx libraries (`app/android/app/build.gradle`). When adding a library that uses reflection or JNI, add keep rules to `app/android/app/proguard-rules.pro` and test the release build on the phone, not just the debug build.
- **Licences:** the project is AGPL-3.0. Don't copy code from repositories without a compatible licence.

## Open items

- Not yet confirmed on the phone: the home-screen widget, the "Record note" shortcut, Nepali transcription end to end, and AI filing with a real key in the R8-shrunk build.
- CI warns that some actions (cache, setup-python, upload-artifact, setup-gradle) still target Node 20; bump them when newer majors are out.
- An iPhone Action Button trigger would need an iOS app or Shortcut, which doesn't exist.
