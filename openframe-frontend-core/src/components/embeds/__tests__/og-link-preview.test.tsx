import { render, screen, waitFor } from '@testing-library/react';
import { renderToString } from 'react-dom/server';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { OGLinkPreview } from '../og-link-preview';

/** A skeleton surface in markup: the `ods-skeleton` class (not `bg-ods-skeleton`). */
const SURFACE = /class="(?:[^"]* )?ods-skeleton[ "]/;

/**
 * The `tile` card is drawn from its props alone (no scrape), and a curated
 * card paints at once while the scrape is in flight instead of a skeleton.
 */
describe('OGLinkPreview', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('draws a tile from its props, with meta and kicker, and never fetches', () => {
    const fetchSpy = vi.fn();
    vi.stubGlobal('fetch', fetchSpy);
    render(
      <OGLinkPreview
        url="https://news.example.com/story"
        variant="tile"
        curatedTitle="The headline"
        curatedDescription="The excerpt"
        publicationName="Example News"
        meta={<span>Oct 1</span>}
        kicker={<span>Theme</span>}
      />,
    );
    expect(screen.getByText('The headline')).toBeTruthy();
    expect(screen.getByText('The excerpt')).toBeTruthy();
    expect(screen.getByText('Example News')).toBeTruthy();
    expect(screen.getByText('Oct 1')).toBeTruthy();
    expect(screen.getByText('Theme')).toBeTruthy();
    expect(screen.getByRole('link').getAttribute('href')).toBe('https://news.example.com/story');
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('paints a curated card while the scrape is still in flight, and a skeleton without one', () => {
    const curated = renderToString(
      <OGLinkPreview url="https://news.example.com/story" curatedTitle="Curated title" enablePlaceholder={false} />,
    );
    expect(curated).toContain('Curated title');
    expect(curated).not.toMatch(SURFACE);
    const bare = renderToString(<OGLinkPreview url="https://news.example.com/story" enablePlaceholder={false} />);
    expect(bare).toMatch(SURFACE);
  });

  it('puts our own title and outlet on the generated cover, never the bare domain a refused scrape answers with', async () => {
    const scraped = { title: 'example.com', siteName: 'example.com', image: '', favicon: '/icon.png' };
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response(JSON.stringify(scraped)))),
    );
    render(
      <OGLinkPreview url="https://news.example.com/story" curatedTitle="The headline" publicationName="Example News" />,
    );
    // The scrape has landed once its favicon stands beside the title.
    await waitFor(() =>
      expect(screen.getByRole('img', { name: 'Example News' }).getAttribute('src')).toContain('icon.png'),
    );
    const cover = screen.getByRole('img', { name: 'The headline' }).getAttribute('src') ?? '';
    expect(cover).toContain('/images/cover.png');
    const words = new URL(cover, 'https://hub.example').searchParams;
    expect(words.get('title')).toBe('The headline');
    expect(words.get('site')).toBe('Example News');
    expect(words.get('domain')).toBe('news.example.com');
    // The line under the title names the outlet too.
    expect(screen.getAllByText('Example News').length).toBeGreaterThan(0);
    expect(screen.queryByText('example.com')).toBeNull();
  });

  it('names an outlet it knows only by its address once, not twice', async () => {
    const scraped = { title: 'A story', siteName: '', image: '', favicon: '/icon.png' };
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response(JSON.stringify(scraped)))),
    );
    render(<OGLinkPreview url="https://news.example.com/story" />);
    const cover = (await screen.findByRole('img', { name: 'A story' })).getAttribute('src') ?? '';
    expect(new URL(cover, 'https://hub.example').searchParams.get('site')).toBe('news.example.com');
    expect(screen.getAllByText('news.example.com')).toHaveLength(1);
    expect(screen.queryByText('•')).toBeNull();
  });
});
