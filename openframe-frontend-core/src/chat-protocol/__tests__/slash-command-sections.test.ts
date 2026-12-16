import { describe, expect, it } from 'vitest';
import { arrangeSlashCommands, inSectionOrder } from '../slash-command-sections';

describe('inSectionOrder', () => {
  it('lists playbooks, then actions, then look-ups, then the knowledge base, then general, keeping each section in its order', () => {
    const rows = [
      { id: 'blogs', section: 'knowledge' as const },
      { id: 'what-can-you-do', section: 'general' as const },
      { id: 'devices', section: 'playbooks' as const },
      { id: 'cli', section: 'knowledge' as const },
      { id: 'open-ticket', section: 'actions' as const },
      { id: 'my-tickets', section: 'lookups' as const },
      { id: 'tickets', section: 'playbooks' as const },
      { id: 'old' },
    ];
    expect(inSectionOrder(rows).map(r => r.id)).toEqual([
      'devices',
      'tickets',
      'open-ticket',
      'my-tickets',
      'blogs',
      'cli',
      'what-can-you-do',
      'old',
    ]);
  });
});

describe('arrangeSlashCommands', () => {
  const rows = [
    { id: 'opensec', section: 'actions' as const },
    { id: 'faqs', section: 'knowledge' as const },
    { id: 'blogs', section: 'knowledge' as const },
    { id: 'devices', section: 'playbooks' as const },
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

  it('draws sections only when nothing typed names a command', () => {
    expect(arrangeSlashCommands(rows, '').map(r => r.heading)).toEqual([
      'Playbooks',
      'Actions',
      'Knowledge base',
      null,
    ]);
    expect(arrangeSlashCommands(rows, 'zzz')[0].heading).toBe('Playbooks');
  });
});
