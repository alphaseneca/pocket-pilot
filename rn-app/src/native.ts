// Typed access to the native Engine (android/.../PocketPilotModule.kt).
import { useEffect, useState } from 'react';
import { DeviceEventEmitter, NativeModules } from 'react-native';

export type LinkState = 'off' | 'searching' | 'waiting' | 'connected';
export type Stage = 'transcribing' | 'organizing' | 'syncing' | 'ready' | 'failed';
export type Provider = 'claude' | 'gemini';

export interface Note {
  id: string;
  createdAt: number;
  recordedAt: number | null;
  stickClipId: number | null;
  audioPath: string | null;
  transcript: string;
  title: string;
  category: string;
  priority: 'high' | 'medium' | 'low';
  tags: string[];
  actionItems: string[];
  due: string | null;
  done: boolean;
  stage: Stage;
  error: string | null;
  project: string | null;
  notionUrl: string | null;
}

export interface SpeechModelInfo {
  id: string;
  label: string;
  description: string;
  installed: boolean;
}

export interface AppState {
  link: {
    state: LinkState;
    battery: number | null;
    charging: boolean;
    pendingOnStick: number;
    deviceId: string | null;
    lastError: string | null;
    receivingClipId: number | null;
    receivingProgress: number;
  };
  transcriber: {
    modelId: string;
    ready: boolean;
    busy: boolean;
    downloadProgress: number | null;
    status: string | null;
  };
  models: SpeechModelInfo[];
  apiKey: string;
  geminiKey: string;
  provider: Provider;
  categories: string[];
  notion: {
    token: string;
    db: string;
    connected: boolean;
    busy: boolean;
    status: string | null;
    title: string | null;
    summary: string | null;
    categoryColumn: string | null;
    projectColumn: string | null;
  };
  notes: Note[];
}

interface PocketPilotNative {
  getState(): Promise<string>;
  startLink(): void;
  repair(): void;
  setApiKey(key: string): void;
  setCategories(csv: string): void;
  setGeminiKey(key: string): void;
  setProvider(p: Provider): void;
  connectNotion(token: string, db: string): void;
  disconnectNotion(): void;
  refreshNotion(): void;
  setSpeechModel(id: string): void;
  downloadModel(): void;
  retry(id: string): void;
  deleteNote(id: string): void;
  updateNote(id: string, json: string): void;
  isIgnoringBatteryOptimizations(): Promise<boolean>;
  requestIgnoreBatteryOptimizations(): void;
}

export const PocketPilot: PocketPilotNative = NativeModules.PocketPilot;

export function updateNote(id: string, fields: Partial<Pick<Note, 'done' | 'category' | 'priority'>>) {
  PocketPilot.updateNote(id, JSON.stringify(fields));
}

/** Live app state, pushed from the native side whenever something changes. */
export function useAppState(): AppState | null {
  const [state, setState] = useState<AppState | null>(null);
  useEffect(() => {
    let alive = true;
    PocketPilot.getState().then(s => alive && setState(JSON.parse(s)));
    const sub = DeviceEventEmitter.addListener('PocketPilotState', (s: string) => {
      if (alive) setState(JSON.parse(s));
    });
    return () => {
      alive = false;
      sub.remove();
    };
  }, []);
  return state;
}
