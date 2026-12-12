// Typed access to the native Engine (android/.../PocketPilotModule.kt).
import { useEffect, useState } from 'react';
import { DeviceEventEmitter, NativeModules } from 'react-native';

export type LinkState = 'off' | 'searching' | 'waiting' | 'connected';
export type Stage = 'transcribing' | 'organizing' | 'ready' | 'failed';
export type Provider = 'claude' | 'gemini';
export type OutputLanguage = 'en' | 'ne' | 'same';
export type ItemKind = 'area' | 'goal' | 'project' | 'resource';

export const NOTE_KINDS = ['Idea', 'Action', 'Reference', 'Journal', 'Meeting', 'Question'];
export const TASK_STATUSES = ['Inbox', 'Next action', 'Waiting for', 'Someday/Maybe', 'Done'];
export const ITEM_STATUSES: Record<ItemKind, string[]> = {
  area: ['Active', 'Archived'],
  resource: ['Active', 'Archived'],
  goal: ['Active', 'Achieved', 'Dropped'],
  project: ['Active', 'On hold', 'Done', 'Archived'],
};
export const KIND_LABEL: Record<ItemKind, string> = { area: 'Area', goal: 'Goal', project: 'Project', resource: 'Resource' };

export interface Note {
  id: string;
  createdAt: number;
  recordedAt: number | null;
  stickClipId: number | null;
  audioPath: string | null;
  transcript: string;
  title: string;
  kind: string | null;
  summary: string;
  keyPoints: string[];
  body: string;
  translation: string | null;
  language: 'en' | 'ne' | 'mixed' | null;
  placeId: string | null;
  placedBy: 'ai' | 'you' | null;
  reason: string | null;
  suggestedPlace: string | null;
  suggestedProject: string | null;
  relatedIds: string[];
  archived: boolean;
  stage: Stage;
  error: string | null;
  notionPageId: string | null;
  notionUrl: string | null;
  dirty: boolean;
  promptVersion: number | null;
}

/** An Area, Goal, Project or Resource. */
export interface Item {
  id: string;
  kind: ItemKind;
  name: string;
  status: string;
  areaId: string | null;
  goalId: string | null;
  description: string;
  deadline: string | null;
  notionId: string | null;
  dirty: boolean;
}

export interface Task {
  id: string;
  title: string;
  status: string;
  due: string | null;
  waitingOn: string | null;
  projectId: string | null;
  areaId: string | null;
  noteId: string | null;
  notionId: string | null;
  dirty: boolean;
  createdAt: number;
}

export interface SpeechModelInfo {
  id: string;
  label: string;
  description: string;
  language: string;
  installed: boolean;
}

export interface LogEntry {
  id: string;
  at: number;
  step: string;
  noteId: string | null;
  ok: boolean;
  message: string;
  hasDetail?: boolean;
  detail?: Record<string, unknown>;
}

export interface Comparison {
  old: { title: string; kind: string | null; place: string; reason: string | null; tasks: string[] };
  new: { title: string; kind: string; place: string; reason: string; tasks: string[] };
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
  outputLanguage: OutputLanguage;
  online: boolean;
  phone: { recording: boolean; startedAt: number };
  instructions: { houseRules: string; custom: string; useCustom: boolean; version: number; builtIn: string };
  notion: {
    token: string;
    root: string;
    connected: boolean;
    busy: boolean;
    syncing: boolean;
    status: string | null;
    report: string[];
    lastSync: number | null;
    unsynced: number;
  };
  brain: { items: Item[]; tasks: Task[] };
  notes: Note[];
}

interface PocketPilotNative {
  getState(): Promise<string>;
  startLink(): void;
  repair(): void;
  setApiKey(key: string): void;
  setGeminiKey(key: string): void;
  setProvider(p: Provider): void;
  setOutputLanguage(l: OutputLanguage): void;
  setInstructions(houseRules: string, custom: string, useCustom: boolean): void;
  resetInstructions(): void;
  connectNotion(token: string, root: string): void;
  disconnectNotion(): void;
  startRecording(): void;
  stopRecording(): void;
  discardRecording(): void;
  syncNow(): void;
  setSpeechModel(id: string): void;
  downloadModel(): void;
  retry(id: string): void;
  deleteNote(id: string): void;
  moveNote(id: string, placeId: string | null): void;
  acceptSuggestion(id: string): void;
  createSuggestedProject(id: string): void;
  archiveNote(id: string, archived: boolean): void;
  renameNote(id: string, title: string): void;
  setTaskStatus(id: string, status: string): void;
  saveItem(json: string): Promise<string>;
  getLogs(noteId: string | null): Promise<string>;
  getLogEntry(id: string): Promise<string>;
  rerun(noteId: string): Promise<string>;
  applyRerun(noteId: string): void;
  discardRerun(noteId: string): void;
  exportLog(): Promise<string>;
  isIgnoringBatteryOptimizations(): Promise<boolean>;
  requestIgnoreBatteryOptimizations(): void;
}

export const PocketPilot: PocketPilotNative = NativeModules.PocketPilot;

export function saveItem(item: Partial<Item> & { kind: ItemKind; name: string }): Promise<string> {
  return PocketPilot.saveItem(JSON.stringify(item));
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
