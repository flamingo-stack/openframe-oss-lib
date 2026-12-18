import { describe, expect, it } from 'vitest';
import { arrangeSlashCommands } from '../slash-command-sections';

const PLAYBOOKS = { key: 'playbooks', label: 'Playbooks' };
const ACTIONS = { key: 'actions', label: 'Actions' };
const KNOWLEDGE = { key: 'knowledge', label: 'Knowledge base' };

describe('arrangeSlashCommands', () => {
  // In the server's section order: the menu keeps it.
  const rows = [
    { id: 'devices', section: PLAYBOOKS },
    { id: 'opensec', section: ACTIONS },
    { id: 'faqs', section: KNOWLEDGE },
    { id: 'blogs', section: KNOWLEDGE },
  ];

  it('puts the command whose name is typed first, under Best match', () => {
    const arranged = arrangeSlashCommands(rows, 'faq');
    expect(arranged.map(r => [r.command.id, r.heading])).toEqual([
      ['faqs', 'Best match'],
      ['devices', 'Playbooks'],
      ['opensec', 'Actions'],
      ['blogs', 'Knowledge base'],
    ]);
  });

  it('draws the heading the server names where its section starts', () => {
    expect(arrangeSlashCommands(rows, '').map(r => r.heading)).toEqual([
      'Playbooks',
      'Actions',
      'Knowledge base',
      null,
    ]);
    expect(arrangeSlashCommands(rows, 'zzz')[0].heading).toBe('Playbooks');
  });

  it('lists a row of no section under no heading, and the best match alone under its own', () => {
    const plain = [{ id: 'disk' }, { id: 'dist' }, { id: 'devices', section: PLAYBOOKS }, { id: 'diff' }];
    expect(arrangeSlashCommands(plain, 'di').map(r => [r.command.id, r.heading, r.under])).toEqual([
      ['disk', 'Best match', 0],
      ['dist', null, null],
      ['devices', 'Playbooks', 2],
      ['diff', null, null],
    ]);
    expect(arrangeSlashCommands(rows, '').map(r => r.under)).toEqual([0, 1, 2, 2]);
  });

  it('draws any section the server names, by its own heading', () => {
    const custom = [{ id: 'a', section: { key: 'mine', label: 'My shortcuts' } }, { id: 'b' }];
    expect(arrangeSlashCommands(custom, '').map(r => r.heading)).toEqual(['My shortcuts', null]);
  });
});
