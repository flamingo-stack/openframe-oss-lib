import { render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { setMockSearchParams } from '../../../../../vitest.setup';
import type { SecurityStoryListResponse } from '../../../../types/security-story';
import { SecurityStoriesView } from '../security-stories-view';
import { STORY } from './fixtures';

const listOf = (over: Partial<SecurityStoryListResponse> = {}): SecurityStoryListResponse => ({
  data: [STORY],
  count: 1,
  urgencyCounts: { act_today: 1 },
  ...over,
});

const fetchMock = vi.fn<typeof fetch>();
beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => {
  setMockSearchParams(new URLSearchParams());
  vi.unstubAllGlobals();
});

describe('the room the list takes', () => {
  const PAGE = 12;
  const stories = (n: number) => Array.from({ length: n }, (_, i) => ({ ...STORY, id: `s${i}`, slug: `story-${i}` }));
  const LONG = listOf({ data: stories(PAGE), count: 27, urgencyCounts: { act_today: 26, watch: 1 } });
  /** The cells of the story grid, read or being read (a card being read is aria-hidden). */
  const cardsIn = (root: HTMLElement) => root.querySelectorAll('ul.grid > li').length;
  const pager = () => screen.queryByRole('navigation', { name: 'pagination' });
  const pending = () => fetchMock.mockReturnValue(new Promise(() => {}));

  it('draws only the stories there are, on a last page and with one story', () => {
    setMockSearchParams(new URLSearchParams('page=3'));
    const { container, unmount } = render(<SecurityStoriesView initialData={{ ...LONG, data: stories(3) }} />);
    expect(cardsIn(container)).toBe(3);
    expect(pager()).toBeInTheDocument();
    unmount();
    const view = render(<SecurityStoriesView initialData={listOf()} />);
    expect(cardsIn(view.container)).toBe(1);
    expect(pager()).not.toBeInTheDocument();
  });

  it.each([
    ['page=3', 3],
    ['page=2', PAGE],
    ['urgency=keep-an-eye-on', 1],
    ['search=mail', PAGE],
  ])('loads %s into the height it will have: %i cards', async (query, expected) => {
    pending();
    const { container, rerender } = render(<SecurityStoriesView initialData={LONG} />);
    setMockSearchParams(new URLSearchParams(query));
    rerender(<SecurityStoriesView initialData={LONG} />);
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    await waitFor(() => expect(cardsIn(container)).toBe(expected));
  });

  it('draws a full page while nothing is known yet', async () => {
    pending();
    const { container } = render(<SecurityStoriesView />);
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    expect(cardsIn(container)).toBe(PAGE);
  });
});
