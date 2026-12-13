# Pocket Pilot app (React Native + Kotlin)

The UI is TypeScript in `src/`. The parts that must keep running with the app closed are native Kotlin in `android/app/src/main/java/com/pocketpilot/app/core/`:

| File | What it does |
|---|---|
| `StickLink.kt` | Bluetooth LE link to the stick: clip transfer, acks, time sync, status messages |
| `Audio.kt` | IMA-ADPCM decoder, WAV files |
| `Transcriber.kt` | On-phone speech recognition (sherpa-onnx: Parakeet, Whisper or Nepali IndicConformer) |
| `Brain.kt` | The second brain on the phone: Areas, Goals, Projects, Resources and GTD tasks, with changes waiting for Notion |
| `Notes.kt` | Notes and where each is filed |
| `Organizer.kt` | Claude or Gemini files a note with PARA + GTD, limited to places that exist |
| `ActivityLog.kt` | What happened to each note, including the AI's prompt and answer |
| `Notion.kt` | Small Notion API client |
| `SecondBrain.kt` | Finds or creates the six Notion databases, writes notes/tasks/projects, reads back edits |
| `Engine.kt` | Pipeline and sync: stick → audio → transcript → filed → Notion, offline-first |

```bash
npm ci
npm test               # JS unit tests
npx tsc --noEmit       # type check
npm run lint
cd android && ./gradlew :app:testDebugUnitTest   # Kotlin unit tests
cd .. && ./scripts/build-release.sh              # signed APK in dist/
```

Needs Node 22+, JDK 17 and the Android SDK (platform 37.0, build-tools 37.0.0, NDK 27.1.12297006, CMake 3.22.1). The first Gradle run downloads the sherpa-onnx AAR (52 MB, checked by SHA-256).
