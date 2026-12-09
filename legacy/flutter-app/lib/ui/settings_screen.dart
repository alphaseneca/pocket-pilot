import 'package:flutter/material.dart';
import 'package:permission_handler/permission_handler.dart';

import '../app_controller.dart';
import '../stt/transcriber.dart';

class SettingsScreen extends StatefulWidget {
  const SettingsScreen({super.key, required this.controller});
  final AppController controller;

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  late final _key = TextEditingController(text: widget.controller.apiKey);
  late final _cats = TextEditingController(text: widget.controller.categories.join(', '));
  bool _showKey = false;

  AppController get c => widget.controller;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return ListenableBuilder(
      listenable: c,
      builder: (context, _) => Scaffold(
        appBar: AppBar(title: const Text('Settings')),
        body: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            Text('Sorting with Claude', style: theme.textTheme.titleMedium),
            const SizedBox(height: 4),
            const Text('Only the text of each note is sent to Claude, never the audio. '
                'Get a key at console.anthropic.com.'),
            const SizedBox(height: 8),
            TextField(
              controller: _key,
              obscureText: !_showKey,
              decoration: InputDecoration(
                labelText: 'Claude API key',
                border: const OutlineInputBorder(),
                suffixIcon: IconButton(
                  icon: Icon(_showKey ? Icons.visibility_off : Icons.visibility),
                  onPressed: () => setState(() => _showKey = !_showKey),
                ),
              ),
              onChanged: c.setApiKey,
            ),
            const SizedBox(height: 16),
            TextField(
              controller: _cats,
              decoration: const InputDecoration(
                labelText: 'Categories (comma separated)',
                border: OutlineInputBorder(),
              ),
              onSubmitted: (v) => c.setCategories(v.split(',')),
              onEditingComplete: () => c.setCategories(_cats.text.split(',')),
            ),
            const SizedBox(height: 24),
            Text('Speech recognition (on this phone)', style: theme.textTheme.titleMedium),
            RadioGroup<String>(
              groupValue: c.transcriber.model.id,
              onChanged: (id) {
                if (id != null) c.setSpeechModel(modelById(id));
              },
              child: Column(children: [
                for (final m in speechModels)
                  RadioListTile<String>(value: m.id, title: Text(m.label), subtitle: Text(m.description)),
              ]),
            ),
            if (!c.transcriber.ready)
              FilledButton.icon(
                icon: const Icon(Icons.download),
                label: Text(c.transcriber.status ?? 'Download selected model'),
                onPressed: c.transcriber.downloadProgress != null ? null : c.transcriber.download,
              )
            else
              const ListTile(leading: Icon(Icons.check_circle_outline), title: Text('Model ready')),
            const SizedBox(height: 24),
            Text('Stick', style: theme.textTheme.titleMedium),
            ListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Pair a different stick'),
              subtitle: Text(c.link.deviceId ?? 'Not paired yet'),
              trailing: const Icon(Icons.chevron_right),
              onTap: c.link.repair,
            ),
            ListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Allow running in the background'),
              subtitle: const Text('Needed to receive notes while the app is closed.'),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => Permission.ignoreBatteryOptimizations.request(),
            ),
          ],
        ),
      ),
    );
  }
}
