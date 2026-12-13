import { ago, boldRuns, buildFilters, countLabel, filterNotes, inboxForReview, placeLabel, when } from '../src/filters';
import type { Item, Note } from '../src/native';

function note(p: Partial<Note>): Note {
  return {
    id: Math.random().toString(),
    createdAt: 1000,
    recordedAt: null,
    stickClipId: null,
    audioPath: null,
    transcript: '',
    title: 't',
    kind: 'Idea',
    summary: '',
    keyPoints: [],
    body: '',
    translation: null,
    language: 'en',
    placeId: null,
    placedBy: null,
    reason: null,
    suggestedPlace: null,
    suggestedProject: null,
    relatedIds: [],
    archived: false,
    stage: 'ready',
    error: null,
    notionPageId: null,
    notionUrl: null,
    dirty: false,
    promptVersion: null,
    ...p,
  };
}

function item(id: string, kind: Item['kind'], name: string): Item {
  return { id, kind, name, status: 'Active', areaId: null, goalId: null, description: '', deadline: null, notionId: null, dirty: false };
}

const items = [item('p1', 'project', 'Website'), item('a1', 'area', 'Health'), item('r1', 'resource', 'Recipes'), item('p2', 'project', 'Unused')];

describe('buildFilters', () => {
  it('lists Inbox, All, then places with notes in PARA order, then Archived', () => {
    const f = buildFilters(items, [note({ placeId: 'r1' }), note({ placeId: 'a1' }), note({ placeId: 'p1' }), note({ placeId: 'p2', archived: true })]);
    expect(f.map(x => x.label)).toEqual(['Inbox', 'All', 'Website', 'Health', 'Recipes', 'Archived']);
  });
});

describe('filterNotes', () => {
  const inbox = note({ id: 'i', createdAt: 1 });
  const filed = note({ id: 'f', placeId: 'p1', createdAt: 3 });
  const old = note({ id: 'o', placeId: 'p1', archived: true, createdAt: 2 });
  const notes = [inbox, filed, old];
  const f = buildFilters(items, notes);
  it('keeps the archive apart', () => {
    expect(filterNotes(f[1], notes).map(n => n.id)).toEqual(['f', 'i']);
    expect(filterNotes(f.find(x => x.kind === 'archived')!, notes).map(n => n.id)).toEqual(['o']);
    expect(filterNotes(f.find(x => x.value === 'p1')!, notes).map(n => n.id)).toEqual(['f']);
  });
  it('counts the inbox', () => {
    expect(countLabel(f[0], notes)).toBe('  1');
    expect(countLabel(f[1], notes)).toBe('');
  });
});

describe('inboxForReview', () => {
  it('only shows sorted notes waiting for a place', () => {
    const list = inboxForReview([
      note({ id: 'a' }),
      note({ id: 'b', stage: 'organizing' }),
      note({ id: 'c', placeId: 'p1' }),
      note({ id: 'd', archived: true }),
    ]);
    expect(list.map(n => n.id)).toEqual(['a']);
  });
});

describe('placeLabel', () => {
  it('names the place or says Inbox', () => {
    expect(placeLabel(note({ placeId: 'p1' }), items)).toBe('Project: Website');
    expect(placeLabel(note({ placeId: 'gone' }), items)).toBe('Inbox');
  });
});

describe('boldRuns', () => {
  it('splits **bold** text', () => {
    expect(boldRuns('a **b** c')).toEqual([
      { text: 'a ', bold: false },
      { text: 'b', bold: true },
      { text: ' c', bold: false },
    ]);
    expect(boldRuns('a **b')).toEqual([
      { text: 'a ', bold: false },
      { text: '**b', bold: false },
    ]);
  });
});

describe('time helpers', () => {
  it('prefers the recording time', () => {
    expect(when(note({ recordedAt: 5, createdAt: 9 }))).toBe(5);
  });
  it('formats ages', () => {
    const now = 1_000_000_000;
    expect(ago(now - 10_000, now)).toBe('just now');
    expect(ago(now - 5 * 60_000, now)).toBe('5 min ago');
    expect(ago(now - 3 * 3600_000, now)).toBe('3 h ago');
    expect(ago(now - 2 * 86400_000, now)).toBe('2 d ago');
  });
});
