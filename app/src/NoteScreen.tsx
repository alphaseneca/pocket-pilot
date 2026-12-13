import React, { useState } from 'react';
import { ActivityIndicator, Alert, Linking, Modal, ScrollView, Share, StyleSheet, Text, TextInput, View } from 'react-native';
import { placeLabel, when } from './filters';
import { AppState, Comparison, Note, PocketPilot, TASK_STATUSES } from './native';
import { BoldText, PlacePicker } from './pickers';
import { Theme } from './theme';
import { Button, Chip, Header, HeaderAction, SectionTitle } from './ui';

export function NoteScreen({
  t,
  s,
  note,
  onBack,
  onOpenNote,
  onLog,
}: {
  t: Theme;
  s: AppState;
  note: Note;
  onBack: () => void;
  onOpenNote: (id: string) => void;
  onLog: (noteId: string) => void;
}) {
  const [picking, setPicking] = useState(false);
  const [editing, setEditing] = useState(false);
  const [title, setTitle] = useState(note.title);
  const [rerunning, setRerunning] = useState(false);
  const [comparison, setComparison] = useState<Comparison | null>(null);
  const [showOriginal, setShowOriginal] = useState(false);
  const tasks = s.brain.tasks.filter(x => x.noteId === note.id);
  const related = note.relatedIds.map(id => s.notes.find(n => n.id === id)).filter((n): n is Note => !!n);
  const busy = note.stage === 'transcribing' || note.stage === 'organizing';
  const where = placeLabel(note, s.brain.items);
  const hasKey = !!(s.provider === 'gemini' ? s.geminiKey : s.apiKey);

  const del = () =>
    Alert.alert(
      'Delete this note?',
      'The note, its recording and its tasks are removed from this phone. In Notion they go to the trash (you can restore them there for 30 days).',
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: 'Delete',
          style: 'destructive',
          onPress: () => {
            PocketPilot.deleteNote(note.id);
            onBack();
          },
        },
      ],
    );

  const rerun = async () => {
    setRerunning(true);
    try {
      setComparison(JSON.parse(await PocketPilot.rerun(note.id)));
    } catch (e) {
      Alert.alert('Could not re-run', String((e as Error).message ?? e));
    } finally {
      setRerunning(false);
    }
  };

  return (
    <View style={styles.flex}>
      <Header
        t={t}
        title={where}
        onBack={onBack}
        right={
          <>
            <HeaderAction t={t} label="Share" onPress={() => Share.share({ message: `${note.title}\n\n${note.body || note.transcript}` })} />
            <HeaderAction t={t} label="Delete" onPress={del} />
          </>
        }
      />
      <ScrollView contentContainerStyle={styles.body}>
        {editing ? (
          <View>
            <TextInput
              style={[styles.titleInput, { color: t.text, borderColor: t.border, backgroundColor: t.card }]}
              value={title}
              onChangeText={setTitle}
              multiline
              autoFocus
            />
            <View style={styles.row}>
              <Button
                t={t}
                label="Save"
                onPress={() => {
                  PocketPilot.renameNote(note.id, title);
                  setEditing(false);
                }}
              />
              <Button t={t} kind="text" label="Cancel" onPress={() => setEditing(false)} />
            </View>
          </View>
        ) : (
          <Text selectable style={[styles.title, { color: t.text }]} onLongPress={() => setEditing(true)}>
            {note.title}
          </Text>
        )}
        <Text style={[styles.meta, { color: t.sub }]}>
          {[note.kind, new Date(when(note)).toLocaleString(), note.language === 'ne' ? 'Nepali' : note.language === 'mixed' ? 'Nepali + English' : null]
            .filter(Boolean)
            .join('  ·  ')}
          {editing ? '' : '   (long-press the title to rename)'}
        </Text>

        {/* ------------------------------------------------ where it went */}
        <View style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}>
          {busy ? (
            <Text style={{ color: t.sub }}>
              {note.stage === 'transcribing'
                ? 'Transcribing...'
                : s.online
                  ? 'Sorting with AI...'
                  : 'Waiting for internet'}
            </Text>
          ) : (
            <>
              <Text style={{ color: t.text, fontWeight: '600' }}>
                {note.placeId ? `In ${where}` : 'In the Inbox'}
                {note.placeId && note.placedBy ? (note.placedBy === 'ai' ? '  ·  filed by AI' : '  ·  filed by you') : ''}
              </Text>
              {!!note.reason && <Text style={[styles.help, { color: t.sub }]}>Why: {note.reason}</Text>}
              {!note.placeId && !!note.suggestedPlace && (
                <Text style={[styles.help, { color: t.sub }]}>The AI suggests: {note.suggestedPlace}</Text>
              )}
              {!note.placeId && !!note.suggestedProject && (
                <Text style={[styles.help, { color: t.sub }]}>Looks like a new project: {note.suggestedProject}</Text>
              )}
              <View style={[styles.row, styles.wrap]}>
                {!note.placeId && !!note.suggestedPlace && (
                  <Button t={t} label="Accept" onPress={() => PocketPilot.acceptSuggestion(note.id)} />
                )}
                {!note.placeId && !!note.suggestedProject && (
                  <Button t={t} kind="text" label={`Create "${note.suggestedProject}"`} onPress={() => PocketPilot.createSuggestedProject(note.id)} />
                )}
                <Button t={t} kind="text" label="Move to…" onPress={() => setPicking(true)} />
                <Button
                  t={t}
                  kind="text"
                  label={note.archived ? 'Restore' : 'Archive'}
                  onPress={() => PocketPilot.archiveNote(note.id, !note.archived)}
                />
              </View>
              <Text style={[styles.help, { color: t.sub }]}>
                {!s.notion.connected
                  ? 'On this phone'
                  : note.dirty
                    ? 'Waiting for Notion'
                    : note.notionUrl
                      ? 'In Notion'
                      : ''}
              </Text>
              {!!note.notionUrl && <Button t={t} kind="text" label="Open in Notion" onPress={() => Linking.openURL(note.notionUrl!)} />}
            </>
          )}
        </View>

        {!!note.error && <Text style={[styles.error, { color: t.error }]}>{note.error}</Text>}
        {(note.stage === 'failed' || !!note.error) && (
          <View style={styles.space}>
            <Button t={t} label="Try again" onPress={() => PocketPilot.retry(note.id)} />
          </View>
        )}

        {!!note.summary && (
          <>
            <SectionTitle t={t}>Summary</SectionTitle>
            <BoldText t={t} text={note.summary} style={styles.text} />
          </>
        )}
        {note.keyPoints.length > 0 && (
          <>
            <SectionTitle t={t}>Key points</SectionTitle>
            {note.keyPoints.map((k, i) => (
              <BoldText key={i} t={t} text={`•  ${k}`} style={styles.item} />
            ))}
          </>
        )}

        {tasks.length > 0 && (
          <>
            <SectionTitle t={t}>Tasks</SectionTitle>
            {tasks.map(task => (
              <View key={task.id} style={styles.task}>
                <Text style={[styles.text, { color: t.text }, task.status === 'Done' && styles.strike]}>
                  {task.title}
                  {task.due ? `  ·  due ${task.due}` : ''}
                  {task.waitingOn ? `  ·  waiting on ${task.waitingOn}` : ''}
                </Text>
                <ScrollView horizontal showsHorizontalScrollIndicator={false} style={styles.space}>
                  {TASK_STATUSES.map(st => (
                    <Chip key={st} t={t} label={st} selected={task.status === st} onPress={() => PocketPilot.setTaskStatus(task.id, st)} />
                  ))}
                </ScrollView>
              </View>
            ))}
          </>
        )}

        <SectionTitle t={t}>Note</SectionTitle>
        <BoldText t={t} text={note.body || note.transcript || '(no text yet)'} style={styles.text} />

        {!!note.translation && (
          <>
            <SectionTitle t={t}>English translation</SectionTitle>
            <BoldText t={t} text={note.translation} style={styles.text} />
          </>
        )}

        {!!note.body && note.transcript.trim() !== note.body.trim() && (
          <>
            <Button t={t} kind="text" label={showOriginal ? 'Hide original words' : 'Show original words'} onPress={() => setShowOriginal(!showOriginal)} />
            {showOriginal && (
              <Text selectable style={[styles.text, { color: t.sub }]}>
                {note.transcript}
              </Text>
            )}
          </>
        )}

        {related.length > 0 && (
          <>
            <SectionTitle t={t}>Related notes</SectionTitle>
            {related.map(r => (
              <Text key={r.id} style={[styles.link, { color: t.primary }]} onPress={() => onOpenNote(r.id)}>
                {r.title}
              </Text>
            ))}
          </>
        )}

        <SectionTitle t={t}>How this note was handled</SectionTitle>
        <View style={[styles.row, styles.wrap]}>
          <Button t={t} kind="text" label="See its log" onPress={() => onLog(note.id)} />
          {hasKey && !busy && !!note.transcript && (
            <Button t={t} kind="text" label={rerunning ? 'Asking the AI...' : 'Re-run with current instructions'} disabled={rerunning} onPress={rerun} />
          )}
        </View>
        {rerunning && <ActivityIndicator color={t.primary} />}
        {note.promptVersion != null && (
          <Text style={[styles.help, { color: t.sub }]}>Sorted with AI instructions v{note.promptVersion}.</Text>
        )}
      </ScrollView>

      <PlacePicker
        t={t}
        s={s}
        visible={picking}
        current={note.placeId}
        onClose={() => setPicking(false)}
        onPick={id => {
          setPicking(false);
          PocketPilot.moveNote(note.id, id);
        }}
      />
      <CompareModal
        t={t}
        c={comparison}
        onApply={() => {
          PocketPilot.applyRerun(note.id);
          setComparison(null);
        }}
        onDiscard={() => {
          PocketPilot.discardRerun(note.id);
          setComparison(null);
        }}
      />
    </View>
  );
}

/** Old filing next to what the current instructions would do. */
export function CompareModal({ t, c, onApply, onDiscard }: { t: Theme; c: Comparison | null; onApply: () => void; onDiscard: () => void }) {
  const side = (label: string, x: Comparison['old'] | Comparison['new']) => (
    <View style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}>
      <Text style={{ color: t.sub, fontSize: 13 }}>{label}</Text>
      <Text style={{ color: t.text, fontWeight: '600', marginTop: 4 }}>{x.place}</Text>
      <Text style={{ color: t.text, marginTop: 4 }}>{x.title}</Text>
      {!!x.kind && <Text style={{ color: t.sub, fontSize: 13 }}>{x.kind}</Text>}
      {!!x.reason && <Text style={{ color: t.sub, fontSize: 13, marginTop: 4 }}>Why: {x.reason}</Text>}
      {x.tasks.map((tk, i) => (
        <Text key={i} style={{ color: t.text, fontSize: 13 }}>
          •  {tk}
        </Text>
      ))}
    </View>
  );
  return (
    <Modal visible={!!c} transparent animationType="fade" onRequestClose={onDiscard}>
      <View style={styles.backdrop}>
        <View style={[styles.sheet, { backgroundColor: t.bg }]}>
          <ScrollView>
            <Text style={[styles.sheetTitle, { color: t.text }]}>Re-run result</Text>
            {c && side('Now', c.old)}
            {c && side('With current instructions', c.new)}
          </ScrollView>
          <View style={[styles.row, styles.space]}>
            <Button t={t} label="Apply" onPress={onApply} />
            <Button t={t} kind="text" label="Discard" onPress={onDiscard} />
          </View>
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  body: { padding: 16, paddingBottom: 48 },
  title: { fontSize: 24, fontWeight: '600' },
  titleInput: { fontSize: 20, borderWidth: 1, borderRadius: 8, padding: 10 },
  meta: { marginTop: 6, fontSize: 13 },
  card: { marginTop: 14, padding: 12, borderRadius: 10, borderWidth: StyleSheet.hairlineWidth },
  help: { marginTop: 6, fontSize: 13, lineHeight: 18 },
  row: { flexDirection: 'row', alignItems: 'center' },
  wrap: { flexWrap: 'wrap', marginTop: 6 },
  item: { fontSize: 15, marginVertical: 3 },
  text: { fontSize: 16, lineHeight: 24 },
  strike: { textDecorationLine: 'line-through', opacity: 0.6 },
  task: { marginBottom: 12 },
  link: { fontSize: 15, marginVertical: 4 },
  error: { marginTop: 16 },
  space: { marginTop: 8 },
  backdrop: { flex: 1, backgroundColor: '#0006', justifyContent: 'center', padding: 16 },
  sheet: { maxHeight: '90%', borderRadius: 16, padding: 16 },
  sheetTitle: { fontSize: 18, fontWeight: '600' },
});
