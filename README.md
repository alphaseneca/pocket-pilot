# Pocket Pilot

[![CI](https://github.com/alphaseneca/pocket-pilot/actions/workflows/ci.yml/badge.svg)](https://github.com/alphaseneca/pocket-pilot/actions/workflows/ci.yml)
[![License: AGPL v3](https://img.shields.io/badge/License-AGPL_v3-blue.svg)](LICENSE)

Hold the button on your M5StickC Plus (or the record button in the app), talk, and let go. Your phone turns what you said into text on the device itself (English or Nepali), then files it into a **second brain** built on Tiago Forte's **PARA** method: each note goes to the Project it moves forward, the Area of your life it belongs to, a Resource topic, or the Inbox. Spoken to-dos become **GTD** tasks (next action, waiting for, someday), each note gets a title that states its point, a short summary and key points, and links to related notes. No random tags.

It works offline: everything lives on the phone first, waits for the internet if needed, and is mirrored to your PARA databases in **Notion** (e.g. Thomas Frank's PARA template) when you connect it. Every step is logged, so you can see why a note went where it did and tune the AI's instructions.

```
M5StickC Plus --(Bluetooth LE, compressed audio)--> Android app
  hold A = record                                    ├─ speech-to-text on the phone (English or Nepali)
  B = status                                         ├─ Claude or Gemini files it with PARA + GTD (optional)
  deep sleep when idle                               ├─ or record on the phone: app, widget, shortcut
                                                     ├─ second brain on the phone (works offline)
                                                     ├─ mirrored to Notion (optional)
                                                     └─ where it went is shown back on the stick
```

Only the text of a note leaves the phone, and only if you add an AI key or connect Notion. Audio never does.

| Folder | What |
|---|---|
| [`firmware/`](firmware) | Stick firmware (PlatformIO, Arduino, M5Unified, NimBLE) |
| [`app/`](app) | Android app (React Native UI, Kotlin engine) |

## 1. Flash the stick

**Easiest (no tools):** download `PocketPilot-firmware-M5StickCPlus.bin` from the [latest release](https://github.com/alphaseneca/pocket-pilot/releases/latest). Open https://espressif.github.io/esptool-js/ in Chrome, plug in the stick, click **Connect**, add the file at address **0x0**, then click **Program**.

**With PlatformIO:**

```bash
cd firmware && pio run -t upload
```

## 2. Build and install the app (Android)

**The app (`app/`).** UI in `app/src` (TypeScript); Bluetooth, recording, transcription, AI filing, Notion sync and the background service are native Kotlin in `app/android/app/src/main/java/com/pocketpilot/app/core`. Needs Node, JDK 17 and the Android SDK (platform 37.0, build-tools 37.0.0, NDK 27.1.12297006, CMake 3.22.1):

```bash
cd app && npm install
./scripts/build-release.sh
adb install -r dist/PocketPilot-*.apk
```

`build-release.sh` signs with the release key in `app/android/keys/` (`release.jks` and its passwords in `keystore.properties`). **Back up that folder.** Without it you can't ship updates to the installed app.

**Or** install the APK from the [latest release](https://github.com/alphaseneca/pocket-pilot/releases/latest).

## 3. First run

1. Open the app and allow Bluetooth, notifications and running in the background.
2. Press the big button on the stick once to wake it. The app finds it and pairs automatically.
3. Tap **Download** for the speech model (use Wi-Fi). In **Settings** pick English (Parakeet, about 480 MB, or Whisper base, about 210 MB) or **Nepali** (AI4Bharat IndicConformer, about 680 MB).
4. Open **Brain** and add your Areas (e.g. Health, Work, Family), your active Projects (with the outcome and deadline) and Resources. Clear names and descriptions help the AI file notes. If you connect Notion, the ones already in Notion are brought in.
5. Optional, **AI**: in **Settings**, pick **Claude** or **Gemini** and paste its API key (console.anthropic.com, or aistudio.google.com/apikey). Choose whether titles, summaries and tasks are written in English, Nepali or the language you spoke. Without a key, notes wait in the **Inbox** and you file them with **Move to…**.
6. Optional, **Notion**: at notion.so/developers/tokens tap **New token**, pick the **Notion API** capability and copy the token. In Settings, paste it and tap **Find my second brain**. The token sees what you can see, so nothing needs sharing. The app lists which of your databases it uses.

## Using it

**On the phone:** hold the round button at the bottom of the app and talk, let go to save. You can also add the **Record** widget to your home screen (tap to start, tap again to save) or long-press the app icon for **Record note**. Button-mapping apps (Key Mapper, Tasker, the Xiaomi button shortcut) can start and stop a recording by sending the intent `com.pocketpilot.app.TOGGLE_RECORDING`. Recordings with nothing said in them are deleted.

| Stick | What happens |
|---|---|
| Hold **A** (big button) and talk | Records. Works even from sleep: the press wakes it (the first ~0.5 s may be cut off, so start talking right after pressing) |
| Release **A** | Saved on the stick, then sent to the phone. Clips under 0.6 s are ignored |
| A few seconds later | The screen shows where it went, e.g. `Website relaunch` / `Short demos sell better than slides`, or `Inbox` / … when the AI wasn't sure |
| Press **B** | Battery, phone link, clips waiting to sync, free memory |
| Phone not nearby | Clips stay on the stick (about 4 minutes of audio). It wakes every 15 min to retry |

## Battery

- The stick runs at 80 MHz and turns the screen off after a few seconds. About 25 s after the last activity it goes into **deep sleep**, and the button wakes it.
- The Bluetooth link is not kept open all the time. Android keeps a low-power "auto connect" request waiting, and when the stick wakes up the phone reconnects in about 1–2 s.
- The phone shows one quiet notification ("Listening for your stick"). That notification keeps the app alive after you close it.

## How the second brain works

| Method | What it does in Pocket Pilot |
|---|---|
| **PARA** (Tiago Forte) | Notes are organized by how actionable they are: a **Project** (short effort with a goal and an end), else an **Area** (ongoing responsibility), else a **Resource** (topic of interest), else the **Inbox**. Finished or inactive things are archived, not deleted. |
| **GTD** (David Allen) | Actions in a note become **Tasks**: *Next action*, *Waiting for* (who you're waiting on), *Someday/Maybe*, *Done*, with due dates and the project or area they belong to. |
| **Zettelkasten / evergreen notes** | One idea per note, a title that states the point, links to up to three related earlier notes. |
| **Progressive summarization** | Every note has a summary on top, key points, the full note with key phrases in **bold**, an English translation for Nepali notes, and the original words. |
| **PPV Goals** (August Bradley) | Projects can belong to a **Goal**, and goals to an Area, so you can see what your work adds up to. |

**Filing.** The AI only sees your active places (with their descriptions, outcomes and deadlines) and recent note titles, and its answer can only name those, so nothing gets invented. When it's sure, the note is filed; when it's guessing, the note waits in the **Inbox** with a suggestion that you accept, change or archive in the Inbox review. It may also suggest a new project, which you create with one tap.

**Offline.** Speech recognition runs on the phone. Without internet, notes are saved and wait to be sorted. Every change you make (moving, archiving, renaming, task status, new projects) is kept on the phone and sent to Notion later. Edits made in Notion to Areas, Goals, Projects and Resources are pulled back every 10 minutes, but a change you made on the phone and haven't synced yet wins.

**Notion.** The app searches your workspace for your PARA databases by name and by how they link to each other (Projects, Areas, Resources, Notes, Tasks, Goals), including Thomas Frank's template, where Areas and Resources share one database with a Type column. It writes into your own columns and options (e.g. *Next action* becomes your *Not started*, *On hold* your *Someday*, archived ticks your *Archive* box) and never adds, renames or deletes columns or options. What your template has no column for (summary, key points, translation, waiting on) goes into the page. A database you don't have, like Goals, stays on the phone; to have the app create missing ones, add a page link in Settings.

**Log and instructions.** **Log** shows each step for each note: transcription, the exact instructions and note the AI got, its raw answer, where the note was filed, your moves, and Notion syncs. Under **Settings → AI instructions** you can add your own rules (e.g. "invoices go to Area: Finance") or replace the built-in instructions. Each saved version gets a number. **Re-run with current instructions** on a note shows the old and new filing side by side, and you choose whether to apply it.

**Nepali.** The Nepali model is AI4Bharat's IndicConformer 600M (MIT licence), converted for sherpa-onnx by [Sporer](https://huggingface.co/Sporer/sherpa-onnx-indic-conformer-600m-ctc-ne-int8) and pinned to one revision with SHA-256 checks. It writes Devanagari, including English words you mix in (e.g. "मिटिङ"). Claude or Gemini read it as the English words they are.

## Development

| What | Command | CI |
|---|---|---|
| Firmware unit tests (ADPCM encoder, shared test vectors) | `cd firmware && pio test -e native` | ✓ |
| Firmware build | `cd firmware && pio run -e m5stick-c-plus` | ✓ |
| App: JS tests, types, lint | `cd app && npm test && npx tsc --noEmit && npm run lint` | ✓ |
| App: Kotlin unit tests (second brain, Notion setup and writing, AI answer checking, log, audio, storage) | `cd app/android && ./gradlew :app:testDebugUnitTest` | ✓ |
| App: release APK | `cd app && ./scripts/build-release.sh` | ✓ |

The firmware's encoder and the app's decoder are both tested against the same audio files in `firmware/test/vectors/`, so they can't drift apart.

**Releases:** push a tag like `v0.1.0` (it must match `versionName` in `app/android/app/build.gradle`). The [release workflow](.github/workflows/release.yml) builds the firmware and the APK and attaches both to a GitHub release. No secrets are needed. The release APK is signed with the generic React Native test key: it installs fine on a new phone but can't update a phone that already has a build signed with your own key. Build those updates locally with `app/scripts/build-release.sh`, which uses the key in `app/android/keys/`.

## Files

- `firmware/src/main.cpp`: stick logic. `firmware/src/adpcm.h`: 4:1 audio compression.
- `app/src/`: screens (TypeScript). `src/filters.ts`: note list filters.
- `app/android/app/src/main/java/com/pocketpilot/app/core/`: Bluetooth, audio, speech recognition, Notion, AI sorting, pipeline. See [`app/README.md`](app/README.md).
- `app/android/app/src/main/java/com/pocketpilot/app/`: background service, boot receiver, phone recording (service, widget, shortcut), the bridge to React Native.
- [`AGENTS.md`](AGENTS.md): notes for working on the code (setup, testing on the phone, project rules).

## Notes

- AI keys and the Notion token are stored in the app's private storage on your phone. They are only sent to Anthropic, Google or Notion.
- The release APK is about 26 MB (arm64 phones only). Speech models are downloaded separately in Settings.

## License

[GNU Affero General Public License v3.0](LICENSE). Third-party parts keep their own licences: sherpa-onnx (Apache-2.0), the speech models (see their model cards), React Native (MIT), M5Unified (MIT) and NimBLE-Arduino (Apache-2.0).
