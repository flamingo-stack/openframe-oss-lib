/* oxlint-disable testing-library/no-node-access -- The room the list of stories takes: the contract is how many cells
 * its grid draws, read and being read, and a card being read is aria-hidden, so `screen` cannot count them. */
import { render, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { setMockSearchParams } from '../../../../../vitest.setup';
import type { SecurityStoryListResponse } from '../../../../types/security-story';
import { SecurityStoriesView } from '../security-stories-view';
import { STORY } from './fixtures';

const PAGE = 12;
const stories = (n: number) => Array.from({ length: n }, (_, i) => ({ ...STORY, id: `s${i}`, slug: `story-${i}` }));
const answer = (shown: number, count: number): SecurityStoryListResponse => ({
  data: stories(shown),
  count,
  urgencyCounts: { act_today: 26, watch: 1 },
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

/** The boxes of the story grid: a card, a card being read, or the room kept for one the page does not have. */
const boxesIn = (root: HTMLElement) => root.querySelectorAll('ul.grid > li').length;

describe('the list of stories is one height, so nothing under it moves while a person browses', () => {
  it.each([
    ['a full page', '', PAGE, 27],
    ['a short last page', 'page=3', 3, 27],
    ['a filter with one story', 'urgency=keep-an-eye-on', 1, 1],
    ['a search that finds nothing', 'search=mail', 0, 0],
  ])('keeps the room of a full page on %s', (_, query, shown, count) => {
    setMockSearchParams(new URLSearchParams(query));
    const { container } = render(<SecurityStoriesView initialData={answer(shown, count)} />);
    expect(boxesIn(container)).toBe(PAGE);
  });

  it('keeps it while another page is read', async () => {
    fetchMock.mockReturnValue(new Promise(() => {}));
    const { container, rerender } = render(<SecurityStoriesView initialData={answer(PAGE, 27)} />);
    setMockSearchParams(new URLSearchParams('page=3'));
    rerender(<SecurityStoriesView initialData={answer(PAGE, 27)} />);
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    expect(boxesIn(container)).toBe(PAGE);
  });
});
