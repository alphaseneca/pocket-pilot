// Shared pieces for the second brain: choosing a place, and text with **bold**.
import React, { useState } from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { boldRuns, PLACE_KINDS } from './filters';
import { AppState, Item, KIND_LABEL, saveItem } from './native';
import { Theme } from './theme';
import { Button, SectionTitle } from './ui';

export function BoldText({ t, text, style }: { t: Theme; text: string; style?: object }) {
  return (
    <Text selectable style={[{ color: t.text }, style]}>
      {boldRuns(text).map((r, i) => (
        <Text key={i} style={r.bold ? styles.bold : undefined}>
          {r.text}
        </Text>
      ))}
    </Text>
  );
}

/**
 * "Move to…": the Inbox, or any active Project, Area or Resource. A new project
 * can be made on the spot.
 */
export function PlacePicker({
  t,
  s,
  visible,
  current,
  onPick,
  onClose,
}: {
  t: Theme;
  s: AppState;
  visible: boolean;
  current: string | null;
  onPick: (placeId: string | null) => void;
  onClose: () => void;
}) {
  const [newName, setNewName] = useState('');
  const active = (k: Item['kind']) => s.brain.items.filter(i => i.kind === k && i.status === 'Active').sort((a, b) => a.name.localeCompare(b.name));
  const row = (id: string | null, label: string) => (
    <Pressable key={id ?? 'inbox'} onPress={() => onPick(id)} style={styles.row} android_ripple={{ color: t.chip }}>
      <Text style={{ color: t.text, fontSize: 16, fontWeight: current === id ? '700' : '400' }}>
        {current === id ? '✓ ' : ''}
        {label}
      </Text>
    </Pressable>
  );
  return (
    <Modal visible={visible} animationType="slide" transparent onRequestClose={onClose}>
      <View style={styles.backdrop}>
        <View style={[styles.sheet, { backgroundColor: t.bg }]}>
          <View style={styles.head}>
            <Text style={[styles.title, { color: t.text }]}>Move to…</Text>
            <Button t={t} kind="text" label="Cancel" onPress={onClose} />
          </View>
          <ScrollView>
            {row(null, 'Inbox (decide later)')}
            {PLACE_KINDS.map(k => {
              const list = active(k);
              if (list.length === 0) return null;
              return (
                <View key={k}>
                  <SectionTitle t={t}>{KIND_LABEL[k]}s</SectionTitle>
                  {list.map(i => row(i.id, i.name))}
                </View>
              );
            })}
            <SectionTitle t={t}>New project</SectionTitle>
            <View style={styles.newRow}>
              <TextInput
                style={[styles.input, { color: t.text, borderColor: t.border, backgroundColor: t.card }]}
                value={newName}
                onChangeText={setNewName}
                placeholder="Project name"
                placeholderTextColor={t.sub}
              />
              <Button
                t={t}
                label="Create"
                disabled={!newName.trim()}
                onPress={async () => {
                  const id = await saveItem({ kind: 'project', name: newName.trim() });
                  setNewName('');
                  onPick(id);
                }}
              />
            </View>
          </ScrollView>
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  bold: { fontWeight: '700' },
  backdrop: { flex: 1, backgroundColor: '#0006', justifyContent: 'flex-end' },
  sheet: { maxHeight: '85%', borderTopLeftRadius: 16, borderTopRightRadius: 16, padding: 16, paddingBottom: 32 },
  head: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  title: { fontSize: 18, fontWeight: '600' },
  row: { paddingVertical: 12 },
  newRow: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  input: { flex: 1, borderWidth: 1, borderRadius: 8, paddingHorizontal: 12, paddingVertical: 8, fontSize: 15 },
});
