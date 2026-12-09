// Host check of the audio chain: stick ADPCM -> phone decode -> WAV -> sherpa-onnx.
// Needs the Parakeet model unpacked locally; skipped when it is missing.
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:idea_stick/audio/adpcm.dart';
import 'package:idea_stick/stt/transcriber.dart';
import 'package:sherpa_onnx/sherpa_onnx.dart' as sherpa;

const modelDir = String.fromEnvironment('MODEL_DIR');
const clipPath = String.fromEnvironment('CLIP');
const libDir = String.fromEnvironment('SHERPA_LIB');

void main() {
  test('decode + transcribe a clip from the stick encoder', () async {
    final adpcm = File(clipPath).readAsBytesSync();
    final samples = normalize(decodeAdpcm(Uint8List.fromList(adpcm)));
    final wavPath = '${Directory.systemTemp.path}/clip.wav';
    await writeWav(wavPath, samples, 16000);
    final wav = readWav(wavPath);
    expect(wav.samples.length, adpcm.length * 2);

    sherpa.initBindings(libDir);
    final m = speechModels.first;
    final r = sherpa.OfflineRecognizer(sherpa.OfflineRecognizerConfig(
      model: sherpa.OfflineModelConfig(
        transducer: sherpa.OfflineTransducerModelConfig(
          encoder: '$modelDir/${m.files['encoder']}',
          decoder: '$modelDir/${m.files['decoder']}',
          joiner: '$modelDir/${m.files['joiner']}',
        ),
        tokens: '$modelDir/${m.files['tokens']}',
        modelType: 'nemo_transducer',
        numThreads: 4,
        debug: false,
      ),
    ));
    final sw = Stopwatch()..start();
    final text = transcribeSamples(r, wav.samples, wav.sampleRate);
    print('TRANSCRIPT (${sw.elapsedMilliseconds} ms for ${wav.samples.length / 16000} s): $text');
    expect(text.toLowerCase(), contains('old portrait'));
  }, skip: modelDir.isEmpty);
}
