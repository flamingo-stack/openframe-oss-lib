import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mockReplace, setMockSearchParams } from '../../../../../vitest.setup';
import type { SecurityStoryListResponse } from '../../../../types/security-story';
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

const TWO = listOf({ count: 2, urgencyCounts: { act_today: 2 } });
/** The filters of the address the view last went to. */
const address = () =>
  Object.fromEntries(new URL(String(mockReplace.mock.lastCall?.[0]), 'https://x.test').searchParams);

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
    expect((await screen.findAllByText('Email Security'))[0]).toBeInTheDocument();
  });

  it('takes one tag off, back to page 1, and keeps the rest of the address', () => {
    setMockSearchParams(new URLSearchParams('tags=email-security,firewall&urgency=act-today&search=mail&page=2'));
    render(<SecurityStoriesView initialData={listOf({ tags: [EMAIL, FIREWALL] })} />);
    expect(screen.getAllByText('Email Security')[0]).toBeInTheDocument();
    fireEvent.click(screen.getAllByRole('button', { name: 'Remove' })[0]);
    expect(address()).toEqual({ tags: 'firewall', urgency: 'act-today', search: 'mail' });
  });

  it('shows a tag the host does not know as it is spelled, still removable, over an empty list that clears everything', () => {
    setMockSearchParams(new URLSearchParams('tags=no-such-tag&urgency=act-today&search=mail'));
    render(<SecurityStoriesView initialData={listOf({ data: [], count: 0, urgencyCounts: {}, tags: [] })} />);
    expect(screen.getAllByText('no-such-tag')[0]).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Remove' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Show every story' }));
    expect(String(mockReplace.mock.calls[0][0])).not.toContain('?');
  });
});

describe('the search bar', () => {
  const bar = () => screen.getByRole('textbox');
  const magnifier = () => screen.queryByRole('button', { name: 'Search stories or pick a tag' });
  const offer = (...tags: unknown[]) => fetchMock.mockImplementation(async () => Response.json({ data: tags }));

  it('shows once there are two stories to choose between, and stays while a search finds none', () => {
    const { unmount } = render(<SecurityStoriesView initialData={listOf()} />);
    expect(magnifier()).not.toBeInTheDocument();
    unmount();
    setMockSearchParams(new URLSearchParams('search=nothing'));
    render(<SecurityStoriesView initialData={listOf({ data: [], count: 0, urgencyCounts: {} })} />);
    expect(bar()).toHaveValue('nothing');
  });

  it('is its magnifier until the reader uses it', () => {
    render(<SecurityStoriesView initialData={TWO} />);
    expect(magnifier()).toBeInTheDocument();
  });

  it('searches the words on Enter, from page 1, keeping the other filters, and clears them with the text', async () => {
    offer();
    setMockSearchParams(new URLSearchParams('tags=firewall&page=3'));
    render(<SecurityStoriesView initialData={TWO} />);
    fireEvent.change(bar(), { target: { value: ' printer server ' } });
    expect(mockReplace).not.toHaveBeenCalled();
    fireEvent.keyDown(bar(), { key: 'Enter' });
    expect(address()).toEqual({ tags: 'firewall', search: 'printer server' });
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument();
    fireEvent.change(bar(), { target: { value: '' } });
    expect(address()).toEqual({ tags: 'firewall' });
  });

  it('asks the server for the words of its address', async () => {
    setMockSearchParams(new URLSearchParams('search=printer'));
    fetchMock.mockResolvedValue(Response.json(TWO));
    render(<SecurityStoriesView endpoint="/content/stories" />);
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    const asked = new URL(String(fetchMock.mock.calls[0][0]), 'https://x.test');
    expect([asked.pathname, asked.searchParams.get('search')]).toEqual(['/content/stories', 'printer']);
  });

  it("offers the host's tags once the reader comes to it, less the chosen ones, and adds the one picked", async () => {
    offer(EMAIL, FIREWALL);
    setMockSearchParams(new URLSearchParams('tags=firewall&page=2'));
    render(<SecurityStoriesView endpoint="/content/stories" initialData={{ ...TWO, tags: [FIREWALL] }} />);
    expect(fetchMock).not.toHaveBeenCalled();
    fireEvent.focus(bar());
    const options = await screen.findAllByRole('option');
    expect(String(fetchMock.mock.calls[0][0])).toBe('/content/stories/tags?search=');
    expect(options).toHaveLength(1);
    fireEvent.click(options[0]);
    expect(address()).toEqual({ tags: 'firewall,email-security' });
  });

  it('asks for the tags the typed letters are in', async () => {
    offer(EMAIL);
    render(<SecurityStoriesView initialData={TWO} />);
    fireEvent.click(magnifier() as HTMLElement);
    fireEvent.change(bar(), { target: { value: 'ema' } });
    await waitFor(() => expect(String(fetchMock.mock.lastCall?.[0])).toBe('/api/stories/tags?search=ema'));
  });
});
