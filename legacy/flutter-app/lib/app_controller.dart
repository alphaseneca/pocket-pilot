// Ties everything together: stick -> audio file -> transcript -> organized note.
import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'audio/adpcm.dart';
import 'ble/stick_link.dart';
import 'data/notes_store.dart';
import 'organize/organizer.dart';
import 'stt/transcriber.dart';

class AppController extends ChangeNotifier {
  final store = NotesStore();
  final transcriber = Transcriber();
  late final StickLink link = StickLink(onClip: _onClip);

  String apiKey = '';
  List<String> categories = List.of(defaultCategories);
  bool _busy = false;
  bool _started = false;

  static const _keepAlive = MethodChannel('idea_stick/keepalive');

  Future<void> init() async {
    final prefs = await SharedPreferences.getInstance();
    apiKey = prefs.getString('claude_api_key') ?? '';
    categories = prefs.getStringList('categories') ?? List.of(defaultCategories);
    await store.load();
    await transcriber.use(modelById(prefs.getString('speech_model') ?? speechModels.first.id));
    transcriber.addListener(() {
      if (transcriber.ready) _processQueue();
      notifyListeners();
    });
    link.addListener(notifyListeners);
    store.addListener(notifyListeners);
    _processQueue();
  }

  /// Starts the background service and the stick link (after permissions).
  Future<void> startLink() async {
    if (_started) return;
    _started = true;
    try {
      await _keepAlive.invokeMethod('start');
    } catch (_) {}
    await link.start();
  }

  Future<void> setApiKey(String key) async {
    apiKey = key.trim();
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString('claude_api_key', apiKey);
    notifyListeners();
  }

  Future<void> setCategories(List<String> list) async {
    categories = list.where((c) => c.trim().isNotEmpty).map((c) => c.trim()).toList();
    if (categories.isEmpty) categories = List.of(defaultCategories);
    final prefs = await SharedPreferences.getInstance();
    await prefs.setStringList('categories', categories);
    notifyListeners();
  }

  Future<void> setSpeechModel(SpeechModel m) async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString('speech_model', m.id);
    await transcriber.use(m);
  }

  // ------------------------------------------------------------ pipeline
  Future<void> _onClip(ReceivedClip clip) async {
    if (store.hasStickClip(clip.clipId)) return; // already have it (stick resent)
    final pcm = decodeAdpcm(clip.adpcm);
    final samples = normalize(pcm);
    final id = DateTime.now().microsecondsSinceEpoch.toString();
    final path = '${store.audioDir.path}/$id.wav';
    await writeWav(path, samples, clip.sampleRate);
    await store.add(Note(
      id: id,
      createdAt: DateTime.now(),
      recordedAt: clip.recordedAt,
      stickClipId: clip.clipId,
      audioPath: path,
      title: 'Transcribing...',
    ));
    unawaited(_processQueue());
  }

  Future<void> retry(Note n) async {
    n.stage = n.transcript.isEmpty ? NoteStage.transcribing : NoteStage.organizing;
    n.error = null;
    await store.save();
    await _processQueue();
  }

  Future<void> _processQueue() async {
    if (_busy) return;
    _busy = true;
    try {
      while (true) {
        final next = store.notes.reversed.where((n) =>
            (n.stage == NoteStage.transcribing && transcriber.ready) || n.stage == NoteStage.organizing);
        if (next.isEmpty) break;
        await _process(next.first);
      }
    } finally {
      _busy = false;
    }
  }

  Future<void> _process(Note n) async {
    try {
      if (n.stage == NoteStage.transcribing) {
        final text = await transcriber.transcribe(n.audioPath!);
        n.transcript = text;
        n.stage = NoteStage.organizing;
        await store.save();
        if (text.trim().isEmpty) {
          n
            ..title = '(nothing heard)'
            ..stage = NoteStage.ready;
          await store.save();
          await link.showOnStick('Hmm|Could not hear anything. Hold the button and speak closer.');
          return;
        }
      }
      Organized o;
      if (apiKey.isEmpty) {
        o = Organizer.offline(n.transcript);
      } else {
        try {
          o = await Organizer(apiKey: apiKey, categories: categories)
              .organize(n.transcript, spokenAt: n.recordedAt ?? n.createdAt);
        } catch (e) {
          // Keep the transcript; organizing can be retried later.
          o = Organizer.offline(n.transcript);
          n.error = 'Not organized yet: $e';
        }
      }
      n
        ..title = o.title
        ..category = o.category
        ..priority = o.priority
        ..tags = o.tags
        ..actionItems = o.actionItems
        ..due = o.due
        ..stage = NoteStage.ready;
      if (o.cleanText.isNotEmpty && o.cleanText != n.transcript) {
        n.transcript = '${o.cleanText}\n\n--- original ---\n${n.transcript}';
      }
      await store.save();
      await link.showOnStick('${o.category}|${o.title}');
    } catch (e) {
      n
        ..stage = NoteStage.failed
        ..error = '$e';
      await store.save();
    }
  }
}
