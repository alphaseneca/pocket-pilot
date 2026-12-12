// The second brain at a glance: Projects, Areas, Resources (PARA) and Goals,
// with how many notes and open tasks each has. Create and edit them here; they
// go to Notion on the next sync.
import React, { useState } from 'react';
import { Alert, Modal, Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { AppState, ITEM_STATUSES, Item, ItemKind, KIND_LABEL, saveItem } from './native';
import { Theme } from './theme';
import { Button, Chip, Header, SectionTitle } from './ui';

const ORDER: ItemKind[] = ['project', 'area', 'resource', 'goal'];
const ABOUT: Record<ItemKind, string> = {
  project: 'Short efforts with a goal and an end.',
  area: 'Ongoing responsibilities you keep up.',
  resource: 'Topics you keep for reference.',
  goal: 'What your projects add up to.',
};

export function BrainScreen({ t, s, onBack, onOpenPlace }: { t: Theme; s: AppState; onBack: () => void; onOpenPlace: (id: string) => void }) {
  const [editing, setEditing] = useState<Partial<Item> & { kind: ItemKind } | null>(null);
  const [showArchived, setShowArchived] = useState(false);
  const notesIn = (id: string) => s.notes.filter(n => n.placeId === id && !n.archived).length;
  const openTasks = (it: Item) =>
    s.brain.tasks.filter(x => (x.projectId === it.id || x.areaId === it.id) && x.status !== 'Done').length;
  const inbox = s.notes.filter(n => !n.placeId && !n.archived && n.stage === 'ready').length;

  return (
    <View style={styles.flex}>
      <Header t={t} title="Second brain" onBack={onBack} />
      <ScrollView contentContainerStyle={styles.body}>
        <Text style={{ color: t.sub }}>
          {inbox} in the Inbox  ·  {s.notes.filter(n => n.archived).length} archived  ·{' '}
          {s.brain.tasks.filter(x => x.status === 'Next action').length} next actions
        </Text>
        {ORDER.map(kind => {
          const list = s.brain.items
            .filter(i => i.kind === kind && (showArchived || i.status === 'Active' || i.status === 'On hold'))
            .sort((a, b) => a.name.localeCompare(b.name));
          return (
            <View key={kind}>
              <View style={styles.sectionRow}>
                <SectionTitle t={t}>{KIND_LABEL[kind]}s</SectionTitle>
                <Button t={t} kind="text" label="+ Add" onPress={() => setEditing({ kind, name: '' })} />
              </View>
              <Text style={[styles.about, { color: t.sub }]}>{ABOUT[kind]}</Text>
              {list.length === 0 && <Text style={[styles.about, { color: t.sub }]}>None yet.</Text>}
              {list.map(it => {
                const extra = [
                  it.status !== 'Active' ? it.status : null,
                  kind !== 'goal' ? `${notesIn(it.id)} notes` : null,
                  kind === 'project' || kind === 'area' ? `${openTasks(it)} open tasks` : null,
                  it.deadline ? `due ${it.deadline}` : null,
                  it.dirty && s.notion.connected ? 'not in Notion yet' : null,
                ]
                  .filter(Boolean)
                  .join('  ·  ');
                return (
                  <Pressable
                    key={it.id}
                    style={styles.item}
                    android_ripple={{ color: t.chip }}
                    onPress={() => (kind === 'goal' ? setEditing(it) : onOpenPlace(it.id))}
                    onLongPress={() => setEditing(it)}>
                    <Text style={{ color: t.text, fontSize: 16 }}>{it.name}</Text>
                    <Text style={{ color: t.sub, fontSize: 13 }}>{extra}</Text>
                  </Pressable>
                );
              })}
            </View>
          );
        })}
        <View style={styles.space}>
          <Button t={t} kind="text" label={showArchived ? 'Hide archived and finished' : 'Show archived and finished'} onPress={() => setShowArchived(!showArchived)} />
        </View>
        <Text style={[styles.about, { color: t.sub }]}>Tap a place to see its notes. Long-press to edit it.</Text>
      </ScrollView>
      {editing && <ItemEditor t={t} s={s} item={editing} onClose={() => setEditing(null)} />}
    </View>
  );
}

function ItemEditor({ t, s, item, onClose }: { t: Theme; s: AppState; item: Partial<Item> & { kind: ItemKind }; onClose: () => void }) {
  const [name, setName] = useState(item.name ?? '');
  const [status, setStatus] = useState(item.status ?? 'Active');
  const [areaId, setAreaId] = useState<string | null>(item.areaId ?? null);
  const [goalId, setGoalId] = useState<string | null>(item.goalId ?? null);
  const [description, setDescription] = useState(item.description ?? '');
  const [deadline, setDeadline] = useState(item.deadline ?? '');
  const kind = item.kind;
  const areas = s.brain.items.filter(i => i.kind === 'area' && i.status === 'Active');
  const goals = s.brain.items.filter(i => i.kind === 'goal' && i.status === 'Active');
  const input = [styles.input, { color: t.text, borderColor: t.border, backgroundColor: t.card }];

  const save = async () => {
    if (deadline && !/^\d{4}-\d{2}-\d{2}$/.test(deadline)) {
      Alert.alert('Date', 'Write the date as YYYY-MM-DD, e.g. 2027-01-31.');
      return;
    }
    try {
      await saveItem({ id: item.id, kind, name, status, areaId, goalId, description, deadline: deadline || null });
      onClose();
    } catch (e) {
      Alert.alert('Could not save', String((e as Error).message ?? e));
    }
  };

  return (
    <Modal visible transparent animationType="slide" onRequestClose={onClose}>
      <View style={styles.backdrop}>
        <View style={[styles.sheet, { backgroundColor: t.bg }]}>
          <ScrollView keyboardShouldPersistTaps="handled">
            <Text style={[styles.sheetTitle, { color: t.text }]}>
              {item.id ? 'Edit' : 'New'} {KIND_LABEL[kind].toLowerCase()}
            </Text>
            <TextInput style={[input, styles.space]} value={name} onChangeText={setName} placeholder="Name" placeholderTextColor={t.sub} autoFocus={!item.id} />
            <SectionTitle t={t}>Status</SectionTitle>
            <View style={styles.wrap}>
              {ITEM_STATUSES[kind].map(st => (
                <Chip key={st} t={t} label={st} selected={status === st} onPress={() => setStatus(st)} />
              ))}
            </View>
            {kind !== 'area' && areas.length > 0 && (
              <>
                <SectionTitle t={t}>Area</SectionTitle>
                <View style={styles.wrap}>
                  <Chip t={t} label="None" selected={!areaId} onPress={() => setAreaId(null)} />
                  {areas.map(a => (
                    <Chip key={a.id} t={t} label={a.name} selected={areaId === a.id} onPress={() => setAreaId(a.id)} />
                  ))}
                </View>
              </>
            )}
            {kind === 'project' && goals.length > 0 && (
              <>
                <SectionTitle t={t}>Goal</SectionTitle>
                <View style={styles.wrap}>
                  <Chip t={t} label="None" selected={!goalId} onPress={() => setGoalId(null)} />
                  {goals.map(g => (
                    <Chip key={g.id} t={t} label={g.name} selected={goalId === g.id} onPress={() => setGoalId(g.id)} />
                  ))}
                </View>
              </>
            )}
            {kind !== 'goal' && (
              <>
                <SectionTitle t={t}>{kind === 'project' ? 'Outcome (what "done" looks like)' : 'Description'}</SectionTitle>
                <TextInput style={input} value={description} onChangeText={setDescription} multiline placeholderTextColor={t.sub} />
              </>
            )}
            {(kind === 'project' || kind === 'goal') && (
              <>
                <SectionTitle t={t}>{kind === 'project' ? 'Deadline' : 'Target date'}</SectionTitle>
                <TextInput style={input} value={deadline} onChangeText={setDeadline} placeholder="YYYY-MM-DD" placeholderTextColor={t.sub} />
              </>
            )}
            <Text style={[styles.about, { color: t.sub }]}>
              The AI reads names and descriptions to decide where notes go, so a clear description helps.
            </Text>
          </ScrollView>
          <View style={[styles.row, styles.space]}>
            <Button t={t} label="Save" disabled={!name.trim()} onPress={save} />
            <Button t={t} kind="text" label="Cancel" onPress={onClose} />
          </View>
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  body: { padding: 16, paddingBottom: 48 },
  sectionRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  about: { fontSize: 13, marginBottom: 4 },
  item: { paddingVertical: 10 },
  space: { marginTop: 10 },
  row: { flexDirection: 'row', alignItems: 'center' },
  wrap: { flexDirection: 'row', flexWrap: 'wrap', rowGap: 6 },
  input: { borderWidth: 1, borderRadius: 8, paddingHorizontal: 12, paddingVertical: 10, fontSize: 15 },
  backdrop: { flex: 1, backgroundColor: '#0006', justifyContent: 'flex-end' },
  sheet: { maxHeight: '90%', borderTopLeftRadius: 16, borderTopRightRadius: 16, padding: 16, paddingBottom: 32 },
  sheetTitle: { fontSize: 18, fontWeight: '600' },
});
