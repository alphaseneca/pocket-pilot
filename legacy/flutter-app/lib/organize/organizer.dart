// Uses Claude to turn a raw transcript into a tidy, categorized note.
// Only the transcript text is sent (never audio). Without an API key the note
// simply lands in "Inbox" with the first words as its title.
import 'dart:convert';

import 'package:http/http.dart' as http;

class Organized {
  Organized({
    required this.title,
    required this.category,
    required this.priority,
    required this.tags,
    required this.actionItems,
    required this.cleanText,
    this.due,
  });
  final String title;
  final String category;
  final String priority;
  final List<String> tags;
  final List<String> actionItems;
  final String cleanText;
  final DateTime? due;
}

const defaultCategories = ['Idea', 'To-do', 'Fix', 'Reminder', 'Journal', 'Other'];

class Organizer {
  Organizer({required this.apiKey, required this.categories, this.model = 'claude-opus-5-5'});

  final String apiKey;
  final List<String> categories;
  final String model;

  static Organized offline(String transcript) {
    final words = transcript.split(RegExp(r'\s+')).where((w) => w.isNotEmpty).toList();
    final title = words.take(7).join(' ') + (words.length > 7 ? '...' : '');
    return Organized(
      title: title.isEmpty ? 'Voice note' : title,
      category: 'Inbox',
      priority: 'medium',
      tags: const [],
      actionItems: const [],
      cleanText: transcript,
    );
  }

  Future<Organized> organize(String transcript, {DateTime? spokenAt}) async {
    final now = spokenAt ?? DateTime.now();
    final schema = {
      'type': 'object',
      'additionalProperties': false,
      'required': ['title', 'category', 'priority', 'tags', 'action_items', 'clean_text', 'due_date'],
      'properties': {
        'title': {'type': 'string', 'description': 'Short title, at most 8 words.'},
        'category': {'type': 'string', 'enum': categories},
        'priority': {'type': 'string', 'enum': ['high', 'medium', 'low']},
        'tags': {
          'type': 'array',
          'items': {'type': 'string'},
          'description': '0-4 short lowercase tags (project, place, person, topic).',
        },
        'action_items': {
          'type': 'array',
          'items': {'type': 'string'},
          'description': 'Concrete next steps mentioned or clearly implied. Empty if none.',
        },
        'clean_text': {
          'type': 'string',
          'description': 'The note rewritten clearly: fix transcription errors and filler words, '
              'keep every idea and detail, keep the speaker\'s voice.',
        },
        'due_date': {
          'type': ['string', 'null'],
          'description': 'YYYY-MM-DD if a date or deadline was said (resolve "Friday", "tomorrow"), else null.',
        },
      },
    };

    final body = {
      'model': model,
      'max_tokens': 4000,
      'fallbacks': 'default',
      'output_config': {
        'effort': 'low',
        'format': {'type': 'json_schema', 'schema': schema},
      },
      'system': 'You organize quick voice notes that someone dictated into a pocket recorder. '
          'The text comes from speech recognition and may contain mistakes. '
          'Pick the single best category: Idea = something to create or explore; '
          'To-do = a task to do; Fix = something broken that needs repairing or fixing; '
          'Reminder = something to remember at a time or place; Journal = thoughts or reflections; '
          'Other = anything else (or use another listed category if it fits better).',
      'messages': [
        {
          'role': 'user',
          'content': 'Spoken on ${now.toIso8601String()} (${_weekday(now)}).\n\nTranscript:\n$transcript',
        },
      ],
    };

    final resp = await http
        .post(
          Uri.parse('https://api.anthropic.com/v1/messages'),
          headers: {
            'content-type': 'application/json',
            'x-api-key': apiKey,
            'anthropic-version': '2026-10-21',
            'anthropic-beta': 'server-side-fallback-2026-07-01',
          },
          body: jsonEncode(body),
        )
        .timeout(const Duration(seconds: 90));
    if (resp.statusCode != 200) {
      throw Exception('Claude API ${resp.statusCode}: ${resp.body}');
    }
    final data = jsonDecode(utf8.decode(resp.bodyBytes)) as Map<String, dynamic>;
    if (data['stop_reason'] == 'refusal') throw Exception('Claude declined to organize this note');
    final text = (data['content'] as List)
        .where((b) => b['type'] == 'text')
        .map((b) => b['text'] as String)
        .join();
    final j = jsonDecode(text) as Map<String, dynamic>;
    return Organized(
      title: j['title'] as String,
      category: j['category'] as String,
      priority: j['priority'] as String,
      tags: List<String>.from(j['tags'] as List),
      actionItems: List<String>.from(j['action_items'] as List),
      cleanText: j['clean_text'] as String,
      due: j['due_date'] == null ? null : DateTime.tryParse(j['due_date'] as String),
    );
  }

  static String _weekday(DateTime d) =>
      const ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'][d.weekday - 1];
}
