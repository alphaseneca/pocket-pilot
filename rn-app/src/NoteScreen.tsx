import React from 'react';
import { Alert, Linking, ScrollView, Share, StyleSheet, Text, View } from 'react-native';
import { when } from './HomeScreen';
import { AppState, PocketPilot, Note, updateNote } from './native';
import { Theme } from './theme';
import { Button, Chip, Header, HeaderAction, SectionTitle } from './ui';

export function NoteScreen({ t, s, note, onBack }: { t: Theme; s: AppState; note: Note; onBack: () => void }) {
  const cats = Array.from(new Set([...s.categories, note.category, 'Inbox']));

  const del = () =>
    Alert.alert('Delete this note?', 'The note and its recording are removed from this phone.', [
      { text: 'Cancel', style: 'cancel' },
      {
        text: 'Delete',
        style: 'destructive',
        onPress: () => {
          PocketPilot.deleteNote(note.id);
          onBack();
        },
      },
    ]);

  return (
    <View style={styles.flex}>
      <Header
        t={t}
        title={note.category}
        onBack={onBack}
        right={
          <>
            <HeaderAction t={t} label="Share" onPress={() => Share.share({ message: `${note.title}\n\n${note.transcript}` })} />
            <HeaderAction t={t} label="Delete" onPress={del} />
          </>
        }
      />
      <ScrollView contentContainerStyle={styles.body}>
        <Text selectable style={[styles.title, { color: t.text }]}>
          {note.title}
        </Text>
        <Text style={[styles.meta, { color: t.sub }]}>Recorded: {new Date(when(note)).toLocaleString()}</Text>
        {note.due && <Text style={[styles.meta, { color: t.text }]}>Due: {note.due}</Text>}
        {note.project && <Text style={[styles.meta, { color: t.text }]}>Project: {note.project}</Text>}
        {note.notionUrl ? (
          <View style={styles.retry}>
            <Button t={t} kind="text" label="Open in Notion" onPress={() => Linking.openURL(note.notionUrl!)} />
          </View>
        ) : note.stage === 'syncing' ? (
          <Text style={[styles.meta, { color: t.sub }]}>Saving to Notion...</Text>
        ) : null}

        <SectionTitle t={t}>Category</SectionTitle>
        <View style={styles.wrap}>
          {cats.map(c => (
            <View key={c} style={styles.wrapItem}>
              <Chip t={t} label={c} selected={note.category === c} onPress={() => updateNote(note.id, { category: c })} />
            </View>
          ))}
        </View>

        <SectionTitle t={t}>Priority</SectionTitle>
        <View style={styles.wrap}>
          {(['high', 'medium', 'low'] as const).map(p => (
            <Chip key={p} t={t} label={p[0].toUpperCase() + p.slice(1)} selected={note.priority === p} onPress={() => updateNote(note.id, { priority: p })} />
          ))}
        </View>

        {note.tags.length > 0 && (
          <Text style={[styles.tags, { color: t.primary }]}>{note.tags.map(x => `#${x}`).join('  ')}</Text>
        )}

        {note.actionItems.length > 0 && (
          <>
            <SectionTitle t={t}>Next steps</SectionTitle>
            {note.actionItems.map((a, i) => (
              <Text key={i} style={[styles.item, { color: t.text }]}>
                ›  {a}
              </Text>
            ))}
          </>
        )}

        <SectionTitle t={t}>Text</SectionTitle>
        <Text selectable style={[styles.transcript, { color: t.text }]}>
          {note.transcript || '(no text yet)'}
        </Text>

        {!!note.error && <Text style={[styles.error, { color: t.error }]}>{note.error}</Text>}
        {(note.stage === 'failed' || !!note.error) && (
          <View style={styles.retry}>
            <Button t={t} label="Try again" onPress={() => PocketPilot.retry(note.id)} />
          </View>
        )}
      </ScrollView>
    </View>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  body: { padding: 16, paddingBottom: 48 },
  title: { fontSize: 24, fontWeight: '600' },
  meta: { marginTop: 6, fontSize: 13 },
  wrap: { flexDirection: 'row', flexWrap: 'wrap' },
  wrapItem: { marginBottom: 6 },
  tags: { marginTop: 14, fontSize: 14 },
  item: { fontSize: 15, marginVertical: 3 },
  transcript: { fontSize: 16, lineHeight: 24 },
  error: { marginTop: 16 },
  retry: { marginTop: 16 },
});
