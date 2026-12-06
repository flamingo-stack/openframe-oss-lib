/**
 * Opening another document holds the page on screen (its heading and its body) until the next one is read, then both
 * change in one frame. The heading used to drop to its loading form on every click and come back: a flash at the top
 * of the page each time a document was opened from the tree.
 */
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { DocContent } from '../../../types/doc-source';
import { DocViewer } from '../doc-viewer';

const TREE = [
  { id: 'alpha', name: 'alpha', path: 'alpha.md', type: 'file' },
  { id: 'beta', name: 'beta', path: 'beta.md', type: 'file' },
];

const DOCS: Record<string, { content: string; sections: DocContent['sections'] }> = {
  'alpha.md': {
    content: '# Alpha title\n\nAlpha body',
    sections: [{ id: 'alpha-title', title: 'Alpha title', level: 1 }],
  },
  'beta.md': { content: '# Beta title\n\nBeta body', sections: [{ id: 'beta-title', title: 'Beta title', level: 1 }] },
};

const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });

/** Content reads that wait for the test: each path's answer is released by hand. */
let pending: Record<string, () => void> = {};

beforeEach(() => {
  pending = {};
  vi.stubGlobal(
    'fetch',
    vi.fn((input: RequestInfo | URL) => {
      const url = new URL(String(input), 'http://localhost');
      if (url.pathname === '/structure') return Promise.resolve(json(TREE));
      const path = url.searchParams.get('path') ?? '';
      return new Promise<Response>(resolve => {
        pending[path] = () => resolve(json({ ...DOCS[path], path }));
      });
    }),
  );
});

afterEach(() => {
  vi.unstubAllGlobals();
});

const renderBody = (content: DocContent) => <div data-testid="body">{content.content}</div>;

const heading = () => screen.queryByRole('heading', { level: 1 });

async function release(path: string) {
  await waitFor(() => expect(pending[path]).toBeDefined());
  await act(async () => {
    pending[path]();
  });
}

describe('DocViewer: opening another document', () => {
  it('keeps the page on screen until the next document is read, then swaps heading and body together', async () => {
    render(
      <DocViewer
        sourceId="openframe-docs"
        chatSource="test"
        title="Knowledge Base"
        baseRoute="/kb"
        docPath="alpha.md"
        structureEndpoint="/structure"
        contentEndpoint="/content"
        renderContent={renderBody}
        backButton={false}
        shell={false}
      />,
    );

    await release('alpha.md');
    await waitFor(() => expect(heading()?.textContent).toBe('Alpha title'));

    // The sidebar's entry (the phone's dropdown draws the tree too).
    const entries = screen.getAllByText('beta');
    fireEvent.click(entries[entries.length - 1]);
    await waitFor(() => expect(pending['beta.md']).toBeDefined());

    // Beta is being read: Alpha's page stays whole, nothing drops to a loading form.
    expect(heading()?.textContent).toBe('Alpha title');
    expect(screen.getByTestId('body').textContent).toContain('Alpha body');
    expect(screen.getByRole('article').getAttribute('aria-busy')).toBe('true');

    await act(async () => {
      pending['beta.md']();
    });

    await waitFor(() => expect(heading()?.textContent).toBe('Beta title'));
    expect(screen.getByTestId('body').textContent).toContain('Beta body');
    expect(screen.getByRole('article').getAttribute('aria-busy')).toBe('false');
  });

  it('draws the heading in its loading form while the first document is read', async () => {
    render(
      <DocViewer
        sourceId="openframe-docs"
        chatSource="test"
        title="Knowledge Base"
        baseRoute="/kb"
        docPath="alpha.md"
        structureEndpoint="/structure"
        contentEndpoint="/content"
        renderContent={renderBody}
        backButton={false}
        shell={false}
      />,
    );

    await waitFor(() => expect(pending['alpha.md']).toBeDefined());
    expect(heading()?.textContent ?? '').not.toContain('Alpha title');
    // The renderer's own loading form: an empty document of its type.
    expect(screen.getByTestId('body').textContent).toBe('');

    await release('alpha.md');
    await waitFor(() => expect(heading()?.textContent).toBe('Alpha title'));
  });
});
