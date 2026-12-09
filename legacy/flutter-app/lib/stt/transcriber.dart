// On-device speech-to-text with sherpa-onnx. Nothing leaves the phone.
//
// The model is downloaded once (Wi-Fi recommended) and kept in the app's
// storage. Transcription runs in a background isolate so the app stays smooth.
import 'dart:async';
import 'dart:io';
import 'dart:isolate';

import 'package:archive/archive_io.dart';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:path_provider/path_provider.dart';
import 'package:sherpa_onnx/sherpa_onnx.dart' as sherpa;

import '../audio/adpcm.dart';

class SpeechModel {
  const SpeechModel({
    required this.id,
    required this.label,
    required this.description,
    required this.archiveUrl,
    required this.files,
    required this.sizeMb,
  });
  final String id;
  final String label;
  final String description;

  /// Release archive (.tar.bz2) with the model files inside a folder named [id].
  final String archiveUrl;

  /// Role -> file name inside the folder.
  final Map<String, String> files;
  final int sizeMb;
}

const _releases = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models';

const List<SpeechModel> speechModels = [
  SpeechModel(
    id: 'sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8',
    label: 'Best quality (Parakeet)',
    description: 'Very accurate English with punctuation. About 480 MB download.',
    archiveUrl: '$_releases/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2',
    files: {
      'encoder': 'encoder.int8.onnx',
      'decoder': 'decoder.int8.onnx',
      'joiner': 'joiner.int8.onnx',
      'tokens': 'tokens.txt',
    },
    sizeMb: 480,
  ),
  SpeechModel(
    id: 'sherpa-onnx-whisper-base.en',
    label: 'Small and fast (Whisper base)',
    description: 'Good English, lighter on storage and older phones. About 210 MB download.',
    archiveUrl: '$_releases/sherpa-onnx-whisper-base.en.tar.bz2',
    files: {
      'whisperEncoder': 'base.en-encoder.int8.onnx',
      'whisperDecoder': 'base.en-decoder.int8.onnx',
      'tokens': 'base.en-tokens.txt',
    },
    sizeMb: 210,
  ),
];

SpeechModel modelById(String id) =>
    speechModels.firstWhere((m) => m.id == id, orElse: () => speechModels.first);

/// Builds the recognizer config for [model] stored in [dir].
sherpa.OfflineRecognizerConfig _configFor(SpeechModel model, String dir) {
  String f(String role) => '$dir/${model.files[role]}';
  final threads = Platform.numberOfProcessors >= 8 ? 4 : 2;
  final sherpa.OfflineModelConfig m;
  if (model.files.containsKey('joiner')) {
    m = sherpa.OfflineModelConfig(
      transducer: sherpa.OfflineTransducerModelConfig(
        encoder: f('encoder'),
        decoder: f('decoder'),
        joiner: f('joiner'),
      ),
      tokens: f('tokens'),
      modelType: 'nemo_transducer',
      numThreads: threads,
      debug: false,
    );
  } else {
    m = sherpa.OfflineModelConfig(
      whisper: sherpa.OfflineWhisperModelConfig(
        encoder: f('whisperEncoder'),
        decoder: f('whisperDecoder'),
        language: 'en',
        task: 'transcribe',
      ),
      tokens: f('tokens'),
      numThreads: threads,
      debug: false,
    );
  }
  return sherpa.OfflineRecognizerConfig(model: m);
}

class Transcriber extends ChangeNotifier {
  SpeechModel model = speechModels.first;
  bool ready = false;
  double? downloadProgress; // 0..1 while downloading
  String? status;

  SendPort? _worker;
  Isolate? _isolate;
  int _nextJob = 0;
  final Map<int, Completer<String>> _jobs = {};

  Future<String> _modelDir(SpeechModel m) async {
    final base = await getApplicationSupportDirectory();
    return '${base.path}/models/${m.id}';
  }

  Future<bool> isInstalled(SpeechModel m) async {
    final dir = await _modelDir(m);
    for (final name in m.files.values) {
      if (!File('$dir/$name').existsSync()) return false;
    }
    return true;
  }

  /// Selects [m]; loads it if it is already downloaded.
  Future<void> use(SpeechModel m) async {
    model = m;
    ready = false;
    await _stopWorker();
    notifyListeners();
    if (await isInstalled(m)) await _startWorker();
  }

  Future<void> download() async {
    final m = model;
    final dir = await _modelDir(m);
    final base = await getApplicationSupportDirectory();
    final tmp = File('${base.path}/models/${m.id}.tar.bz2');
    await tmp.parent.create(recursive: true);
    try {
      downloadProgress = 0;
      status = 'Downloading ${m.label}...';
      notifyListeners();
      final client = http.Client();
      final resp = await client.send(http.Request('GET', Uri.parse(m.archiveUrl)));
      if (resp.statusCode != 200) throw 'HTTP ${resp.statusCode}';
      final total = resp.contentLength ?? m.sizeMb * 1024 * 1024;
      final sink = tmp.openWrite();
      var got = 0;
      await for (final chunk in resp.stream) {
        sink.add(chunk);
        got += chunk.length;
        downloadProgress = (got / total).clamp(0, 1).toDouble();
        if (got % (2 << 20) < chunk.length) notifyListeners();
      }
      await sink.close();
      client.close();

      status = 'Unpacking (this takes a few minutes, keep the app open)...';
      downloadProgress = null;
      notifyListeners();
      final out = '${base.path}/models';
      final archivePath = tmp.path;
      await Isolate.run(() => extractFileToDisk(archivePath, out));
      await tmp.delete();
      // Remove files we do not need (full-precision copies, test audio).
      final keep = m.files.values.toSet();
      for (final e in Directory(dir).listSync(recursive: true)) {
        final name = e.path.split('/').last;
        if (e is File && !keep.contains(name)) e.deleteSync();
      }
      status = null;
      await _startWorker();
    } catch (e) {
      status = 'Download failed: $e';
      downloadProgress = null;
      if (tmp.existsSync()) tmp.deleteSync();
      notifyListeners();
    }
  }

  Future<void> _startWorker() async {
    final dir = await _modelDir(model);
    final cfgModel = model;
    final ready0 = ReceivePort();
    _isolate = await Isolate.spawn(_workerMain, [ready0.sendPort, cfgModel.id, dir]);
    final first = await ready0.first;
    if (first is String) {
      status = 'Could not load model: $first';
      notifyListeners();
      return;
    }
    _worker = first as SendPort;
    ready = true;
    status = null;
    notifyListeners();
  }

  Future<void> _stopWorker() async {
    _isolate?.kill(priority: Isolate.immediate);
    _isolate = null;
    _worker = null;
  }

  /// Transcribes a 16-bit mono WAV file.
  Future<String> transcribe(String wavPath) async {
    final w = _worker;
    if (w == null) throw StateError('Speech model is not ready');
    final id = _nextJob++;
    final c = Completer<String>();
    _jobs[id] = c;
    final reply = ReceivePort();
    w.send([id, wavPath, reply.sendPort]);
    final res = await reply.first as List;
    _jobs.remove(id);
    if (res[0] == 'ok') return res[1] as String;
    throw Exception(res[1]);
  }
}

// ---------------------------------------------------------------- isolate
void _workerMain(List args) {
  final SendPort hello = args[0];
  final model = modelById(args[1] as String);
  final dir = args[2] as String;
  sherpa.OfflineRecognizer recognizer;
  try {
    sherpa.initBindings();
    recognizer = sherpa.OfflineRecognizer(_configFor(model, dir));
  } catch (e) {
    hello.send('$e');
    return;
  }
  final inbox = ReceivePort();
  hello.send(inbox.sendPort);
  inbox.listen((msg) {
    final list = msg as List;
    final SendPort reply = list[2];
    try {
      final wav = readWav(list[1] as String);
      final text = transcribeSamples(recognizer, wav.samples, wav.sampleRate);
      reply.send(['ok', text]);
    } catch (e) {
      reply.send(['err', '$e']);
    }
  });
}

/// Long recordings are cut into ~25 s pieces (Whisper only handles 30 s at a time).
String transcribeSamples(sherpa.OfflineRecognizer r, Float32List samples, int rate) {
  const pieceSec = 25;
  final piece = pieceSec * rate;
  final parts = <String>[];
  for (var start = 0; start < samples.length; start += piece) {
    final end = (start + piece < samples.length) ? start + piece : samples.length;
    final stream = r.createStream();
    stream.acceptWaveform(samples: Float32List.sublistView(samples, start, end), sampleRate: rate);
    r.decode(stream);
    final t = r.getResult(stream).text.trim();
    stream.free();
    if (t.isNotEmpty) parts.add(t);
  }
  return parts.join(' ');
}
