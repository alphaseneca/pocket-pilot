import React, { useState } from 'react';
import { Linking, Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { AppState, PocketPilot, Provider } from './native';
import { Theme } from './theme';
import { Button, Chip, Header, Progress, SectionTitle } from './ui';

function KeyInput({ t, value, onChange, placeholder }: { t: Theme; value: string; onChange: (v: string) => void; placeholder: string }) {
  const [show, setShow] = useState(false);
  return (
    <View style={styles.keyRow}>
      <TextInput
        style={[styles.input, styles.flex, { color: t.text, borderColor: t.border, backgroundColor: t.card }]}
        value={value}
        onChangeText={onChange}
        placeholder={placeholder}
        placeholderTextColor={t.sub}
        secureTextEntry={!show}
        autoCapitalize="none"
        autoCorrect={false}
      />
      <Pressable onPress={() => setShow(!show)} style={styles.show} hitSlop={8}>
        <Text style={{ color: t.primary }}>{show ? 'Hide' : 'Show'}</Text>
      </Pressable>
    </View>
  );
}

export function SettingsScreen({ t, s, onBack }: { t: Theme; s: AppState; onBack: () => void }) {
  const [claudeKey, setClaudeKey] = useState(s.apiKey);
  const [geminiKey, setGeminiKey] = useState(s.geminiKey);
  const [cats, setCats] = useState(s.categories.join(', '));
  const [notionToken, setNotionToken] = useState(s.notion.token);
  const [notionDb, setNotionDb] = useState(s.notion.db);
  const tr = s.transcriber;
  const n = s.notion;

  const input = [styles.input, { color: t.text, borderColor: t.border, backgroundColor: t.card }];
  const link = (label: string, url: string) => (
    <Text style={{ color: t.primary }} onPress={() => Linking.openURL(url)}>
      {label}
    </Text>
  );

  return (
    <View style={styles.flex}>
      <Header t={t} title="Settings" onBack={onBack} />
      <ScrollView contentContainerStyle={styles.body} keyboardShouldPersistTaps="handled">
        {/* ---------------------------------------------------------- AI */}
        <SectionTitle t={t}>Sorting with AI</SectionTitle>
        <Text style={{ color: t.sub }}>
          Only the text of each note is sent, never the audio. The AI works out what the note is about and files it.
        </Text>
        <View style={[styles.row, styles.gap]}>
          {(['claude', 'gemini'] as Provider[]).map(p => (
            <Chip key={p} t={t} label={p === 'claude' ? 'Claude' : 'Gemini'} selected={s.provider === p} onPress={() => PocketPilot.setProvider(p)} />
          ))}
        </View>
        {s.provider === 'claude' ? (
          <>
            <KeyInput
              t={t}
              value={claudeKey}
              onChange={v => {
                setClaudeKey(v);
                PocketPilot.setApiKey(v);
              }}
              placeholder="Claude API key"
            />
            <Text style={[styles.help, { color: t.sub }]}>
              Get a key at {link('console.anthropic.com', 'https://console.anthropic.com/settings/keys')}. Uses Claude Opus 5.5.
            </Text>
          </>
        ) : (
          <>
            <KeyInput
              t={t}
              value={geminiKey}
              onChange={v => {
                setGeminiKey(v);
                PocketPilot.setGeminiKey(v);
              }}
              placeholder="Gemini API key"
            />
            <Text style={[styles.help, { color: t.sub }]}>
              Get a key at {link('aistudio.google.com/apikey', 'https://aistudio.google.com/apikey')} (restrict it to the Gemini API). Uses Gemini 3.5 Flash-Lite.
            </Text>
          </>
        )}

        {/* ---------------------------------------------------------- Notion */}
        <SectionTitle t={t}>Notion</SectionTitle>
        <Text style={{ color: t.sub }}>
          Connect a Notion database and every note becomes a row in it. Categories, status, tags and projects come from the
          database's own options, so nothing gets made up.
        </Text>
        <KeyInput t={t} value={notionToken} onChange={setNotionToken} placeholder="Notion integration token (ntn_...)" />
        <TextInput
          style={[input, styles.space]}
          value={notionDb}
          onChangeText={setNotionDb}
          placeholder="Database link (Share → Copy link)"
          placeholderTextColor={t.sub}
          autoCapitalize="none"
          autoCorrect={false}
        />
        <View style={[styles.row, styles.gap]}>
          <Button t={t} label={n.connected ? 'Save and reconnect' : 'Connect'} disabled={n.busy} onPress={() => PocketPilot.connectNotion(notionToken, notionDb)} />
          {n.connected && <Button t={t} kind="text" label="Refresh" disabled={n.busy} onPress={() => PocketPilot.refreshNotion()} />}
          {n.connected && (
            <Button
              t={t}
              kind="text"
              label="Disconnect"
              onPress={() => {
                setNotionToken('');
                setNotionDb('');
                PocketPilot.disconnectNotion();
              }}
            />
          )}
        </View>
        {n.busy && <Progress t={t} value={null} />}
        {!!n.status && <Text style={[styles.help, { color: n.status.startsWith('Notion:') ? t.error : t.sub }]}>{n.status}</Text>}
        {n.connected && (
          <View style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}>
            <Text style={{ color: t.text, fontWeight: '600' }}>✓ Connected to {n.title || 'your database'}</Text>
            {!!n.categoryColumn && <Text style={[styles.help, { color: t.sub }]}>Category on the stick comes from: {n.categoryColumn}</Text>}
            {!!n.projectColumn && <Text style={[styles.help, { color: t.sub }]}>Projects come from: {n.projectColumn}</Text>}
            <Text style={[styles.help, { color: t.sub }]}>Columns: {n.summary}</Text>
          </View>
        )}
        {!n.connected && (
          <Text style={[styles.help, { color: t.sub }]}>
            How to: 1) At {link('notion.so/profile/integrations', 'https://www.notion.so/profile/integrations')} create an internal integration
            and copy its token. 2) Open your notes database in Notion, ••• → Connections → add the integration (also add it to your Projects
            database if notes link to projects). 3) Paste the token and the database link here and tap Connect.
          </Text>
        )}

        {!n.connected && (
          <>
            <Text style={[styles.label, { color: t.sub }]}>Categories without Notion (comma separated)</Text>
            <TextInput
              style={input}
              value={cats}
              onChangeText={setCats}
              onEndEditing={() => PocketPilot.setCategories(cats)}
              onSubmitEditing={() => PocketPilot.setCategories(cats)}
              placeholderTextColor={t.sub}
            />
          </>
        )}

        {/* ---------------------------------------------------------- speech */}
        <SectionTitle t={t}>Speech recognition (on this phone)</SectionTitle>
        {s.models.map(m => {
          const sel = tr.modelId === m.id;
          return (
            <Pressable
              key={m.id}
              onPress={() => !tr.busy && PocketPilot.setSpeechModel(m.id)}
              style={styles.radioRow}
              accessibilityRole="radio"
              accessibilityState={{ checked: sel }}>
              <View style={[styles.radio, { borderColor: sel ? t.primary : t.sub }]}>
                {sel && <View style={[styles.radioDot, { backgroundColor: t.primary }]} />}
              </View>
              <View style={styles.flex}>
                <Text style={{ color: t.text, fontSize: 15 }}>
                  {m.label}
                  {m.installed ? '  ·  downloaded' : ''}
                </Text>
                <Text style={{ color: t.sub, fontSize: 13 }}>{m.description}</Text>
              </View>
            </Pressable>
          );
        })}
        {tr.ready ? (
          <Text style={{ color: t.text, marginTop: 8 }}>✓ Model ready</Text>
        ) : (
          <View style={styles.space}>
            <Button t={t} label={tr.status ?? 'Download selected model'} onPress={() => PocketPilot.downloadModel()} disabled={tr.busy} />
            {(tr.busy || tr.downloadProgress != null) && <Progress t={t} value={tr.downloadProgress} />}
          </View>
        )}

        {/* ---------------------------------------------------------- stick */}
        <SectionTitle t={t}>Stick</SectionTitle>
        <Pressable onPress={() => PocketPilot.repair()} style={styles.listRow}>
          <Text style={{ color: t.text, fontSize: 15 }}>Pair a different stick</Text>
          <Text style={{ color: t.sub, fontSize: 13 }}>{s.link.deviceId ?? 'Not paired yet'}</Text>
        </Pressable>
        <Pressable onPress={() => PocketPilot.requestIgnoreBatteryOptimizations()} style={styles.listRow}>
          <Text style={{ color: t.text, fontSize: 15 }}>Allow running in the background</Text>
          <Text style={{ color: t.sub, fontSize: 13 }}>Needed to receive notes while the app is closed.</Text>
        </Pressable>
        <Text style={[styles.version, { color: t.sub }]}>Pocket Pilot 0.1.0</Text>
      </ScrollView>
    </View>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  row: { flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap' },
  gap: { marginTop: 10 },
  body: { padding: 16, paddingBottom: 48 },
  input: { borderWidth: 1, borderRadius: 8, paddingHorizontal: 12, paddingVertical: 10, fontSize: 15 },
  keyRow: { flexDirection: 'row', alignItems: 'center', marginTop: 10 },
  show: { marginLeft: 12 },
  space: { marginTop: 10 },
  help: { marginTop: 6, fontSize: 13, lineHeight: 18 },
  card: { marginTop: 10, padding: 12, borderRadius: 10, borderWidth: StyleSheet.hairlineWidth },
  label: { marginTop: 16, marginBottom: 6, fontSize: 13 },
  radioRow: { flexDirection: 'row', alignItems: 'center', paddingVertical: 10 },
  radio: { width: 20, height: 20, borderRadius: 10, borderWidth: 2, alignItems: 'center', justifyContent: 'center', marginRight: 14 },
  radioDot: { width: 10, height: 10, borderRadius: 5 },
  listRow: { paddingVertical: 12 },
  version: { marginTop: 24, fontSize: 12, textAlign: 'center' },
});
