/**
 * Pocket Pilot: hold the stick's button, talk, and the note shows up here,
 * transcribed on this phone and (optionally) sorted by Claude.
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
import { HomeScreen } from './src/HomeScreen';
import { PocketPilot, useAppState } from './src/native';
import { NoteScreen } from './src/NoteScreen';
import { SettingsScreen } from './src/SettingsScreen';
import { useTheme } from './src/theme';

type Route = { name: 'home' } | { name: 'note'; id: string } | { name: 'settings' };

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
  const [route, setRoute] = useState<Route>({ name: 'home' });
  const goHome = useCallback(() => setRoute({ name: 'home' }), []);

  useEffect(() => {
    askPermissions();
  }, []);

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      if (route.name !== 'home') {
        goHome();
        return true;
      }
      return false;
    });
    return () => sub.remove();
  }, [route, goHome]);

  let body: React.ReactNode;
  if (!s) {
    body = <ActivityIndicator style={styles.flex} color={t.primary} />;
  } else if (route.name === 'settings') {
    body = <SettingsScreen t={t} s={s} onBack={goHome} />;
  } else if (route.name === 'note') {
    const note = s.notes.find(n => n.id === route.id);
    body = note ? (
      <NoteScreen t={t} s={s} note={note} onBack={goHome} />
    ) : (
      <HomeScreen t={t} s={s} onOpen={id => setRoute({ name: 'note', id })} onSettings={() => setRoute({ name: 'settings' })} />
    );
  } else {
    body = (
      <HomeScreen t={t} s={s} onOpen={id => setRoute({ name: 'note', id })} onSettings={() => setRoute({ name: 'settings' })} />
    );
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
