import { describe, expect, it } from 'vitest';
import type { NavLink } from '../../../types/navigation';
import { mobileNavSections } from '../mobile-nav-sections';

const link = (id: string): NavLink => ({ id, label: id, href: `/${id}` });
const none = new Set<string>();

describe('mobileNavSections', () => {
  it('names a group by its title, else by its menu, and merges two of one name', () => {
    const { sections } = mobileNavSections(
      [
        {
          id: 'tools',
          label: 'Tools',
          columns: [
            { id: 'a', links: [link('rss')] },
            { id: 'b', title: 'For your AI', links: [link('mcp')] },
          ],
          sideLinks: [link('status')],
        },
      ],
      none,
    );
    expect(sections.map(({ title, links }) => [title, links.map(l => l.id)])).toEqual([
      ['Tools', ['rss', 'status']],
      ['For your AI', ['mcp']],
    ]);
  });

  it('leaves out a skipped link, and a group left with nothing', () => {
    const menus = [
      { id: 'read', label: 'Read', columns: [{ id: 'read', links: [link('latest'), link('api')] }] },
      { id: 'tools', label: 'Tools', columns: [{ id: 'tools', links: [link('api')] }] },
      { id: 'api', label: 'API', href: '/api' },
    ];
    const { plain, sections } = mobileNavSections(menus, new Set(['/api']));
    expect(plain).toEqual([]);
    expect(sections.map(({ title, links }) => [title, links.map(l => l.id)])).toEqual([['Read', ['latest']]]);
  });

  it('puts the social row under the last group of its menu only', () => {
    const { sections } = mobileNavSections(
      [
        {
          id: 'community',
          label: 'Community',
          showSocial: true,
          columns: [
            { id: 'a', title: 'A', links: [link('one')] },
            { id: 'b', title: 'B', links: [link('two')] },
          ],
        },
      ],
      none,
    );
    expect(sections.map(section => section.showSocial)).toEqual([false, true]);
  });
});
