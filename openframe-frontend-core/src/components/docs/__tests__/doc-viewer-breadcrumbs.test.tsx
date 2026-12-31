/** Where a document sits: the host's levels, the docs' landing, its folders; the landing itself has only the host's. */
import { render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { DocContent } from '../../../types/doc-source';
import { DocViewer } from '../doc-viewer';

const TREE = [
  { id: 'readme', name: 'Welcome', path: 'README.md', type: 'file' },
  {
    id: 'cli',
    name: 'cli',
    path: 'cli',
    type: 'folder',
    children: [{ id: 'cli/start', name: 'start', path: 'cli/start.md', type: 'file' }],
  },
];
const HOME = [{ label: 'Home', href: '/' }];

beforeEach(() => {
  vi.stubGlobal(
    'fetch',
    vi.fn((input: RequestInfo | URL) => {
      const url = new URL(String(input), 'http://localhost');
      const path = url.searchParams.get('path') || 'README.md';
      const title = path === 'README.md' ? 'Welcome' : 'Quick start';
      const sections = [{ id: 'title', title, level: 1 }];
      const data = url.pathname === '/structure' ? TREE : { path, content: `# ${title}\n\nBody`, sections };
      return Promise.resolve(new Response(JSON.stringify({ success: true, data }), { status: 200 }));
    }),
  );
});
afterEach(() => {
  vi.unstubAllGlobals();
});

async function trailOf(docPath: string, title: string, breadcrumbs = HOME) {
  render(
    <DocViewer
      sourceId="openframe-docs"
      chatSource="test"
      title="Knowledge Base"
      baseRoute="/kb"
      docPath={docPath}
      breadcrumbs={breadcrumbs}
      structureEndpoint="/structure"
      contentEndpoint="/content"
      renderContent={(content: DocContent) => <div>{content.content}</div>}
      shell={false}
    />,
  );
  await waitFor(() => expect(screen.getByRole('heading', { level: 1 }).textContent).toBe(title));
  const trail = screen.queryByRole('navigation', { name: 'breadcrumb' });
  return (
    trail &&
    within(trail)
      .getAllByRole('link')
      .map(link => [link.textContent, link.getAttribute('href')])
  );
}

describe('DocViewer: its breadcrumbs', () => {
  it('a document is under the landing and its folders', async () => {
    expect(await trailOf('cli/start.md', 'Quick start')).toEqual([
      ['Home', '/'],
      ['Knowledge Base', '/kb'],
      ['Cli', '/kb/cli'],
      ['Quick start', null],
    ]);
  });

  it('the landing is under the host alone, not under itself for the document it shows', async () => {
    expect(await trailOf('', 'Knowledge Base', [{ label: 'Help Center', href: '/help-center' }])).toEqual([
      ['Help Center', '/help-center'],
      ['Knowledge Base', null],
    ]);
  });

  it('a landing right under the home page draws no trail', async () => {
    expect(await trailOf('', 'Knowledge Base')).toBeNull();
  });
});
