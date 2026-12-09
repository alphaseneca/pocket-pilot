// Notes saved on the phone as one JSON file.
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:path_provider/path_provider.dart';

enum NoteStage { transcribing, organizing, ready, failed }

class Note {
  Note({
    required this.id,
    required this.createdAt,
    this.recordedAt,
    this.stickClipId,
    this.audioPath,
    this.transcript = '',
    this.title = '',
    this.category = 'Inbox',
    this.priority = 'medium',
    this.tags = const [],
    this.actionItems = const [],
    this.due,
    this.done = false,
    this.stage = NoteStage.transcribing,
    this.error,
  });

  final String id;
  final DateTime createdAt;
  DateTime? recordedAt;
  int? stickClipId;
  String? audioPath;
  String transcript;
  String title;
  String category;
  String priority; // high | medium | low
  List<String> tags;
  List<String> actionItems;
  DateTime? due;
  bool done;
  NoteStage stage;
  String? error;

  DateTime get when => recordedAt ?? createdAt;

  Map<String, dynamic> toJson() => {
        'id': id,
        'createdAt': createdAt.toIso8601String(),
        'recordedAt': recordedAt?.toIso8601String(),
        'stickClipId': stickClipId,
        'audioPath': audioPath,
        'transcript': transcript,
        'title': title,
        'category': category,
        'priority': priority,
        'tags': tags,
        'actionItems': actionItems,
        'due': due?.toIso8601String(),
        'done': done,
        'stage': stage.name,
        'error': error,
      };

  static Note fromJson(Map<String, dynamic> j) => Note(
        id: j['id'],
        createdAt: DateTime.parse(j['createdAt']),
        recordedAt: j['recordedAt'] == null ? null : DateTime.parse(j['recordedAt']),
        stickClipId: j['stickClipId'],
        audioPath: j['audioPath'],
        transcript: j['transcript'] ?? '',
        title: j['title'] ?? '',
        category: j['category'] ?? 'Inbox',
        priority: j['priority'] ?? 'medium',
        tags: List<String>.from(j['tags'] ?? const []),
        actionItems: List<String>.from(j['actionItems'] ?? const []),
        due: j['due'] == null ? null : DateTime.tryParse(j['due']),
        done: j['done'] ?? false,
        stage: NoteStage.values.firstWhere((s) => s.name == j['stage'], orElse: () => NoteStage.ready),
        error: j['error'],
      );
}

class NotesStore extends ChangeNotifier {
  final List<Note> notes = [];
  late File _file;
  late Directory audioDir;

  Future<void> load() async {
    final dir = await getApplicationDocumentsDirectory();
    _file = File('${dir.path}/notes.json');
    audioDir = Directory('${dir.path}/audio');
    await audioDir.create(recursive: true);
    if (await _file.exists()) {
      final list = jsonDecode(await _file.readAsString()) as List;
      notes
        ..clear()
        ..addAll(list.map((e) => Note.fromJson(e as Map<String, dynamic>)));
    }
    notifyListeners();
  }

  Future<void> save() async {
    final tmp = File('${_file.path}.tmp');
    await tmp.writeAsString(jsonEncode(notes.map((n) => n.toJson()).toList()), flush: true);
    await tmp.rename(_file.path);
    notifyListeners();
  }

  bool hasStickClip(int clipId) => notes.any((n) => n.stickClipId == clipId);

  Future<void> add(Note n) async {
    notes.insert(0, n);
    await save();
  }

  Future<void> remove(Note n) async {
    notes.remove(n);
    final a = n.audioPath;
    if (a != null && File(a).existsSync()) File(a).deleteSync();
    await save();
  }
}
