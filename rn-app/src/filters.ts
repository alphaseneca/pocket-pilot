// Pure helpers for the note list (kept apart from the UI so they can be unit tested).
import type { Note } from './native';

const RANK: Record<string, number> = { high: 0, medium: 1, low: 2 };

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

/** A filter chip: a fixed view, a category (from Notion or the app) or a project. */
export interface Filter {
  key: string;
  label: string;
  kind: 'open' | 'done' | 'all' | 'category' | 'project';
  value?: string;
}

/**
 * Category chips come from the database's own options (then any category a note
 * already has); project chips only for projects that notes are actually filed under.
 */
export function buildFilters(categories: string[], notes: Note[]): { main: Filter[]; projects: Filter[] } {
  const cats = Array.from(new Set([...categories, ...notes.map(n => n.category)])).filter(Boolean);
  const projects = Array.from(new Set(notes.map(n => n.project).filter((p): p is string => !!p))).sort();
  return {
    main: [
      { key: 'open', label: 'Open', kind: 'open' },
      ...cats.map(c => ({ key: `cat:${c}`, label: c, kind: 'category' as const, value: c })),
      { key: 'done', label: 'Done', kind: 'done' },
      { key: 'all', label: 'All', kind: 'all' },
    ],
    projects: projects.map(p => ({ key: `proj:${p}`, label: p, kind: 'project' as const, value: p })),
  };
}

export function matches(f: Filter, n: Note): boolean {
  switch (f.kind) {
    case 'open':
      return !n.done;
    case 'done':
      return n.done;
    case 'all':
      return true;
    case 'category':
      return n.category === f.value && !n.done;
    case 'project':
      return n.project === f.value && !n.done;
  }
}

/** Notes for a filter: open views are sorted by priority, then newest first. */
export function filterNotes(f: Filter, notes: Note[]): Note[] {
  const list = notes.filter(n => matches(f, n));
  if (f.kind !== 'all' && f.kind !== 'done') {
    list.sort((a, b) => {
      const p = (RANK[a.priority] ?? 1) - (RANK[b.priority] ?? 1);
      return p !== 0 ? p : when(b) - when(a);
    });
  }
  return list;
}

export function countLabel(f: Filter, notes: Note[]): string {
  if (f.kind === 'all' || f.kind === 'done') return '';
  const n = notes.filter(x => matches(f, x)).length;
  return n === 0 ? '' : `  ${n}`;
}
