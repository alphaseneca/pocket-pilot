# Pocket Pilot: Idea Stick

[![CI](https://github.com/alphaseneca/pocket-pilot/actions/workflows/ci.yml/badge.svg)](https://github.com/alphaseneca/pocket-pilot/actions/workflows/ci.yml)
[![License: AGPL v3](https://img.shields.io/badge/License-AGPL_v3-blue.svg)](LICENSE)

Hold the button on your M5StickC Plus, talk, and let go. Your phone turns what you said into text on the device itself. Then it files the note into **your own Notion database**: it reads the database's structure (columns, options, linked projects, and how you filed your recent rows), works out what the note is (its intent) and which project it belongs to, and fills in the columns using only options that already exist. No random tags.

```
M5StickC Plus --(Bluetooth LE, compressed audio)--> Android app
  hold A = record                                    ├─ speech-to-text on the phone (Parakeet or Whisper)
  B = status                                         ├─ Claude or Gemini understands the note (optional)
  deep sleep when idle                               ├─ row in your Notion database (optional)
                                                     └─ notes list; result shown back on the stick
```

Only the text of a note leaves the phone, and only if you add an AI key or connect Notion. Audio never does.

| Folder | What |
|---|---|
| [`firmware/`](firmware) | Stick firmware (PlatformIO, Arduino, M5Unified, NimBLE) |
| [`rn-app/`](rn-app) | Android app (React Native UI, Kotlin engine) |
| [`legacy/flutter-app/`](legacy/flutter-app) | First Flutter version, unmaintained |

## 1. Flash the stick

**Easiest (no tools):** download `IdeaStick-firmware-M5StickCPlus.bin` from the [latest release](https://github.com/alphaseneca/pocket-pilot/releases/latest). Open https://espressif.github.io/esptool-js/ in Chrome, plug in the stick, click **Connect**, add the file at address **0x0**, then click **Program**.

**With PlatformIO:**

```bash
cd firmware && pio run -t upload
```

## 2. Build and install the app (Android)

**React Native version (`rn-app/`, the one installed on the phone).** UI in `rn-app/src` (TypeScript); Bluetooth, transcription, Claude sorting and the background service are native Kotlin in `rn-app/android/app/src/main/java/com/ideastick/ideastick/core`. Needs Node, JDK 17 and the Android SDK (platform 37.0, build-tools 37.0.0, NDK 27.1.12297006, CMake 3.22.1):

```bash
cd rn-app && npm install
./scripts/build-release.sh
adb install -r dist/IdeaStick-1.1.0.apk
```

`build-release.sh` signs with the release key in `rn-app/android/keys/` (`release.jks`, its passwords in `keystore.properties`, and `lineage.bin`, which rotates from the old debug key so existing installs upgrade without losing data). **Back up that folder.** Without it you can't ship updates to the installed app.

**Or** install the APK from the [latest release](https://github.com/alphaseneca/pocket-pilot/releases/latest).

## 3. First run

1. Open the app and allow Bluetooth, notifications and running in the background.
2. Press the big button on the stick once to wake it. The app finds it and pairs automatically.
3. Tap **Download** for the speech model (about 480 MB; use Wi-Fi). The download takes a few minutes, then the app unpacks it once.
4. Optional, **Sorting with AI**: in **Settings**, pick **Claude** or **Gemini** and paste its API key (console.anthropic.com, or aistudio.google.com/apikey). Each note then gets a title, category, priority, tags, due date and next steps. Without a key, notes land in **Inbox**.
5. Optional, **Notion**: notes become rows in your own Notion database. The AI fills that database's columns and only picks options that already exist there (category/type selects, status, tags, and pages in a linked **Projects** database). That is how it separates notes by project and intent.
   1. Create an internal integration at notion.so/profile/integrations and copy its token.
   2. In Notion, open your notes database: **•••** → **Connections** → add the integration. Do the same for the Projects database if notes link to it.
   3. In the app's Settings, paste the token and the database link (**Share** → **Copy link**), then tap **Connect**. The app shows which columns it found.
   4. Option descriptions in Notion (e.g. what "Bug" vs "Idea" means to you) are passed to the AI, so adding them improves sorting. New projects and options are picked up automatically (every 10 minutes, or tap **Refresh**).

## Using it

| Stick | What happens |
|---|---|
| Hold **A** (big button) and talk | Records. Works even from sleep: the press wakes it (the first ~0.5 s may be cut off, so start talking right after pressing) |
| Release **A** | Saved on the stick, then sent to the phone. Clips under 0.6 s are ignored |
| A few seconds later | The screen shows what it became, e.g. `To-do` / `Fix the garage light` |
| Press **B** | Battery, phone link, clips waiting to sync, free memory |
| Phone not nearby | Clips stay on the stick (about 4 minutes of audio). It wakes every 15 min to retry |

## Battery

- The stick runs at 80 MHz and turns the screen off after a few seconds. About 25 s after the last activity it goes into **deep sleep**, and the button wakes it.
- The Bluetooth link is not kept open all the time. Android keeps a low-power "auto connect" request waiting, and when the stick wakes up the phone reconnects in about 1–2 s.
- The phone shows one quiet notification ("Listening for your stick"). That notification keeps the app alive after you close it.

## How notes are sorted with Notion

1. **Structure.** The app reads the database's columns and their types. Select, status and multi-select columns give their option lists, and option descriptions are passed along too. Relation columns (e.g. **Project**) give the page titles in the linked database.
2. **Habits.** It reads your 15 newest rows to see how you file things (e.g. "Order seeds", Type: Errand, Project: Garden).
3. **Understanding.** The AI decides what the note is (bug, idea, errand... in *your* database's words) and which single project it belongs to. Then it fills each column. The answer format only allows existing options, so nothing gets invented.
4. **Checking.** Before writing, the app drops anything that isn't an existing option, a valid date or a real project. Then it creates the row with the cleaned-up text, next steps as to-dos and the original transcript.

The layout is re-read every 10 minutes, so new projects and options are picked up. On the phone, notes can be filtered by category and by project.

## Development

| What | Command | CI |
|---|---|---|
| Firmware unit tests (ADPCM encoder, shared test vectors) | `cd firmware && pio test -e native` | ✓ |
| Firmware build | `cd firmware && pio run -e m5stick-c-plus` | ✓ |
| App: JS tests, types, lint | `cd rn-app && npm test && npx tsc --noEmit && npm run lint` | ✓ |
| App: Kotlin unit tests (Notion schema, AI answer checking, audio, storage) | `cd rn-app/android && ./gradlew :app:testDebugUnitTest` | ✓ |
| App: release APK | `cd rn-app && ./scripts/build-release.sh` | ✓ |

The firmware's encoder and the app's decoder are both tested against the same audio files in `firmware/test/vectors/`, so they can't drift apart.

**Releases:** push a tag like `v1.1.0`. The [release workflow](.github/workflows/release.yml) builds the firmware and a signed APK and attaches both to a GitHub release. APK signing uses these repository secrets:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | `base64 < rn-app/android/keys/release.jks` |
| `ANDROID_LINEAGE_BASE64` | `base64 < rn-app/android/keys/lineage.bin` |
| `ANDROID_KEYSTORE_PASSWORD` | `storePassword` from `rn-app/android/keys/keystore.properties` |
| `ANDROID_KEY_ALIAS` | `keyAlias` from the same file |

Without them, the release still gets the firmware and a debug-signed APK, which is fine for testing but can't update an installed release build.

## Files

- `firmware/src/main.cpp`: stick logic. `firmware/src/adpcm.h`: 4:1 audio compression.
- `rn-app/src/`: screens (TypeScript). `src/filters.ts`: note list filters.
- `rn-app/android/app/src/main/java/com/ideastick/ideastick/core/`: Bluetooth, audio, speech recognition, Notion, AI sorting, pipeline. See [`rn-app/README.md`](rn-app/README.md).
- `rn-app/android/app/src/main/java/com/ideastick/ideastick/`: background service, boot receiver, the bridge to React Native.

## Notes

- AI keys and the Notion token are stored in the app's private storage on your phone. They are only sent to Anthropic, Google or Notion.

## License

[GNU Affero General Public License v3.0](LICENSE). Third-party parts keep their own licences: sherpa-onnx (Apache-2.0), the speech models (see their model cards), React Native (MIT), M5Unified (MIT) and NimBLE-Arduino (Apache-2.0).
