import React, { useEffect, useRef, useState } from 'react';
import { PermissionsAndroid, Pressable, StyleSheet, Text, View } from 'react-native';
import { AppState, PocketPilot } from './native';
import { Theme } from './theme';

async function micAllowed() {
  const p = PermissionsAndroid.PERMISSIONS.RECORD_AUDIO;
  if (await PermissionsAndroid.check(p)) return true;
  return (await PermissionsAndroid.request(p)) === PermissionsAndroid.RESULTS.GRANTED;
}

function clock(ms: number) {
  const s = Math.max(0, Math.floor(ms / 1000));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

/** Hold to talk, let go to save. */
export function RecordButton({ t, s }: { t: Theme; s: AppState }) {
  const recording = s.phone.recording;
  const [now, setNow] = useState(Date.now());
  const holding = useRef(false);

  useEffect(() => {
    if (!recording) return;
    setNow(Date.now());
    const id = setInterval(() => setNow(Date.now()), 250);
    return () => clearInterval(id);
  }, [recording]);

  const onPressIn = async () => {
    holding.current = true;
    // The first time, Android asks for the mic; hold again after allowing it.
    if (!(await micAllowed()) || !holding.current) return;
    PocketPilot.startRecording();
  };

  const onPressOut = () => {
    holding.current = false;
    PocketPilot.stopRecording();
  };

  return (
    <View style={[styles.dock, { backgroundColor: t.bg, borderTopColor: t.border }]}>
      <Pressable
        onPressIn={onPressIn}
        onPressOut={onPressOut}
        delayLongPress={60_000}
        hitSlop={16}
        accessibilityRole="button"
        accessibilityLabel="Hold to record a note"
        style={({ pressed }) => [
          styles.fab,
          { backgroundColor: recording ? '#E5484D' : t.primary, transform: [{ scale: pressed ? 0.92 : 1 }], elevation: pressed ? 1 : 4 },
        ]}>
        <Mic />
      </Pressable>
      <View style={styles.label}>
        {recording && <View style={styles.redDot} />}
        <Text style={[styles.labelText, { color: recording ? t.text : t.sub }]}>
          {recording ? clock(now - s.phone.startedAt) : 'Hold to talk'}
        </Text>
      </View>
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
  dock: {
    alignItems: 'center',
    paddingTop: 12,
    paddingBottom: 10,
    borderTopWidth: StyleSheet.hairlineWidth,
  },
  label: { flexDirection: 'row', alignItems: 'center', marginTop: 6, height: 20 },
  labelText: { fontSize: 13, fontVariant: ['tabular-nums'] },
  redDot: { width: 8, height: 8, borderRadius: 4, backgroundColor: '#E5484D', marginRight: 6 },
  fab: {
    width: 64,
    height: 64,
    borderRadius: 32,
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 4,
  },
  mic: { alignItems: 'center' },
  micHead: { width: 14, height: 22, borderRadius: 7, backgroundColor: '#FFFFFF' },
  micArc: { width: 24, height: 12, marginTop: -6, borderBottomLeftRadius: 12, borderBottomRightRadius: 12, borderWidth: 2.5, borderTopWidth: 0, borderColor: '#FFFFFF' },
  micStem: { width: 2.5, height: 5, backgroundColor: '#FFFFFF' },
});
