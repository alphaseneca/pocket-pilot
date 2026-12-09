import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../app_controller.dart';
import '../data/notes_store.dart';

class NoteScreen extends StatelessWidget {
  const NoteScreen({super.key, required this.note, required this.controller});
  final Note note;
  final AppController controller;

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: controller,
      builder: (context, _) {
        final theme = Theme.of(context);
        final cats = {...controller.categories, note.category, 'Inbox'}.toList();
        return Scaffold(
          appBar: AppBar(
            title: Text(note.category),
            actions: [
              IconButton(
                tooltip: 'Copy',
                icon: const Icon(Icons.copy),
                onPressed: () {
                  Clipboard.setData(ClipboardData(text: '${note.title}\n\n${note.transcript}'));
                  ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Copied')));
                },
              ),
              IconButton(
                tooltip: 'Delete',
                icon: const Icon(Icons.delete_outline),
                onPressed: () async {
                  await controller.store.remove(note);
                  if (context.mounted) Navigator.pop(context);
                },
              ),
            ],
          ),
          body: ListView(
            padding: const EdgeInsets.all(16),
            children: [
              Text(note.title, style: theme.textTheme.headlineSmall),
              const SizedBox(height: 8),
              Wrap(spacing: 8, runSpacing: 4, children: [
                DropdownButton<String>(
                  value: note.category,
                  items: [for (final c in cats) DropdownMenuItem(value: c, child: Text(c))],
                  onChanged: (v) {
                    if (v == null) return;
                    note.category = v;
                    controller.store.save();
                  },
                ),
                DropdownButton<String>(
                  value: note.priority,
                  items: const [
                    DropdownMenuItem(value: 'high', child: Text('High priority')),
                    DropdownMenuItem(value: 'medium', child: Text('Medium priority')),
                    DropdownMenuItem(value: 'low', child: Text('Low priority')),
                  ],
                  onChanged: (v) {
                    if (v == null) return;
                    note.priority = v;
                    controller.store.save();
                  },
                ),
              ]),
              if (note.due != null) Text('Due: ${note.due!.toLocal().toString().split(' ').first}'),
              Text('Recorded: ${note.when.toLocal().toString().split('.').first}',
                  style: theme.textTheme.bodySmall),
              if (note.tags.isNotEmpty)
                Padding(
                  padding: const EdgeInsets.only(top: 8),
                  child: Wrap(spacing: 6, children: [for (final t in note.tags) Chip(label: Text('#$t'))]),
                ),
              if (note.actionItems.isNotEmpty) ...[
                const SizedBox(height: 16),
                Text('Next steps', style: theme.textTheme.titleMedium),
                for (final a in note.actionItems)
                  ListTile(dense: true, leading: const Icon(Icons.arrow_right), title: Text(a)),
              ],
              const SizedBox(height: 16),
              SelectableText(note.transcript.isEmpty ? '(no text yet)' : note.transcript,
                  style: theme.textTheme.bodyLarge),
              if (note.error != null) ...[
                const SizedBox(height: 16),
                Text(note.error!, style: TextStyle(color: theme.colorScheme.error)),
              ],
              const SizedBox(height: 16),
              if (note.stage == NoteStage.failed || note.error != null)
                FilledButton.icon(
                  icon: const Icon(Icons.refresh),
                  label: const Text('Try again'),
                  onPressed: () => controller.retry(note),
                ),
            ],
          ),
        );
      },
    );
  }
}
