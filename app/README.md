# Pocket Pilot app (React Native + Kotlin)

The UI is TypeScript in `src/`. The parts that must keep running with the app closed are native Kotlin in `android/app/src/main/java/com/pocketpilot/app/core/`:

| File | What it does |
|---|---|
| `StickLink.kt` | Bluetooth LE link to the stick: clip transfer, acks, time sync, status messages |
| `Audio.kt` | IMA-ADPCM decoder, WAV files, speech detection (silent recordings are dropped) |
| `PhoneRecorder.kt` | Records from the phone's microphone (16 kHz mono) |
| `Transcriber.kt` | On-phone speech recognition (sherpa-onnx: Parakeet, Whisper or Nepali IndicConformer) |
| `Brain.kt` | The second brain on the phone: Areas, Goals, Projects, Resources and GTD tasks, with changes waiting for Notion |
| `Notes.kt` | Notes and where each is filed |
| `Organizer.kt` | Claude or Gemini files a note with PARA + GTD, limited to places that exist |
| `ActivityLog.kt` | What happened to each note, including the AI's prompt and answer |
| `Notion.kt` | Small Notion API client |
| `SecondBrain.kt` | Finds or creates the six Notion databases, writes notes/tasks/projects, reads back edits |
| `Prefs.kt` | Settings and keys in the app's private storage |
| `Engine.kt` | Pipeline and sync: stick or phone → audio → transcript → filed → Notion, offline-first |

Outside `core/`: `PocketPilotModule.kt` (bridge to React Native), `KeepAliveService.kt` and `BootReceiver.kt` (keep the stick link alive), `RecordService.kt` (microphone foreground service), `RecordActivity.kt` (invisible activity behind the widget, the shortcut and the `TOGGLE_RECORDING` intent), `RecordWidget.kt` (home-screen widget).

```bash
npm ci
npm test               # JS unit tests
npx tsc --noEmit       # type check
npm run lint
cd android && ./gradlew :app:testDebugUnitTest   # Kotlin unit tests
cd .. && ./scripts/build-release.sh              # signed APK in dist/
```

Needs Node 22+, JDK 17 and the Android SDK (platform 37.0, build-tools 37.0.0, NDK 27.1.12297006, CMake 3.22.1). The first Gradle run downloads the sherpa-onnx AAR (52 MB, checked by SHA-256).

Release builds are shrunk with R8 (`android/app/proguard-rules.pro` keeps sherpa-onnx, the Anthropic SDK and the app's own classes). If you add a library that uses reflection or JNI, add keep rules there and try the release APK on a phone. `scripts/build-release.sh` signs with the key in `android/keys/`, which is not in git.
