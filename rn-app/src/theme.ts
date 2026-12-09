import { useColorScheme } from 'react-native';

const light = {
  bg: '#F7F8FC',
  card: '#FFFFFF',
  text: '#1A1C22',
  sub: '#5D6270',
  border: '#E1E4EC',
  primary: '#3D7BFF',
  onPrimary: '#FFFFFF',
  chip: '#ECEFF7',
  chipActive: '#D6E2FF',
  error: '#C8372D',
};

const dark: typeof light = {
  bg: '#111318',
  card: '#1C1F26',
  text: '#E6E8EF',
  sub: '#A0A6B4',
  border: '#2E323C',
  primary: '#8FB0FF',
  onPrimary: '#0B1A3D',
  chip: '#262A33',
  chipActive: '#2F4478',
  error: '#FF8A80',
};

export type Theme = typeof light;

export function useTheme(): Theme {
  return useColorScheme() === 'dark' ? dark : light;
}
