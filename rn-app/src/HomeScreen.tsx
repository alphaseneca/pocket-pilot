import React, { useMemo } from 'react';
import { ActivityIndicator, FlatList, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { AppState, Item, PocketPilot, Note } from './native';
import { Theme } from './theme';
import { Button, Chip, Header, HeaderAction, Progress } from './ui';
import { RecordButton } from './RecordButton';
import { ago, buildFilters, countLabel, filterNotes, inboxForReview, placeLabel, when } from './filters';

export { when } from './filters';

export function HomeScreen({
  t,
  s,
  filterKey,
  setFilterKey,
  onOpen,
  onSettings,
  onBrain,
  onReview,
  onLog,
}: {
  t: Theme;
  s: AppState;
  filterKey: string;
  setFilterKey: (k: string) => void;
  onOpen: (id: string) => void;
  onSettings: () => void;
  onBrain: () => void;
  onReview: () => void;
  onLog: () => void;
}) {
  const items = s.brain.items;
  const filters = useMemo(() => buildFilters(items, s.notes), [items, s.notes]);
  const filter = filters.find(f => f.key === filterKey) ?? filters[0];
  const visible = useMemo(() => filterNotes(filter, s.notes), [filter, s.notes]);
  const review = inboxForReview(s.notes).length;

  return (
    <View style={styles.flex}>
      <Header
        t={t}
        title="Pocket Pilot"
        right={
          <>
            <HeaderAction t={t} label="Brain" onPress={onBrain} />
            <HeaderAction t={t} label="Log" onPress={onLog} />
            <HeaderAction t={t} label="Settings" onPress={onSettings} />
          </>
        }
      />
      <StatusCard t={t} s={s} />
      {review > 0 && (
        <Pressable onPress={onReview} style={[styles.review, { backgroundColor: t.chipActive }]}>
          <Text style={{ color: t.text, fontWeight: '600' }}>
            {review} note{review === 1 ? '' : 's'} in the Inbox to review ›
          </Text>
        </Pressable>
      )}
      <View>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.chips}>
          {filters.map(f => (
            <Chip key={f.key} t={t} label={`${f.label}${countLabel(f, s.notes)}`} selected={filter.key === f.key} onPress={() => setFilterKey(f.key)} />
          ))}
        </ScrollView>
      </View>
      <FlatList
        style={styles.flex}
        data={visible}
        keyExtractor={n => n.id}
        ListEmptyComponent={
          <Text style={[styles.empty, { color: t.sub }]}>
            No notes
          </Text>
        }
        contentContainerStyle={styles.listPad}
        renderItem={({ item }) => <NoteRow t={t} n={item} items={items} tasks={s.brain.tasks.filter(x => x.noteId === item.id).length} onPress={() => onOpen(item.id)} />}
      />
      <RecordButton t={t} s={s} />
    </View>
  );
}

function StatusCard({ t, s }: { t: Theme; s: AppState }) {
  const { link, transcriber: tr } = s;
  let linkText = {
    off: 'Bluetooth permission needed',
    searching: 'Looking for the stick',
    waiting: 'Stick asleep',
    connected: 'Stick connected',
  }[link.state];
  if (link.receivingClipId != null) {
    linkText = `Receiving recording... ${Math.round(link.receivingProgress * 100)}%`;
  }
  const dot = { off: t.error, searching: '#E0A100', waiting: t.sub, connected: '#2E9E5B' }[link.state];
  const extra = [
    link.battery != null ? `${link.battery}%${link.charging ? ' ⚡' : ''}` : null,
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
            <Text style={[styles.flex, { color: t.text }]}>{tr.status ?? 'Speech model needed'}</Text>
            {(!tr.busy && (tr.status == null || failed)) && (
              <Button t={t} kind="text" label="Download" onPress={() => PocketPilot.downloadModel()} />
            )}
          </View>
          {(tr.busy || tr.downloadProgress != null) && <Progress t={t} value={tr.downloadProgress} />}
        </View>
      )}
      {(!s.online || s.notion.syncing || (s.notion.connected && s.notion.unsynced > 0)) && (
        <Text style={[styles.extra, { color: t.sub }]}>
          {!s.online ? 'Offline' : s.notion.syncing ? 'Syncing…' : `${s.notion.unsynced} waiting for Notion`}
        </Text>
      )}
      {!!s.notion.status && <Text style={[styles.hint, { color: t.error }]}>{s.notion.status}</Text>}
    </View>
  );
}

function NoteRow({ t, n, items, tasks, onPress }: { t: Theme; n: Note; items: Item[]; tasks: number; onPress: () => void }) {
  const busy = n.stage === 'transcribing' || n.stage === 'organizing';
  const waiting = n.stage === 'organizing';
  const where = n.placeId ? placeLabel(n, items) : n.suggestedPlace ? `Inbox (suggests ${n.suggestedPlace})` : 'Inbox';
  const sub = [
    waiting ? 'waiting to be sorted' : where,
    n.kind,
    tasks > 0 ? `${tasks} task${tasks === 1 ? '' : 's'}` : null,
    ago(when(n)),
  ]
    .filter(Boolean)
    .join('  ·  ');
  return (
    <Pressable onPress={onPress} style={styles.note} android_ripple={{ color: t.chip }}>
      <View style={styles.lead}>
        {busy ? <ActivityIndicator color={t.primary} /> : <Text style={[styles.kind, { color: t.sub }]}>{kindIcon(n.kind)}</Text>}
      </View>
      <View style={styles.flex}>
        <Text numberOfLines={2} style={[styles.title, { color: t.text }, n.archived && styles.strike]}>
          {n.title || n.transcript}
        </Text>
        <Text numberOfLines={1} style={[styles.sub, { color: t.sub }]}>
          {sub}
        </Text>
      </View>
      {(n.stage === 'failed' || n.error) && <Text style={[styles.flag, { color: t.error }]}>!</Text>}
    </Pressable>
  );
}

function kindIcon(kind: string | null) {
  switch (kind) {
    case 'Idea':
      return '💡';
    case 'Action':
      return '✅';
    case 'Reference':
      return '📎';
    case 'Journal':
      return '📓';
    case 'Meeting':
      return '👥';
    case 'Question':
      return '❓';
    default:
      return '📥';
  }
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  listPad: { paddingBottom: 120 },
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
  kind: { fontSize: 18 },
  review: { marginHorizontal: 12, marginBottom: 8, padding: 12, borderRadius: 12 },
  title: { fontSize: 16 },
  strike: { textDecorationLine: 'line-through', opacity: 0.6 },
  sub: { fontSize: 13, marginTop: 2 },
  flag: { fontSize: 18, fontWeight: '700', marginLeft: 8 },
});
