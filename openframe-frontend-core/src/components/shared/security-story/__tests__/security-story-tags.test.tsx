import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mockReplace, setMockSearchParams } from '../../../../../vitest.setup';
import type { SecurityStoryListResponse } from '../../../../types/security-story';
import { securityStoryTagsFromUrl } from '../../../../utils/security-story-url';
import { SecurityStoriesView } from '../security-stories-view';
import { SecurityStoryDetailPage } from '../security-story-detail-page';
import { STORY } from './fixtures';

const EMAIL = { tag_id: 1, name: 'Email Security', slug: 'email-security' };
const FIREWALL = { tag_id: 2, name: 'Firewall', slug: 'firewall' };
const MANY = ['Backup', 'Cisco', 'Linux', 'Remote Access'].map((name, i) => ({
  tag_id: i + 3,
  name,
  slug: name.toLowerCase().replace(' ', '-'),
}));
const HOST = { downloadUrl: 'https://f.test/download', sourceTag: 'site-a' };
const listOf = (over: Partial<SecurityStoryListResponse> = {}): SecurityStoryListResponse => ({
  data: [STORY],
  count: 1,
  urgencyCounts: { act_today: 1 },
  ...over,
});

const fetchMock = vi.fn<typeof fetch>();
beforeEach(() => {
  fetchMock.mockReset();
  mockReplace.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => {
  setMockSearchParams(new URLSearchParams());
  vi.unstubAllGlobals();
});

describe("a story page's tags", () => {
  it('lists every tag, each leading to the list of its stories', () => {
    const tags = [EMAIL, FIREWALL, ...MANY];
    render(<SecurityStoryDetailPage initialData={{ ...STORY, tags }} host={HOST} />);
    const links = within(screen.getByRole('navigation', { name: 'Tags' })).getAllByRole('link');
    expect(links.map(link => link.getAttribute('href'))).toEqual(tags.map(tag => `/stories?tags=${tag.slug}`));
  });

  it('sits where every tagged page has it: after the title and its lead, before the byline', () => {
    render(<SecurityStoryDetailPage initialData={{ ...STORY, tags: [EMAIL] }} host={HOST} />);
    const row = screen.getByRole('navigation', { name: 'Tags' });
    const before = [screen.getByRole('heading', { level: 1 }), screen.getByText(String(STORY.subtitle))];
    for (const el of before) expect(el.compareDocumentPosition(row)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    expect(row.compareDocumentPosition(screen.getAllByRole('heading', { level: 2 })[0])).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
  });

  it("leads to the host's own list", () => {
    render(
      <SecurityStoryDetailPage
        initialData={{ ...STORY, tags: [EMAIL] }}
        host={HOST}
        backButton={{ label: 'All stories', href: '/help-center/stories' }}
      />,
    );
    expect(screen.getByRole('link', { name: 'EMAIL SECURITY' })).toHaveAttribute(
      'href',
      '/help-center/stories?tags=email-security',
    );
  });

  it.each([undefined, []])('draws no row for a story with none (%s)', tags => {
    render(<SecurityStoryDetailPage initialData={{ ...STORY, tags }} host={HOST} />);
    expect(screen.queryByRole('navigation', { name: 'Tags' })).not.toBeInTheDocument();
  });
});

describe('the list filtered by tag', () => {
  it('asks the server for the tags of its address, beside the urgency', async () => {
    setMockSearchParams(new URLSearchParams('tags=email-security,firewall&urgency=act-today'));
    fetchMock.mockResolvedValue(Response.json(listOf({ tags: [EMAIL, FIREWALL] })));
    render(<SecurityStoriesView />);
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    const asked = new URL(String(fetchMock.mock.calls[0][0]), 'https://x.test').searchParams;
    expect(asked.get('tags')).toBe('email-security,firewall');
    expect(asked.get('urgency')).toBe('act-today');
    expect(await screen.findByText('Email Security')).toBeInTheDocument();
  });

  it('takes one tag off, back to page 1, and keeps the rest of the address', () => {
    setMockSearchParams(new URLSearchParams('tags=email-security,firewall&urgency=act-today&page=2'));
    render(<SecurityStoriesView initialData={listOf({ tags: [EMAIL, FIREWALL] })} />);
    fireEvent.click(screen.getByRole('button', { name: 'Remove Email Security' }));
    const to = new URL(String(mockReplace.mock.calls[0][0]), 'https://x.test').searchParams;
    expect(Object.fromEntries(to)).toEqual({ tags: 'firewall', urgency: 'act-today' });
  });

  it('shows a tag the host does not know as it is spelled, still removable, over an empty list that clears everything', () => {
    setMockSearchParams(new URLSearchParams('tags=no-such-tag&urgency=act-today'));
    render(<SecurityStoriesView initialData={listOf({ data: [], count: 0, urgencyCounts: {}, tags: [] })} />);
    expect(screen.getByRole('button', { name: 'Remove no-such-tag' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Show every story' }));
    expect(String(mockReplace.mock.calls[0][0])).not.toContain('?');
  });

  it('shows no chip on a list with no tag in its address', () => {
    render(<SecurityStoriesView initialData={listOf()} />);
    expect(screen.queryByRole('group', { name: 'Filtered by tag' })).not.toBeInTheDocument();
  });

  it('reads each slug of an address once', () => {
    expect(securityStoryTagsFromUrl(' a, b,,a ')).toEqual(['a', 'b']);
    expect(securityStoryTagsFromUrl(null)).toEqual([]);
  });
});
