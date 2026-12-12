import React, { useMemo, useState } from 'react';
import { ActivityIndicator, FlatList, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { AppState, PocketPilot, Note, updateNote } from './native';
import { Theme } from './theme';
import { Button, Chip, Header, HeaderAction, Progress } from './ui';
import { ago, buildFilters, countLabel, filterNotes, when } from './filters';

export { when } from './filters';

export function HomeScreen({
  t,
  s,
  onOpen,
  onSettings,
}: {
  t: Theme;
  s: AppState;
  onOpen: (id: string) => void;
  onSettings: () => void;
}) {
  const [filterKey, setFilterKey] = useState('open');
  const filters = useMemo(() => buildFilters(s.categories, s.notes), [s.categories, s.notes]);
  const filter = [...filters.main, ...filters.projects].find(f => f.key === filterKey) ?? filters.main[0];
  const visible = useMemo(() => filterNotes(filter, s.notes), [filter, s.notes]);

  return (
    <View style={styles.flex}>
      <Header t={t} title="Pocket Pilot" right={<HeaderAction t={t} label="Settings" onPress={onSettings} />} />
      <StatusCard t={t} s={s} />
      <View>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.chips}>
          {filters.main.map(f => (
            <Chip key={f.key} t={t} label={`${f.label}${countLabel(f, s.notes)}`} selected={filter.key === f.key} onPress={() => setFilterKey(f.key)} />
          ))}
        </ScrollView>
        {filters.projects.length > 0 && (
          <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.chips}>
            {filters.projects.map(f => (
              <Chip key={f.key} t={t} label={`▸ ${f.label}${countLabel(f, s.notes)}`} selected={filter.key === f.key} onPress={() => setFilterKey(f.key)} />
            ))}
          </ScrollView>
        )}
      </View>
      <FlatList
        style={styles.flex}
        data={visible}
        keyExtractor={n => n.id}
        ListEmptyComponent={
          <Text style={[styles.empty, { color: t.sub }]}>
            {'Nothing here yet.\nHold the big button on the stick and talk.'}
          </Text>
        }
        renderItem={({ item }) => <NoteRow t={t} n={item} onPress={() => onOpen(item.id)} />}
      />
    </View>
  );
}

function StatusCard({ t, s }: { t: Theme; s: AppState }) {
  const { link, transcriber: tr } = s;
  let linkText = {
    off: 'Bluetooth permission needed',
    searching: 'Looking for your stick. Press its big button to wake it.',
    waiting: 'Paired. Stick is asleep (that saves battery).',
    connected: 'Stick connected',
  }[link.state];
  if (link.receivingClipId != null) {
    linkText = `Receiving recording... ${Math.round(link.receivingProgress * 100)}%`;
  }
  const dot = { off: t.error, searching: '#E0A100', waiting: t.sub, connected: '#2E9E5B' }[link.state];
  const extra = [
    link.battery != null ? `Stick battery ${link.battery}%${link.charging ? ' (charging)' : ''}` : null,
    link.pendingOnStick > 0 ? `${link.pendingOnStick} waiting on stick` : null,
  ]
    .filter(Boolean)
    .join('  ·  ');
  const failed = tr.status?.startsWith('Download failed') || tr.status?.startsWith('Could not load');

  return (
    <View style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}>
      <View style={styles.row}>
        <View style={[styles.dot, { backgroundColor: dot }]} />
        <Text style={[styles.flex, { color: t.text }]}>{linkText}</Text>
      </View>
      {!!extra && <Text style={[styles.extra, { color: t.sub }]}>{extra}</Text>}
      {!!link.lastError && link.state !== 'connected' && (
        <Text style={[styles.extra, { color: t.error }]}>{link.lastError}</Text>
      )}
      {!tr.ready && (
        <View style={styles.model}>
          <View style={styles.row}>
            <Text style={[styles.flex, { color: t.text }]}>{tr.status ?? 'Speech model not downloaded yet.'}</Text>
            {(!tr.busy && (tr.status == null || failed)) && (
              <Button t={t} kind="text" label="Download" onPress={() => PocketPilot.downloadModel()} />
            )}
          </View>
          {(tr.busy || tr.downloadProgress != null) && <Progress t={t} value={tr.downloadProgress} />}
        </View>
      )}
      {!(s.provider === 'gemini' ? s.geminiKey : s.apiKey) && (
        <Text style={[styles.hint, { color: t.sub }]}>
          Add a {s.provider === 'gemini' ? 'Gemini' : 'Claude'} API key in Settings to sort notes automatically.
        </Text>
      )}
      {s.notion.connected ? (
        <Text style={[styles.hint, { color: t.sub }]}>Filing into Notion: {s.notion.title || 'your database'}</Text>
      ) : !!s.notion.status && <Text style={[styles.hint, { color: t.error }]}>{s.notion.status}</Text>}
    </View>
  );
}

function NoteRow({ t, n, onPress }: { t: Theme; n: Note; onPress: () => void }) {
  const busy = n.stage === 'transcribing' || n.stage === 'organizing' || n.stage === 'syncing';
  const sub = [n.category, n.project, ago(when(n)), n.due ? `due ${n.due.slice(5).replace('-', '/')}` : null, ...n.tags.map(x => `#${x}`)]
    .filter(Boolean)
    .join('  ·  ');
  return (
    <Pressable onPress={onPress} style={styles.note} android_ripple={{ color: t.chip }}>
      <View style={styles.lead}>
        {busy ? (
          <ActivityIndicator color={t.primary} />
        ) : (
          <Pressable
            hitSlop={10}
            onPress={() => updateNote(n.id, { done: !n.done })}
            accessibilityRole="checkbox"
            accessibilityState={{ checked: n.done }}
            style={[styles.box, { borderColor: n.done ? t.primary : t.sub, backgroundColor: n.done ? t.primary : 'transparent' }]}>
            {n.done && <Text style={[styles.tick, { color: t.onPrimary }]}>✓</Text>}
          </Pressable>
        )}
      </View>
      <View style={styles.flex}>
        <Text
          numberOfLines={2}
          style={[styles.title, { color: t.text }, n.done && styles.strike]}>
          {n.title || n.transcript}
        </Text>
        <Text numberOfLines={1} style={[styles.sub, { color: t.sub }]}>
          {sub}
        </Text>
      </View>
      {(n.stage === 'failed' || n.error) ? (
        <Text style={[styles.flag, { color: t.error }]}>!</Text>
      ) : n.priority === 'high' ? (
        <Text style={[styles.flag, { color: t.error }]}>!!</Text>
      ) : null}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  row: { flexDirection: 'row', alignItems: 'center' },
  card: { margin: 12, marginTop: 8, padding: 14, borderRadius: 14, borderWidth: StyleSheet.hairlineWidth },
  dot: { width: 10, height: 10, borderRadius: 5, marginRight: 10 },
  extra: { marginTop: 4, marginLeft: 20, fontSize: 13 },
  model: { marginTop: 10 },
  hint: { marginTop: 10, fontSize: 13 },
  chips: { paddingHorizontal: 12, paddingBottom: 8 },
  empty: { textAlign: 'center', padding: 32, fontSize: 15, lineHeight: 22 },
  note: { flexDirection: 'row', alignItems: 'center', paddingHorizontal: 16, paddingVertical: 12 },
  lead: { width: 36, alignItems: 'flex-start' },
  box: { width: 22, height: 22, borderRadius: 5, borderWidth: 2, alignItems: 'center', justifyContent: 'center' },
  tick: { fontSize: 14, fontWeight: '700', lineHeight: 16 },
  title: { fontSize: 16 },
  strike: { textDecorationLine: 'line-through', opacity: 0.6 },
  sub: { fontSize: 13, marginTop: 2 },
  flag: { fontSize: 18, fontWeight: '700', marginLeft: 8 },
});
