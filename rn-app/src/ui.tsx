// Small shared building blocks.
import React from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { Theme } from './theme';

export function Header({
  t,
  title,
  onBack,
  right,
}: {
  t: Theme;
  title: string;
  onBack?: () => void;
  right?: React.ReactNode;
}) {
  return (
    <View style={[s.header, { borderBottomColor: t.border }]}>
      {onBack && (
        <Pressable onPress={onBack} hitSlop={12} style={s.headerBtn} accessibilityLabel="Back">
          <Text style={[s.headerIcon, { color: t.text }]}>‹</Text>
        </Pressable>
      )}
      <Text style={[s.headerTitle, { color: t.text }]} numberOfLines={1}>
        {title}
      </Text>
      <View style={s.headerRight}>{right}</View>
    </View>
  );
}

export function HeaderAction({ t, label, onPress }: { t: Theme; label: string; onPress: () => void }) {
  return (
    <Pressable onPress={onPress} hitSlop={8} style={s.action}>
      <Text style={[s.actionText, { color: t.primary }]}>{label}</Text>
    </Pressable>
  );
}

export function Chip({
  t,
  label,
  selected,
  onPress,
}: {
  t: Theme;
  label: string;
  selected?: boolean;
  onPress?: () => void;
}) {
  return (
    <Pressable
      onPress={onPress}
      style={[s.chip, { backgroundColor: selected ? t.chipActive : t.chip }]}
      accessibilityState={{ selected: !!selected }}>
      <Text style={[s.chipText, { color: t.text, fontWeight: selected ? '600' : '400' }]}>{label}</Text>
    </Pressable>
  );
}

export function Button({
  t,
  label,
  onPress,
  disabled,
  kind = 'filled',
}: {
  t: Theme;
  label: string;
  onPress: () => void;
  disabled?: boolean;
  kind?: 'filled' | 'text';
}) {
  const filled = kind === 'filled';
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      style={[
        s.button,
        filled && { backgroundColor: t.primary },
        disabled && { opacity: 0.5 },
      ]}>
      <Text style={[s.buttonText, { color: filled ? t.onPrimary : t.primary }]}>{label}</Text>
    </Pressable>
  );
}

export function Progress({ t, value }: { t: Theme; value: number | null }) {
  // value null = indeterminate: show a short static bar segment.
  const pct = value == null ? 30 : Math.round(Math.max(0, Math.min(1, value)) * 100);
  return (
    <View style={[s.track, { backgroundColor: t.chip }]}>
      <View style={[s.bar, { backgroundColor: t.primary, width: `${pct}%` }]} />
    </View>
  );
}

export function SectionTitle({ t, children }: { t: Theme; children: React.ReactNode }) {
  return <Text style={[s.section, { color: t.text }]}>{children}</Text>;
}

const s = StyleSheet.create({
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
    height: 56,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  headerBtn: { marginRight: 12 },
  headerIcon: { fontSize: 32, lineHeight: 34 },
  headerTitle: { fontSize: 20, fontWeight: '600', flex: 1 },
  headerRight: { flexDirection: 'row', alignItems: 'center' },
  action: { marginLeft: 16 },
  actionText: { fontSize: 15, fontWeight: '600' },
  chip: { paddingHorizontal: 14, paddingVertical: 7, borderRadius: 16, marginRight: 6 },
  chipText: { fontSize: 14 },
  button: {
    paddingHorizontal: 18,
    paddingVertical: 10,
    borderRadius: 20,
    alignItems: 'center',
    alignSelf: 'flex-start',
  },
  buttonText: { fontSize: 15, fontWeight: '600' },
  track: { height: 4, borderRadius: 2, overflow: 'hidden', marginTop: 8 },
  bar: { height: 4, borderRadius: 2 },
  section: { fontSize: 16, fontWeight: '600', marginTop: 24, marginBottom: 6 },
});
