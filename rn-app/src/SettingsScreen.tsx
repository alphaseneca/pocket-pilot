import React, { useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { AppState, OutputLanguage, PocketPilot, Provider } from './native';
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
  const [notionToken, setNotionToken] = useState(s.notion.token);
  const [notionRoot, setNotionRoot] = useState(s.notion.root);
  const [houseRules, setHouseRules] = useState(s.instructions.houseRules);
  const [custom, setCustom] = useState(s.instructions.custom || s.instructions.builtIn);
  const [useCustom, setUseCustom] = useState(s.instructions.useCustom);
  const [showBuiltIn, setShowBuiltIn] = useState(false);
  const ins = s.instructions;
  const insChanged = houseRules.trim() !== ins.houseRules || useCustom !== ins.useCustom || (useCustom && custom.trim() !== ins.custom);
  const tr = s.transcriber;
  const n = s.notion;

  const input = [styles.input, { color: t.text, borderColor: t.border, backgroundColor: t.card }];

  return (
    <View style={styles.flex}>
      <Header t={t} title="Settings" onBack={onBack} />
      <ScrollView contentContainerStyle={styles.body} keyboardShouldPersistTaps="handled">
        {/* ---------------------------------------------------------- AI */}
        <SectionTitle t={t}>Sorting with AI</SectionTitle>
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
          </>
        )}

        <Text style={[styles.label, { color: t.sub }]}>Write titles, summaries and tasks in</Text>
        <View style={styles.row}>
          {([
            ['en', 'English'],
            ['ne', 'नेपाली'],
            ['same', 'Same as spoken'],
          ] as [OutputLanguage, string][]).map(([v, label]) => (
            <Chip key={v} t={t} label={label} selected={s.outputLanguage === v} onPress={() => PocketPilot.setOutputLanguage(v)} />
          ))}
        </View>

        {/* ---------------------------------------------------------- instructions */}
        <SectionTitle t={t}>AI instructions (v{ins.version})</SectionTitle>
        <Text style={[styles.label, { color: t.sub }]}>Your rules</Text>
        <TextInput
          style={[input, styles.multi]}
          value={houseRules}
          onChangeText={setHouseRules}
          multiline
          placeholder="e.g. Invoices go to Area: Finance"
          placeholderTextColor={t.sub}
        />
        <Pressable onPress={() => setUseCustom(!useCustom)} style={styles.radioRow}>
          <View style={[styles.box, { borderColor: useCustom ? t.primary : t.sub, backgroundColor: useCustom ? t.primary : 'transparent' }]} />
          <Text style={{ color: t.text, flex: 1 }}>Replace the built-in instructions</Text>
        </Pressable>
        {useCustom ? (
          <TextInput style={[input, styles.multi, styles.mono]} value={custom} onChangeText={setCustom} multiline />
        ) : (
          <>
            <Button t={t} kind="text" label={showBuiltIn ? 'Hide built-in instructions' : 'Show built-in instructions'} onPress={() => setShowBuiltIn(!showBuiltIn)} />
            {showBuiltIn && <Text selectable style={[styles.mono, styles.help, { color: t.sub }]}>{ins.builtIn}</Text>}
          </>
        )}
        <View style={[styles.row, styles.gap]}>
          <Button t={t} label="Save instructions" disabled={!insChanged} onPress={() => PocketPilot.setInstructions(houseRules, custom, useCustom)} />
          <Button
            t={t}
            kind="text"
            label="Reset"
            onPress={() => {
              setHouseRules('');
              setCustom(ins.builtIn);
              setUseCustom(false);
              PocketPilot.resetInstructions();
            }}
          />
        </View>

        {/* ---------------------------------------------------------- Notion */}
        <SectionTitle t={t}>Notion</SectionTitle>
        <KeyInput t={t} value={notionToken} onChange={setNotionToken} placeholder="Notion personal access token (ntn_...)" />
        <TextInput
          style={[input, styles.space]}
          value={notionRoot}
          onChangeText={setNotionRoot}
          placeholder="Optional: page to create missing databases in"
          placeholderTextColor={t.sub}
          autoCapitalize="none"
          autoCorrect={false}
        />
        <View style={[styles.row, styles.gap]}>
          <Button
            t={t}
            label={n.connected ? 'Look again' : 'Find my second brain'}
            disabled={n.busy}
            onPress={() => PocketPilot.connectNotion(notionToken, notionRoot)}
          />
          {n.connected && <Button t={t} kind="text" label="Sync now" disabled={n.syncing} onPress={() => PocketPilot.syncNow()} />}
          {n.connected && (
            <Button
              t={t}
              kind="text"
              label="Disconnect"
              onPress={() => {
                setNotionToken('');
                PocketPilot.disconnectNotion();
              }}
            />
          )}
        </View>
        {(n.busy || n.syncing) && <Progress t={t} value={null} />}
        {!!n.status && <Text style={[styles.help, { color: n.status.startsWith('Notion:') ? t.error : t.sub }]}>{n.status}</Text>}
        {n.connected && (
          <View style={[styles.card, { backgroundColor: t.card, borderColor: t.border }]}>
            <Text style={{ color: t.text, fontWeight: '600' }}>✓ Connected</Text>
            {n.report.map((line, i) => (
              <Text key={i} style={[styles.help, { color: t.sub }]}>
                {line}
              </Text>
            ))}
            <Text style={[styles.help, { color: t.sub }]}>
              {n.unsynced > 0 ? `${n.unsynced} change(s) waiting` : 'Up to date'}
              {n.lastSync ? `  ·  last sync ${new Date(n.lastSync).toLocaleString()}` : ''}
            </Text>
          </View>
        )}

        {/* ---------------------------------------------------------- speech */}
        <SectionTitle t={t}>Speech recognition</SectionTitle>
        {[...s.models].sort((a, b) => a.language.localeCompare(b.language)).map(m => {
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
                  {m.language === 'ne' ? 'Nepali: ' : 'English: '}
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
          <Text style={{ color: t.text, fontSize: 15 }}>Run in the background</Text>
        </Pressable>
        <Text style={[styles.version, { color: t.sub }]}>Pocket Pilot 0.2.0</Text>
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
  multi: { minHeight: 90, textAlignVertical: 'top' },
  mono: { fontFamily: 'monospace', fontSize: 12 },
  box: { width: 20, height: 20, borderRadius: 4, borderWidth: 2, marginRight: 12 },
  radioRow: { flexDirection: 'row', alignItems: 'center', paddingVertical: 10 },
  radio: { width: 20, height: 20, borderRadius: 10, borderWidth: 2, alignItems: 'center', justifyContent: 'center', marginRight: 14 },
  radioDot: { width: 10, height: 10, borderRadius: 5 },
  listRow: { paddingVertical: 12 },
  version: { marginTop: 24, fontSize: 12, textAlign: 'center' },
});
