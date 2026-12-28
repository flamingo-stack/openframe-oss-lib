/**
 * The one list of records: a heading with the exact count, plain rows of cover, title and date, and pages past twelve.
 * It keeps one height from page to page, while a page is read, and when one could not be.
 */

import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { EntityListGroupData, EntityListItem } from '../../../types/entity-list';
import { EntityList } from '../entity-list';

const edgeColor = vi.hoisted(() =>
  vi.fn((url: string | null, fallback: string) => (url ? 'rgb(16, 16, 20)' : fallback)),
);
vi.mock('../../../hooks/ui/use-image-edge-color', () => ({ useImageEdgeColor: edgeColor }));

const item = (n: number): EntityListItem => ({
  type: 'security_advisory',
  id: String(n),
  slug: `story-${n}`,
  url: `https://www.example.test/stories/story-${n}`,
  title: `Story ${n}`,
  publishedAt: '2026-12-18T09:00:00Z',
});
const range = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => item(from + i));
const group = (total: number): EntityListGroupData => ({
  type: 'security_advisory',
  label: 'Stories checked',
  total,
  items: range(1, Math.min(total, 12)),
});
const titles = () => screen.queryAllByRole('link', { name: /^Story/ }).map(link => link.textContent);

describe('EntityList', () => {
  it('says how many there are, and lists each with its date and its page', () => {
    render(<EntityList groups={[group(7)]} loadPage={vi.fn()} />);
    expect(screen.getByRole('heading', { level: 2, name: 'Stories checked (7)' })).toBeInTheDocument();
    expect(titles()).toHaveLength(7);
    expect(screen.getAllByText('Dec 18, 2026')).toHaveLength(7);
    expect(screen.getByRole('link', { name: 'Story 1' })).toHaveAttribute(
      'href',
      'https://www.example.test/stories/story-1',
    );
    expect(screen.queryByRole('navigation', { name: 'pagination' })).not.toBeInTheDocument();
  });

  const covers = () => screen.queryAllByRole('presentation', { hidden: true }).map(image => image.getAttribute('src'));

  it('shows the cover of any kind that has one, and a row without one stays the same list', () => {
    const items = [
      { ...item(1), image_url: '/covers/1.jpg' },
      { ...item(2), type: 'blog_post_existing' },
    ];
    render(<EntityList groups={[{ ...group(2), items }]} loadPage={vi.fn()} />);
    expect(covers()).toEqual([expect.stringContaining('1.jpg')]);
    expect(titles()).toEqual(['Story 1', 'Story 2']);
  });

  it.each([
    ['a square one', 600, 600, 'rgb(16, 16, 20)'],
    ['one of the box’s own shape', 1200, 630, ''],
  ])('fills the room beside a cover with the colour of its edge: %s', (_, naturalWidth, naturalHeight, color) => {
    edgeColor.mockClear();
    render(
      <EntityList groups={[{ ...group(1), items: [{ ...item(1), image_url: '/covers/1.jpg' }] }]} loadPage={vi.fn()} />,
    );
    const cover = screen.getByRole('presentation', { hidden: true });
    Object.defineProperties(cover, { naturalWidth: { value: naturalWidth }, naturalHeight: { value: naturalHeight } });
    fireEvent.load(cover);
    expect(cover.parentElement?.style.backgroundColor).toBe(color);
    // A cover that leaves no room is never read a second time for its colour.
    expect(edgeColor.mock.calls.some(([url]) => url === '/covers/1.jpg')).toBe(color !== '');
  });

  it('leaves out a cover that does not load', () => {
    const items = [{ ...item(1), image_url: '/covers/gone.jpg' }];
    render(<EntityList groups={[{ ...group(1), items }]} loadPage={vi.fn()} />);
    fireEvent.error(screen.getByRole('presentation', { hidden: true }));
    expect(covers()).toEqual([]);
    expect(titles()).toEqual(['Story 1']);
  });

  it('keeps a title as plain text when its address is not a page', () => {
    const unsafe = { ...item(1), url: 'javascript:alert(1)' };
    render(<EntityList groups={[{ ...group(1), items: [unsafe] }]} loadPage={vi.fn()} />);
    expect(screen.getByText('Story 1')).toBeInTheDocument();
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it('reads the next page when asked for it, and the first page is the one it was given', async () => {
    const loadPage = vi.fn(() => Promise.resolve(range(13, 19)));
    render(<EntityList groups={[group(19)]} loadPage={loadPage} />);
    fireEvent.click(screen.getByRole('button', { name: 'Page 2' }));
    await waitFor(() => expect(titles()).toEqual(range(13, 19).map(i => i.title)));
    expect(loadPage).toHaveBeenCalledWith('security_advisory', 2);
    fireEvent.click(screen.getByRole('button', { name: 'Page 1' }));
    expect(titles()).toHaveLength(12);
    expect(loadPage).toHaveBeenCalledTimes(1);
  });

  it('keeps twelve rows of room while a page is read and on a short last page', async () => {
    let answer: (items: EntityListItem[]) => void = () => undefined;
    const loadPage = () => new Promise<EntityListItem[]>(resolve => (answer = resolve));
    render(<EntityList groups={[group(19)]} loadPage={loadPage} />);
    const list = () => screen.getAllByRole('list')[0];
    const count = () => within(list()).queryAllByRole('listitem', { hidden: true }).length;
    expect(count()).toBe(12);
    fireEvent.click(screen.getByRole('button', { name: 'Page 2' }));
    expect(titles()).toHaveLength(0);
    expect(count()).toBe(12);
    answer(range(13, 19));
    await waitFor(() => expect(titles()).toHaveLength(7));
    expect(count()).toBe(12);
  });

  it('says a page could not be read, and tries again', async () => {
    const loadPage = vi.fn().mockRejectedValueOnce(new Error('down')).mockResolvedValueOnce(range(13, 19));
    render(<EntityList groups={[group(19)]} loadPage={loadPage} />);
    fireEvent.click(screen.getByRole('button', { name: 'Page 2' }));
    expect(await screen.findByText('This page could not be loaded.')).toBeInTheDocument();
    expect(within(screen.getAllByRole('list')[0]).queryAllByRole('listitem', { hidden: true })).toHaveLength(12);
    fireEvent.click(screen.getByRole('button', { name: /try again|retry/i }));
    await waitFor(() => expect(titles()).toHaveLength(7));
  });

  it('draws its own loading form: a full page while nothing is known, then the records in the same place', () => {
    const rows = () => screen.queryAllByRole('listitem', { hidden: true }).length;
    const { rerender } = render(<EntityList groups={[]} loadPage={vi.fn()} loading />);
    expect(rows()).toBe(12);
    // The kind is known before its records are: its name, and the rows expected of it.
    const expected = { ...group(0), total: 3 };
    rerender(<EntityList groups={[expected]} loadPage={vi.fn()} loading />);
    expect(screen.getByRole('heading', { level: 2, hidden: true })).toHaveTextContent(/^Stories checked$/);
    expect(rows()).toBe(3);
    expect(titles()).toEqual([]);
    rerender(<EntityList groups={[group(3)]} loadPage={vi.fn()} />);
    expect(screen.getByRole('heading', { level: 2, name: 'Stories checked (3)' })).toBeInTheDocument();
    expect(titles()).toEqual(['Story 1', 'Story 2', 'Story 3']);
  });

  it('is a part of a section with a title of its own when nested: the kind alone, one level down', () => {
    render(<EntityList groups={[group(7)]} loadPage={vi.fn()} heading="nested" />);
    expect(screen.getByRole('heading', { level: 3, name: 'Stories checked' })).toBeInTheDocument();
  });
});
