// Weekly-review style Inbox: notes the AI wasn't sure about (or that were
// recorded without AI), each with its suggestion, to file in one tap.
import React, { useState } from 'react';
import { FlatList, StyleSheet, Text, View } from 'react-native';
import { ago, inboxForReview, when } from './filters';
import { AppState, Note, PocketPilot } from './native';
import { PlacePicker } from './pickers';
import { Theme } from './theme';
import { Button, Header } from './ui';

export function ReviewScreen({ t, s, onBack, onOpen }: { t: Theme; s: AppState; onBack: () => void; onOpen: (id: string) => void }) {
  const [moving, setMoving] = useState<Note | null>(null);
  const notes = inboxForReview(s.notes);
  return (
    <View style={styles.flex}>
      <Header t={t} title={`Inbox  ${notes.length}`} onBack={onBack} />
      <FlatList
        data={notes}
        keyExtractor={n => n.id}
        contentContainerStyle={styles.list}
        ListEmptyComponent={<Text style={[styles.empty, { color: t.sub }]}>Inbox zero. Everything is filed.</Text>}
        renderItem={({ item: n }) => (
          <View style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}>
            <Text style={[styles.title, { color: t.primary }]} onPress={() => onOpen(n.id)}>
              {n.title}
            </Text>
            <Text style={[styles.sub, { color: t.sub }]}>{[n.kind ?? 'Unsorted', ago(when(n))].join('  ·  ')}</Text>
            {!!n.summary && <Text style={[styles.text, { color: t.text }]}>{n.summary}</Text>}
            {n.suggestedPlace ? (
              <Text style={[styles.sub, { color: t.sub }]}>
                Suggested: {n.suggestedPlace}
                {n.reason ? `. ${n.reason}` : ''}
              </Text>
            ) : (
              <Text style={[styles.sub, { color: t.sub }]}>No suggestion: pick a place.</Text>
            )}
            <View style={styles.row}>
              {!!n.suggestedPlace && <Button t={t} label="Accept" onPress={() => PocketPilot.acceptSuggestion(n.id)} />}
              {!!n.suggestedProject && (
                <Button t={t} kind="text" label={`New project "${n.suggestedProject}"`} onPress={() => PocketPilot.createSuggestedProject(n.id)} />
              )}
              <Button t={t} kind="text" label="Move to…" onPress={() => setMoving(n)} />
              <Button t={t} kind="text" label="Archive" onPress={() => PocketPilot.archiveNote(n.id, true)} />
            </View>
          </View>
        )}
      />
      <PlacePicker
        t={t}
        s={s}
        visible={!!moving}
        current={null}
        onClose={() => setMoving(null)}
        onPick={id => {
          if (moving) PocketPilot.moveNote(moving.id, id);
          setMoving(null);
        }}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  list: { padding: 12, paddingBottom: 48 },
  card: { padding: 14, borderRadius: 12, borderWidth: StyleSheet.hairlineWidth, marginBottom: 10 },
  title: { fontSize: 17, fontWeight: '600' },
  sub: { fontSize: 13, marginTop: 4 },
  text: { fontSize: 15, marginTop: 6, lineHeight: 21 },
  row: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', marginTop: 8 },
  empty: { textAlign: 'center', padding: 32, fontSize: 15 },
});
