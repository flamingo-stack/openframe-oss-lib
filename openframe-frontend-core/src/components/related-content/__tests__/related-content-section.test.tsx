/**
 * Related content is the plain entity list: kind by kind, the record's own kind first, drawn from the references alone.
 * It is read once per record, and it holds its room while it is read.
 */
import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ContentRef } from '../../../types/content-ref';
import { LoadingScope } from '../../ui/loading-scope';
import { RelatedContentSection } from '../related-content-section';

const fetchMock = vi.fn<typeof fetch>();
const answer = (refs: ContentRef[]) =>
  fetchMock.mockResolvedValue(
    new Response(JSON.stringify({ refs }), { headers: { 'content-type': 'application/json' } }),
  );

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

const ref = (type: string, n: number, over: Partial<ContentRef> = {}): ContentRef => ({
  type,
  id: String(n),
  slug: `${type}-${n}`,
  url: `https://www.example.test/${type}/${type}-${n}`,
  title: `${type} ${n}`,
  publishedAt: '2026-12-18T09:00:00Z',
  visibility: 'public',
  display_order: n,
  ...over,
});
const headings = () => screen.getAllByRole('heading', { level: 3 }).map(h => h.textContent);
const links = () => screen.queryAllByRole('link').map(link => link.textContent);
const rows = () => screen.queryAllByRole('listitem', { hidden: true }).length;

describe('RelatedContentSection', () => {
  it('lists each kind under its name, with the day and the page of each record, and asks for nothing more', () => {
    render(<RelatedContentSection contentRefs={[ref('blog_post_existing', 1), ref('case_study', 2)]} />);
    expect(screen.getByRole('heading', { level: 2 })).toHaveTextContent('Related Content');
    expect(headings()).toEqual(['Case Studies', 'Blog Posts']);
    expect(screen.getByRole('link', { name: 'case_study 2' })).toHaveAttribute(
      'href',
      'https://www.example.test/case_study/case_study-2',
    );
    expect(screen.getAllByText('Dec 18, 2026')).toHaveLength(2);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("asks for the record's suggestions through the host's base, and lists its own kind first", async () => {
    answer([ref('case_study', 1), ref('blog_post_existing', 2, { image_url: '/api/og-placeholder?title=x' })]);
    render(
      <RelatedContentSection
        entityType="blog_post"
        entityId={7}
        minResults={3}
        sameTypeMinResults={10}
        includeTypes={['blog_post_existing', 'case_study']}
        excludeTypes={['event']}
        apiBaseUrl="/content"
      />,
    );
    expect(await screen.findByRole('link', { name: 'case_study 1' })).toBeInTheDocument();
    expect(headings()).toEqual(['Blog Posts', 'Case Studies']);
    expect(fetchMock.mock.calls.map(([url]) => String(url))).toEqual([
      '/content/api/related-content?entityType=blog_post&entityId=7&count=3&sameTypeCount=10&types=blog_post_existing%2Ccase_study&excludeTypes=event',
    ]);
    expect(screen.getByRole('presentation', { hidden: true })).toHaveAttribute(
      'src',
      expect.stringMatching(/^\/content\/api\/og-placeholder/),
    );
  });

  it('holds the rows it asked for, of each kind, while it is read', () => {
    fetchMock.mockReturnValue(new Promise(() => undefined));
    render(
      <RelatedContentSection
        entityType="blog_post"
        entityId={7}
        minResults={3}
        sameTypeMinResults={10}
        includeTypes={['blog_post_existing', 'case_study']}
      />,
    );
    expect(screen.getByText('Loading related content')).toBeInTheDocument();
    expect(rows()).toBe(13);
  });

  it('holds a page of rows under its title while the host reads the records, then shows them, or that there are none', () => {
    const { rerender } = render(<RelatedContentSection contentRefs={[]} title="My work" showWhenEmpty loading />);
    expect(screen.getByRole('heading', { level: 2 })).toHaveTextContent('My work');
    expect(rows()).toBe(12);
    rerender(<RelatedContentSection contentRefs={[ref('podcast', 1)]} title="My work" showWhenEmpty />);
    expect(links()).toEqual(['podcast 1']);
    rerender(<RelatedContentSection contentRefs={[]} title="My work" showWhenEmpty />);
    expect(screen.getByText('No related content yet.')).toBeInTheDocument();
  });

  it('draws its loading form in a loading scope, whatever it was handed, and reads nothing', () => {
    render(
      <LoadingScope>
        <RelatedContentSection entityType="blog_post" entityId={7} includeTypes={['podcast']} minResults={3} />
      </LoadingScope>,
    );
    expect(rows()).toBe(3);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('takes the suggestions the server page read, and none for a record that suggests no kind', () => {
    const { rerender } = render(
      <RelatedContentSection entityType="blog_post" entityId={7} initialItems={[ref('podcast', 1)]} />,
    );
    expect(links()).toEqual(['podcast 1']);
    rerender(
      <RelatedContentSection
        entityType="blog_post"
        entityId={7}
        initialItems={[ref('podcast', 1)]}
        includeTypes={[]}
      />,
    );
    expect(links()).toEqual([]);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('pages a long kind, and starts again on the first page for another set', async () => {
    const many = Array.from({ length: 14 }, (_, i) => ref('case_study', i + 1));
    const { rerender } = render(<RelatedContentSection contentRefs={many} />);
    expect(links()).toHaveLength(12);
    fireEvent.click(screen.getByRole('button', { name: 'Page 2' }));
    expect(await screen.findByRole('link', { name: 'case_study 13' })).toBeInTheDocument();
    expect(links()).toEqual(['case_study 13', 'case_study 14']);
    rerender(<RelatedContentSection contentRefs={many.slice(1)} />);
    expect(links()).toHaveLength(12);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('is no section when there is nothing, unless the host wants it kept', () => {
    const { container, rerender } = render(
      <RelatedContentSection contentRefs={[ref('event', 1)]} excludeTypes={['event']} />,
    );
    expect(container).toBeEmptyDOMElement();
    rerender(<RelatedContentSection contentRefs={[]} showWhenEmpty />);
    expect(screen.getByText('No related content yet.')).toBeInTheDocument();
  });
});
