/**
 * Pocket Pilot: hold the stick's button, talk, and the note shows up here,
 * transcribed on this phone and filed into a PARA second brain by Claude or
 * Gemini (mirrored to Notion when connected).
 *
 * The UI is React Native; Bluetooth, transcription and sorting run in the
 * native Engine (android/app/src/main/java/.../core) so they keep working in
 * the background.
 */
import React, { useCallback, useEffect, useState } from 'react';
import {
  ActivityIndicator,
  Alert,
  BackHandler,
  PermissionsAndroid,
  Platform,
  StatusBar,
  StyleSheet,
  View,
  useColorScheme,
} from 'react-native';
import { SafeAreaProvider, useSafeAreaInsets } from 'react-native-safe-area-context';
import { BrainScreen } from './src/BrainScreen';
import { HomeScreen } from './src/HomeScreen';
import { LogScreen } from './src/LogScreen';
import { PocketPilot, useAppState } from './src/native';
import { NoteScreen } from './src/NoteScreen';
import { ReviewScreen } from './src/ReviewScreen';
import { SettingsScreen } from './src/SettingsScreen';
import { useTheme } from './src/theme';

type Route =
  | { name: 'home' }
  | { name: 'note'; id: string }
  | { name: 'settings' }
  | { name: 'brain' }
  | { name: 'review' }
  | { name: 'log'; noteId: string | null };

async function askPermissions() {
  if (Platform.OS !== 'android') return;
  const P = PermissionsAndroid.PERMISSIONS;
  const wanted = [P.BLUETOOTH_SCAN, P.BLUETOOTH_CONNECT, P.POST_NOTIFICATIONS].filter(Boolean);
  const res = await PermissionsAndroid.requestMultiple(wanted);
  const ok = (p: string) => res[p as keyof typeof res] === PermissionsAndroid.RESULTS.GRANTED;
  if (ok(P.BLUETOOTH_SCAN) && ok(P.BLUETOOTH_CONNECT)) {
    PocketPilot.startLink();
  }
  if (!(await PocketPilot.isIgnoringBatteryOptimizations())) {
    Alert.alert(
      'Stay connected in the background',
      'To receive notes from the stick when this app is closed, allow it to run in the background. ' +
        'It uses very little battery: the phone just listens for the stick.',
      [
        { text: 'Not now', style: 'cancel' },
        { text: 'Allow', onPress: () => PocketPilot.requestIgnoreBatteryOptimizations() },
      ],
    );
  }
}

function Main() {
  const t = useTheme();
  const insets = useSafeAreaInsets();
  const s = useAppState();
  // A small back stack, so Back returns to where you came from (e.g. note -> log -> note).
  const [stack, setStack] = useState<Route[]>([{ name: 'home' }]);
  const [filterKey, setFilterKey] = useState('all');
  const route = stack[stack.length - 1];
  const go = useCallback((r: Route) => setStack(st => [...st, r]), []);
  const back = useCallback(() => setStack(st => (st.length > 1 ? st.slice(0, -1) : st)), []);

  useEffect(() => {
    askPermissions();
  }, []);

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      if (stack.length > 1) {
        back();
        return true;
      }
      return false;
    });
    return () => sub.remove();
  }, [stack, back]);

  const openNote = (id: string) => go({ name: 'note', id });
  const home = (
    <HomeScreen
      t={t}
      s={s!}
      filterKey={filterKey}
      setFilterKey={setFilterKey}
      onOpen={openNote}
      onSettings={() => go({ name: 'settings' })}
      onBrain={() => go({ name: 'brain' })}
      onReview={() => go({ name: 'review' })}
      onLog={() => go({ name: 'log', noteId: null })}
    />
  );

  let body: React.ReactNode;
  if (!s) {
    body = <ActivityIndicator style={styles.flex} color={t.primary} />;
  } else if (route.name === 'settings') {
    body = <SettingsScreen t={t} s={s} onBack={back} />;
  } else if (route.name === 'brain') {
    body = (
      <BrainScreen
        t={t}
        s={s}
        onBack={back}
        onOpenPlace={id => {
          setFilterKey(`place:${id}`);
          setStack([{ name: 'home' }]);
        }}
      />
    );
  } else if (route.name === 'review') {
    body = <ReviewScreen t={t} s={s} onBack={back} onOpen={openNote} />;
  } else if (route.name === 'log') {
    body = <LogScreen t={t} s={s} noteId={route.noteId} onBack={back} onOpenNote={openNote} />;
  } else if (route.name === 'note') {
    const note = s.notes.find(n => n.id === route.id);
    body = note ? (
      <NoteScreen
        key={note.id}
        t={t}
        s={s}
        note={note}
        onBack={back}
        onOpenNote={openNote}
        onLog={id => go({ name: 'log', noteId: id })}
      />
    ) : (
      home
    );
  } else {
    body = home;
  }

  return (
    <View style={[styles.flex, { backgroundColor: t.bg, paddingTop: insets.top, paddingBottom: insets.bottom }]}>
      {body}
    </View>
  );
}

export default function App() {
  const dark = useColorScheme() === 'dark';
  return (
    <SafeAreaProvider>
      <StatusBar barStyle={dark ? 'light-content' : 'dark-content'} />
      <Main />
    </SafeAreaProvider>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
});
