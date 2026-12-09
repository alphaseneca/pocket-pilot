import { ago, buildFilters, countLabel, filterNotes, when } from '../src/filters';
import type { Note } from '../src/native';

function note(p: Partial<Note>): Note {
  return {
    id: Math.random().toString(),
    createdAt: 1000,
    recordedAt: null,
    stickClipId: null,
    audioPath: null,
    transcript: '',
    title: 't',
    category: 'Inbox',
    priority: 'medium',
    tags: [],
    actionItems: [],
    due: null,
    done: false,
    stage: 'ready',
    error: null,
    project: null,
    notionUrl: null,
    ...p,
  };
}

describe('buildFilters', () => {
  it('uses the database categories, then any category a note already has', () => {
    const f = buildFilters(['Idea', 'Bug'], [note({ category: 'Bug' }), note({ category: 'Errand' })]);
    expect(f.main.map(x => x.label)).toEqual(['Open', 'Idea', 'Bug', 'Errand', 'Done', 'All']);
  });

  it('only lists projects that notes are filed under, sorted', () => {
    const f = buildFilters([], [note({ project: 'Website' }), note({ project: 'Garden' }), note({ project: 'Website' }), note({})]);
    expect(f.projects.map(x => x.label)).toEqual(['Garden', 'Website']);
  });
});

describe('filterNotes', () => {
  const notes = [
    note({ id: 'a', category: 'Bug', project: 'Website', priority: 'low', createdAt: 5 }),
    note({ id: 'b', category: 'Bug', project: 'Website', priority: 'high', createdAt: 1 }),
    note({ id: 'c', category: 'Idea', project: 'Garden', createdAt: 9 }),
    note({ id: 'd', category: 'Bug', project: 'Website', done: true }),
  ];
  const { main, projects } = buildFilters(['Bug', 'Idea'], notes);
  const byKey = (k: string) => [...main, ...projects].find(f => f.key === k)!;

  it('open notes are sorted by priority, then newest', () => {
    expect(filterNotes(byKey('open'), notes).map(n => n.id)).toEqual(['b', 'c', 'a']);
  });

  it('separates by category and by project, hiding done notes', () => {
    expect(filterNotes(byKey('cat:Bug'), notes).map(n => n.id)).toEqual(['b', 'a']);
    expect(filterNotes(byKey('proj:Garden'), notes).map(n => n.id)).toEqual(['c']);
    expect(filterNotes(byKey('done'), notes).map(n => n.id)).toEqual(['d']);
    expect(filterNotes(byKey('all'), notes)).toHaveLength(4);
  });

  it('counts open notes per chip', () => {
    expect(countLabel(byKey('proj:Website'), notes)).toBe('  2');
    expect(countLabel(byKey('all'), notes)).toBe('');
  });
});

describe('time helpers', () => {
  it('prefers the time spoken on the stick', () => {
    expect(when(note({ createdAt: 10, recordedAt: 3 }))).toBe(3);
    expect(when(note({ createdAt: 10 }))).toBe(10);
  });

  it('formats relative times', () => {
    const now = 10 * 86400000;
    expect(ago(now - 10000, now)).toBe('just now');
    expect(ago(now - 5 * 60000, now)).toBe('5 min ago');
    expect(ago(now - 3 * 3600000, now)).toBe('3 h ago');
    expect(ago(now - 2 * 86400000, now)).toBe('2 d ago');
  });
});
