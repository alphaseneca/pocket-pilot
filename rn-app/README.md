# Idea Stick app (React Native + Kotlin)

The UI is TypeScript in `src/`. The parts that must keep running with the app closed are native Kotlin in `android/app/src/main/java/com/ideastick/ideastick/core/`:

| File | What it does |
|---|---|
| `StickLink.kt` | Bluetooth LE link to the stick: clip transfer, acks, time sync, status messages |
| `Audio.kt` | IMA-ADPCM decoder, WAV files |
| `Transcriber.kt` | On-phone speech recognition (sherpa-onnx: Parakeet or Whisper) |
| `Notion.kt` | Reads your database (columns, options, linked projects, recent rows) and creates rows |
| `Organizer.kt` | Claude or Gemini fills in that database's columns from the transcript |
| `Engine.kt` | Pipeline: stick → audio → transcript → sorted → Notion |

```bash
npm ci
npm test               # JS unit tests
npx tsc --noEmit       # type check
npm run lint
cd android && ./gradlew :app:testDebugUnitTest   # Kotlin unit tests
cd .. && ./scripts/build-release.sh              # signed APK in dist/
```

Needs Node 22+, JDK 17 and the Android SDK (platform 37.0, build-tools 37.0.0, NDK 27.1.12297006, CMake 3.22.1). The first Gradle run downloads the sherpa-onnx AAR (52 MB, checked by SHA-256).
