// Pure helpers for the note list and the second brain (kept apart from the UI so they can be unit tested).
import type { Item, ItemKind, Note } from './native';

export function when(n: Note) {
  return n.recordedAt ?? n.createdAt;
}

export function ago(ms: number, now = Date.now()) {
  const d = now - ms;
  const min = Math.floor(d / 60000);
  if (min < 1) return 'just now';
  if (min < 60) return `${min} min ago`;
  const h = Math.floor(min / 60);
  if (h < 24) return `${h} h ago`;
  const days = Math.floor(h / 24);
  if (days < 7) return `${days} d ago`;
  const t = new Date(ms);
  return `${t.getDate()}/${t.getMonth() + 1}/${t.getFullYear()}`;
}

export const PLACE_KINDS: ItemKind[] = ['project', 'area', 'resource'];

/** A filter chip: Inbox, everything, one Project/Area/Resource, or the archive. */
export interface Filter {
  key: string;
  label: string;
  kind: 'inbox' | 'all' | 'place' | 'archived';
  value?: string;
}

/** "Project: Website" for a note's place, or "Inbox". */
export function placeLabel(n: Note, items: Item[]): string {
  const it = items.find(x => x.id === n.placeId);
  if (!it) return 'Inbox';
  return `${it.kind[0].toUpperCase()}${it.kind.slice(1)}: ${it.name}`;
}

/**
 * Inbox and All first, then one chip per active Project, Area and Resource that
 * has notes (PARA order), then the archive.
 */
export function buildFilters(items: Item[], notes: Note[]): Filter[] {
  const used = new Set(notes.filter(n => !n.archived).map(n => n.placeId));
  const places = PLACE_KINDS.flatMap(k =>
    items
      .filter(i => i.kind === k && used.has(i.id))
      .sort((a, b) => a.name.localeCompare(b.name))
      .map(i => ({ key: `place:${i.id}`, label: i.name, kind: 'place' as const, value: i.id })),
  );
  return [
    { key: 'inbox', label: 'Inbox', kind: 'inbox' },
    { key: 'all', label: 'All', kind: 'all' },
    ...places,
    { key: 'archived', label: 'Archived', kind: 'archived' },
  ];
}

export function matches(f: Filter, n: Note): boolean {
  switch (f.kind) {
    case 'inbox':
      return n.placeId == null && !n.archived;
    case 'all':
      return !n.archived;
    case 'place':
      return n.placeId === f.value && !n.archived;
    case 'archived':
      return n.archived;
  }
}

/** Notes for a filter, newest first. */
export function filterNotes(f: Filter, notes: Note[]): Note[] {
  return notes.filter(n => matches(f, n)).sort((a, b) => when(b) - when(a));
}

export function countLabel(f: Filter, notes: Note[]): string {
  if (f.kind === 'all' || f.kind === 'archived') return '';
  const n = notes.filter(x => matches(f, x)).length;
  return n === 0 ? '' : `  ${n}`;
}

/** Notes waiting for a decision in the Inbox (sorted notes only, not ones still being processed). */
export function inboxForReview(notes: Note[]): Note[] {
  return notes.filter(n => n.placeId == null && !n.archived && n.stage === 'ready').sort((a, b) => when(b) - when(a));
}

/** Text split into plain and **bold** runs. */
export function boldRuns(s: string): { text: string; bold: boolean }[] {
  const parts = s.split('**');
  return parts
    .map((text, i) => {
      const bold = i % 2 === 1 && i < parts.length - 1;
      return { text: i % 2 === 1 && !bold ? `**${text}` : text, bold };
    })
    .filter(r => r.text.length > 0);
}
