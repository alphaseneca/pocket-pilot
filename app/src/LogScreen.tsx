// What happened to each note: transcription, the AI's prompt and reply, filing,
// moves and Notion syncs. Use it to see why a note went where it did and to
// tune the AI instructions (Settings → AI instructions).
import React, { useCallback, useEffect, useState } from 'react';
import { ActivityIndicator, Alert, FlatList, Pressable, ScrollView, Share, StyleSheet, Text, View } from 'react-native';
import { ago } from './filters';
import { AppState, Comparison, LogEntry, PocketPilot } from './native';
import { CompareModal } from './NoteScreen';
import { Theme } from './theme';
import { Button, Chip, Header, HeaderAction } from './ui';

const STEPS = ['all', 'organize', 'file', 'move', 'sync', 'transcribe', 'setup'];

export function LogScreen({
  t,
  s,
  noteId,
  onBack,
  onOpenNote,
}: {
  t: Theme;
  s: AppState;
  noteId: string | null;
  onBack: () => void;
  onOpenNote: (id: string) => void;
}) {
  const [entries, setEntries] = useState<LogEntry[] | null>(null);
  const [step, setStep] = useState('all');
  const [open, setOpen] = useState<LogEntry | null>(null);
  const note = noteId ? s.notes.find(n => n.id === noteId) : null;

  const load = useCallback(() => {
    PocketPilot.getLogs(noteId).then(j => setEntries(JSON.parse(j)));
  }, [noteId]);
  useEffect(load, [load, s.notes]);

  const exportLog = async () => {
    try {
      const where = await PocketPilot.exportLog();
      Alert.alert('Log saved', `Saved to ${where}.`);
    } catch (e) {
      Alert.alert('Could not save the log', String((e as Error).message ?? e));
    }
  };

  if (open) return <EntryView t={t} entry={open} onBack={() => setOpen(null)} onOpenNote={onOpenNote} />;

  const shown = (entries ?? []).filter(e => step === 'all' || e.step === step);
  return (
    <View style={styles.flex}>
      <Header
        t={t}
        title={note ? `Log: ${note.title}` : 'Activity log'}
        onBack={onBack}
        right={<HeaderAction t={t} label="Export" onPress={exportLog} />}
      />
      <View>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.chips}>
          {STEPS.map(st => (
            <Chip key={st} t={t} label={st[0].toUpperCase() + st.slice(1)} selected={step === st} onPress={() => setStep(st)} />
          ))}
        </ScrollView>
      </View>
      {entries == null ? (
        <ActivityIndicator style={styles.flex} color={t.primary} />
      ) : (
        <FlatList
          data={shown}
          keyExtractor={e => e.id}
          ListEmptyComponent={<Text style={[styles.empty, { color: t.sub }]}>Nothing logged yet.</Text>}
          renderItem={({ item: e }) => {
            const n = e.noteId ? s.notes.find(x => x.id === e.noteId) : null;
            return (
              <Pressable
                style={styles.row}
                android_ripple={{ color: t.chip }}
                onPress={() =>
                  e.hasDetail ? PocketPilot.getLogEntry(e.id).then(j => setOpen(JSON.parse(j))) : n ? onOpenNote(n.id) : undefined
                }>
                <Text style={[styles.dot, { color: e.ok ? '#2E9E5B' : t.error }]}>●</Text>
                <View style={styles.flex}>
                  <Text style={{ color: t.text, fontSize: 15 }}>
                    <Text style={{ fontWeight: '600' }}>{e.step}</Text>  {e.message}
                  </Text>
                  <Text style={{ color: t.sub, fontSize: 12 }}>
                    {[ago(e.at), !noteId && n ? n.title : null, e.hasDetail ? 'tap for prompt and reply' : null].filter(Boolean).join('  ·  ')}
                  </Text>
                </View>
              </Pressable>
            );
          }}
        />
      )}
    </View>
  );
}

function EntryView({ t, entry, onBack, onOpenNote }: { t: Theme; entry: LogEntry; onBack: () => void; onOpenNote: (id: string) => void }) {
  const [comparison, setComparison] = useState<Comparison | null>(null);
  const [busy, setBusy] = useState(false);
  const d = entry.detail ?? {};
  const field = (label: string, key: string) =>
    d[key] == null ? null : (
      <View key={key} style={styles.field}>
        <Text style={[styles.label, { color: t.sub }]}>{label}</Text>
        <Text selectable style={[styles.mono, { color: t.text, backgroundColor: t.card, borderColor: t.border }]}>
          {key === 'raw' ? pretty(String(d[key])) : String(d[key])}
        </Text>
      </View>
    );
  const rerun = async () => {
    if (!entry.noteId) return;
    setBusy(true);
    try {
      setComparison(JSON.parse(await PocketPilot.rerun(entry.noteId)));
    } catch (e) {
      Alert.alert('Could not re-run', String((e as Error).message ?? e));
    } finally {
      setBusy(false);
    }
  };
  return (
    <View style={styles.flex}>
      <Header
        t={t}
        title={`${entry.step}: ${new Date(entry.at).toLocaleTimeString()}`}
        onBack={onBack}
        right={<HeaderAction t={t} label="Share" onPress={() => Share.share({ message: JSON.stringify(entry, null, 2) })} />}
      />
      <ScrollView contentContainerStyle={styles.body}>
        <Text style={{ color: t.text, fontSize: 16 }}>{entry.message}</Text>
        <Text style={{ color: t.sub, fontSize: 13, marginTop: 4 }}>
          {[
            d.model ? `model ${d.model}` : null,
            d.ms != null ? `${d.ms} ms` : null,
            d.promptVersion != null ? `instructions v${d.promptVersion}` : null,
            d.confident != null ? (d.confident ? 'AI was sure' : 'AI was guessing') : null,
          ]
            .filter(Boolean)
            .join('  ·  ')}
        </Text>
        {!!d.reason && <Text style={{ color: t.text, marginTop: 8 }}>Why: {String(d.reason)}</Text>}
        <View style={styles.actions}>
          {!!entry.noteId && <Button t={t} kind="text" label="Open note" onPress={() => onOpenNote(entry.noteId!)} />}
          {entry.step === 'organize' && !!entry.noteId && (
            <Button t={t} kind="text" label={busy ? 'Asking the AI...' : 'Re-run with current instructions'} disabled={busy} onPress={rerun} />
          )}
        </View>
        {field('What the AI was told (instructions)', 'system')}
        {field('What it was given (the note)', 'user')}
        {field('What it answered', 'raw')}
        {field('Transcript', 'text')}
      </ScrollView>
      <CompareModal
        t={t}
        c={comparison}
        onApply={() => {
          if (entry.noteId) PocketPilot.applyRerun(entry.noteId);
          setComparison(null);
        }}
        onDiscard={() => {
          if (entry.noteId) PocketPilot.discardRerun(entry.noteId);
          setComparison(null);
        }}
      />
    </View>
  );
}

function pretty(s: string) {
  try {
    return JSON.stringify(JSON.parse(s), null, 2);
  } catch {
    return s;
  }
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  chips: { paddingHorizontal: 12, paddingVertical: 8 },
  row: { flexDirection: 'row', alignItems: 'flex-start', paddingHorizontal: 16, paddingVertical: 10 },
  dot: { fontSize: 12, marginRight: 10, marginTop: 4 },
  empty: { textAlign: 'center', padding: 32, fontSize: 15 },
  body: { padding: 16, paddingBottom: 48 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', marginTop: 8 },
  field: { marginTop: 16 },
  label: { fontSize: 13, marginBottom: 6 },
  mono: { fontFamily: 'monospace', fontSize: 12, padding: 10, borderRadius: 8, borderWidth: StyleSheet.hairlineWidth },
});
