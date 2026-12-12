import React, { useEffect, useRef, useState } from 'react';
import { PermissionsAndroid, Pressable, StyleSheet, Text, View } from 'react-native';
import { AppState, PocketPilot } from './native';
import { Theme } from './theme';

const HOLD_MS = 500;

async function micAllowed() {
  const p = PermissionsAndroid.PERMISSIONS.RECORD_AUDIO;
  if (await PermissionsAndroid.check(p)) return true;
  return (await PermissionsAndroid.request(p)) === PermissionsAndroid.RESULTS.GRANTED;
}

function clock(ms: number) {
  const s = Math.max(0, Math.floor(ms / 1000));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

/** Hold to talk and let go to save; or tap to start and tap again to save. */
export function RecordButton({ t, s }: { t: Theme; s: AppState }) {
  const recording = s.phone.recording;
  const [now, setNow] = useState(Date.now());
  const pressedAt = useRef(0);
  const startedHere = useRef(false);

  useEffect(() => {
    if (!recording) return;
    setNow(Date.now());
    const id = setInterval(() => setNow(Date.now()), 250);
    return () => clearInterval(id);
  }, [recording]);

  const onPressIn = async () => {
    pressedAt.current = Date.now();
    startedHere.current = false;
    if (recording) return;
    if (!(await micAllowed())) return;
    startedHere.current = true;
    PocketPilot.startRecording();
  };

  const onPressOut = () => {
    const held = Date.now() - pressedAt.current >= HOLD_MS;
    if (startedHere.current) {
      if (held) PocketPilot.stopRecording(); // push to talk; a short tap keeps it recording
    } else if (recording) {
      PocketPilot.stopRecording();
    }
  };

  return (
    <View style={styles.wrap} pointerEvents="box-none">
      {recording && (
        <View style={[styles.pill, { backgroundColor: t.card, borderColor: t.border }]}>
          <View style={styles.redDot} />
          <Text style={[styles.time, { color: t.text }]}>{clock(now - s.phone.startedAt)}</Text>
          <Pressable onPress={() => PocketPilot.discardRecording()} hitSlop={12} accessibilityLabel="Discard recording">
            <Text style={[styles.discard, { color: t.sub }]}>✕</Text>
          </Pressable>
        </View>
      )}
      <Pressable
        onPressIn={onPressIn}
        onPressOut={onPressOut}
        accessibilityRole="button"
        accessibilityLabel={recording ? 'Save recording' : 'Record a note'}
        style={({ pressed }) => [styles.fab, { backgroundColor: recording ? '#E5484D' : t.primary, transform: [{ scale: pressed ? 1.08 : 1 }] }]}>
        {recording ? <View style={styles.stop} /> : <Mic />}
      </Pressable>
    </View>
  );
}

function Mic() {
  return (
    <View style={styles.mic}>
      <View style={styles.micHead} />
      <View style={styles.micArc} />
      <View style={styles.micStem} />
    </View>
  );
}

const styles = StyleSheet.create({
  wrap: { position: 'absolute', left: 0, right: 0, bottom: 24, alignItems: 'center' },
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 20,
    borderWidth: StyleSheet.hairlineWidth,
    marginBottom: 12,
  },
  redDot: { width: 10, height: 10, borderRadius: 5, backgroundColor: '#E5484D', marginRight: 8 },
  time: { fontSize: 16, fontVariant: ['tabular-nums'], marginRight: 14 },
  discard: { fontSize: 16 },
  fab: {
    width: 72,
    height: 72,
    borderRadius: 36,
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 6,
  },
  stop: { width: 22, height: 22, borderRadius: 4, backgroundColor: '#FFFFFF' },
  mic: { alignItems: 'center' },
  micHead: { width: 14, height: 22, borderRadius: 7, backgroundColor: '#FFFFFF' },
  micArc: { width: 24, height: 12, marginTop: -6, borderBottomLeftRadius: 12, borderBottomRightRadius: 12, borderWidth: 2.5, borderTopWidth: 0, borderColor: '#FFFFFF' },
  micStem: { width: 2.5, height: 5, backgroundColor: '#FFFFFF' },
});
