import 'package:flutter/material.dart';
import 'package:permission_handler/permission_handler.dart';

import '../app_controller.dart';
import '../ble/stick_link.dart';
import '../data/notes_store.dart';
import 'note_screen.dart';
import 'settings_screen.dart';

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key, required this.controller});
  final AppController controller;

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> {
  String _filter = 'Open';

  AppController get c => widget.controller;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _askPermissions());
  }

  Future<void> _askPermissions() async {
    final res = await [
      Permission.bluetoothScan,
      Permission.bluetoothConnect,
      Permission.notification,
    ].request();
    if (res[Permission.bluetoothScan]!.isGranted && res[Permission.bluetoothConnect]!.isGranted) {
      await c.startLink();
    }
    if (!await Permission.ignoreBatteryOptimizations.isGranted && mounted) {
      final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: const Text('Stay connected in the background'),
          content: const Text(
              'To receive notes from the stick when this app is closed, allow it to run in the '
              'background. It uses very little battery: the phone just listens for the stick.'),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Not now')),
            FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Allow')),
          ],
        ),
      );
      if (ok == true) await Permission.ignoreBatteryOptimizations.request();
    }
  }

  List<Note> _visible() {
    final notes = c.store.notes;
    Iterable<Note> it;
    switch (_filter) {
      case 'Open':
        it = notes.where((n) => !n.done);
      case 'Done':
        it = notes.where((n) => n.done);
      case 'All':
        it = notes;
      default:
        it = notes.where((n) => n.category == _filter && !n.done);
    }
    final list = it.toList();
    const rank = {'high': 0, 'medium': 1, 'low': 2};
    if (_filter != 'All' && _filter != 'Done') {
      list.sort((a, b) {
        final p = (rank[a.priority] ?? 1).compareTo(rank[b.priority] ?? 1);
        return p != 0 ? p : b.when.compareTo(a.when);
      });
    }
    return list;
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: c,
      builder: (context, _) {
        final cats = {...c.categories, ...c.store.notes.map((n) => n.category)}.toList();
        final filters = ['Open', ...cats, 'Done', 'All'];
        final notes = _visible();
        return Scaffold(
          appBar: AppBar(
            title: const Text('Idea Stick'),
            actions: [
              IconButton(
                icon: const Icon(Icons.settings_outlined),
                onPressed: () => Navigator.push(
                    context, MaterialPageRoute(builder: (_) => SettingsScreen(controller: c))),
              ),
            ],
          ),
          body: Column(
            children: [
              _StatusCard(controller: c),
              SizedBox(
                height: 48,
                child: ListView(
                  scrollDirection: Axis.horizontal,
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  children: [
                    for (final f in filters)
                      Padding(
                        padding: const EdgeInsets.only(right: 6),
                        child: ChoiceChip(
                          label: Text('$f${_count(f)}'),
                          selected: _filter == f,
                          onSelected: (_) => setState(() => _filter = f),
                        ),
                      ),
                  ],
                ),
              ),
              Expanded(
                child: notes.isEmpty
                    ? const Center(
                        child: Padding(
                        padding: EdgeInsets.all(32),
                        child: Text('Nothing here yet.\nHold the big button on the stick and talk.',
                            textAlign: TextAlign.center),
                      ))
                    : ListView.builder(
                        itemCount: notes.length,
                        itemBuilder: (_, i) => _NoteTile(note: notes[i], controller: c),
                      ),
              ),
            ],
          ),
        );
      },
    );
  }

  String _count(String f) {
    if (f == 'All' || f == 'Done') return '';
    final n = f == 'Open'
        ? c.store.notes.where((n) => !n.done).length
        : c.store.notes.where((n) => n.category == f && !n.done).length;
    return n == 0 ? '' : '  $n';
  }
}

class _StatusCard extends StatelessWidget {
  const _StatusCard({required this.controller});
  final AppController controller;

  @override
  Widget build(BuildContext context) {
    final link = controller.link;
    final t = controller.transcriber;
    final scheme = Theme.of(context).colorScheme;
    String linkText;
    IconData icon;
    switch (link.state) {
      case LinkState.off:
        linkText = 'Bluetooth permission needed';
        icon = Icons.bluetooth_disabled;
      case LinkState.searching:
        linkText = 'Looking for your stick. Press its big button to wake it.';
        icon = Icons.bluetooth_searching;
      case LinkState.waiting:
        linkText = 'Paired. Stick is asleep (that saves battery).';
        icon = Icons.bluetooth;
      case LinkState.connected:
        linkText = 'Stick connected';
        icon = Icons.bluetooth_connected;
    }
    if (link.receivingClipId != null) {
      linkText = 'Receiving recording... ${(link.receivingProgress * 100).round()}%';
    }
    final extra = [
      if (link.battery != null) 'Stick battery ${link.battery}%${link.charging ? ' (charging)' : ''}',
      if (link.pendingOnStick > 0) '${link.pendingOnStick} waiting on stick',
    ].join('  ·  ');

    return Card(
      margin: const EdgeInsets.fromLTRB(12, 4, 12, 8),
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              Icon(icon, color: scheme.primary),
              const SizedBox(width: 8),
              Expanded(child: Text(linkText)),
            ]),
            if (extra.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 4, left: 32),
                child: Text(extra, style: Theme.of(context).textTheme.bodySmall),
              ),
            if (!t.ready) ...[
              const SizedBox(height: 8),
              Row(children: [
                Icon(Icons.record_voice_over_outlined, color: scheme.error),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(t.status ?? 'Speech model not downloaded yet.'),
                ),
                if (t.status == null || t.status!.startsWith('Download failed'))
                  TextButton(onPressed: t.download, child: const Text('Download')),
              ]),
              if (t.downloadProgress != null)
                Padding(
                  padding: const EdgeInsets.only(top: 6),
                  child: LinearProgressIndicator(value: t.downloadProgress),
                ),
              if (t.status != null && t.downloadProgress == null && !t.status!.startsWith('Download failed'))
                const Padding(padding: EdgeInsets.only(top: 6), child: LinearProgressIndicator()),
            ],
            if (controller.apiKey.isEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text('Add a Claude API key in Settings to sort notes automatically.',
                    style: Theme.of(context).textTheme.bodySmall),
              ),
          ],
        ),
      ),
    );
  }
}

class _NoteTile extends StatelessWidget {
  const _NoteTile({required this.note, required this.controller});
  final Note note;
  final AppController controller;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final busy = note.stage == NoteStage.transcribing || note.stage == NoteStage.organizing;
    final sub = <String>[
      note.category,
      _ago(note.when),
      if (note.due != null) 'due ${note.due!.month}/${note.due!.day}',
      ...note.tags.map((t) => '#$t'),
    ].join('  ·  ');
    return ListTile(
      leading: busy
          ? const SizedBox(width: 24, height: 24, child: CircularProgressIndicator(strokeWidth: 2))
          : Checkbox(
              value: note.done,
              onChanged: (v) {
                note.done = v ?? false;
                controller.store.save();
              },
            ),
      title: Text(
        note.title.isEmpty ? note.transcript : note.title,
        maxLines: 2,
        overflow: TextOverflow.ellipsis,
        style: note.done ? const TextStyle(decoration: TextDecoration.lineThrough) : null,
      ),
      subtitle: Text(sub, maxLines: 1, overflow: TextOverflow.ellipsis),
      trailing: note.stage == NoteStage.failed || note.error != null
          ? Icon(Icons.error_outline, color: theme.colorScheme.error)
          : note.priority == 'high'
              ? Icon(Icons.priority_high, color: theme.colorScheme.error)
              : null,
      onTap: () => Navigator.push(
          context, MaterialPageRoute(builder: (_) => NoteScreen(note: note, controller: controller))),
    );
  }

  static String _ago(DateTime t) {
    final d = DateTime.now().difference(t);
    if (d.inMinutes < 1) return 'just now';
    if (d.inHours < 1) return '${d.inMinutes} min ago';
    if (d.inDays < 1) return '${d.inHours} h ago';
    if (d.inDays < 7) return '${d.inDays} d ago';
    return '${t.day}/${t.month}/${t.year}';
  }
}
