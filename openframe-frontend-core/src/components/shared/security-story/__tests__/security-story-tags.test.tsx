import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mockReplace, setMockSearchParams } from '../../../../../vitest.setup';
import type { SecurityStoryListResponse } from '../../../../types/security-story';
import { executeNavigationImperative } from '../../../chat/utils/execute-navigation';
import { SecurityStoriesView } from '../security-stories-view';
import { SecurityStoryDetailPage } from '../security-story-detail-page';
import { STORY } from './fixtures';

vi.mock('../../../chat/utils/execute-navigation', async importOriginal => ({
  ...(await importOriginal<object>()),
  executeNavigationImperative: vi.fn(),
}));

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
        breadcrumbs={[{ label: 'Security stories', href: '/help-center/stories' }]}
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
    fireEvent.click(screen.getAllByRole('button', { name: 'Remove Email Security' })[0]);
    expect(address()).toEqual({ tags: 'firewall', urgency: 'act-today', search: 'mail' });
  });

  it('shows a tag the host does not know as it is spelled, still removable, over an empty list that clears everything', () => {
    setMockSearchParams(new URLSearchParams('tags=no-such-tag&urgency=act-today&search=mail'));
    render(<SecurityStoriesView initialData={listOf({ data: [], count: 0, urgencyCounts: {}, tags: [] })} />);
    expect(screen.getAllByText('no-such-tag')[0]).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Remove no-such-tag' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Show every story' }));
    expect(String(mockReplace.mock.calls[0][0])).not.toContain('?');
  });
});

describe('the search bar', () => {
  const bar = () => screen.getByRole('textbox');
  const type = (value: string) => fireEvent.change(bar(), { target: { value } });
  const suggest = (...titles: string[]) =>
    fetchMock.mockImplementation(() =>
      Promise.resolve(
        Response.json(
          listOf({ data: titles.map((title, i) => ({ ...STORY, id: `s${i}`, slug: `story-${i}`, title })) }),
        ),
      ),
    );

  it('shows once there are two stories to choose between, and stays while a search finds none', () => {
    const { unmount } = render(<SecurityStoriesView initialData={listOf()} />);
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
    unmount();
    setMockSearchParams(new URLSearchParams('search=nothing'));
    render(<SecurityStoriesView initialData={listOf({ data: [], count: 0, urgencyCounts: {} })} />);
    expect(bar()).toHaveValue('nothing');
  });

  it('says how many stories the list holds', () => {
    render(<SecurityStoriesView initialData={TWO} />);
    expect(screen.getByText('2 stories', { selector: 'p' })).toBeInTheDocument();
  });

  it('offers nothing until two letters are typed', async () => {
    suggest('Attackers use NemesIIS');
    render(<SecurityStoriesView initialData={TWO} />);
    fireEvent.focus(bar());
    fireEvent.click(bar());
    type('n');
    await new Promise(resolve => setTimeout(resolve, 400));
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('suggests the stories the list itself would find, and opens the one picked at the address the server answers', async () => {
    suggest('Attackers use NemesIIS', 'Another story');
    render(<SecurityStoriesView endpoint="/content/stories" initialData={TWO} />);
    type('memensiis');
    const options = await screen.findAllByRole('option');
    expect(String(fetchMock.mock.calls[0][0])).toBe('/content/stories?search=memensiis&pageSize=5');
    expect(options.map(option => option.textContent)).toEqual(['Attackers use NemesIIS', 'Another story']);
    fireEvent.click(options[1]);
    expect(vi.mocked(executeNavigationImperative).mock.lastCall?.[0]).toMatchObject({
      href: STORY.url,
      targetPlatform: null,
    });
    expect(mockReplace).not.toHaveBeenCalled();
  });

  it('searches the list on Enter, from page 1, keeping the other filters, and clears the words with the text', () => {
    setMockSearchParams(new URLSearchParams('tags=firewall&page=3'));
    render(<SecurityStoriesView initialData={TWO} />);
    type(' printer server ');
    expect(mockReplace).not.toHaveBeenCalled();
    fireEvent.keyDown(bar(), { key: 'Enter' });
    expect(address()).toEqual({ tags: 'firewall', search: 'printer server' });
    setMockSearchParams(new URLSearchParams('tags=firewall&search=printer+server'));
    type('');
    expect(address()).toEqual({ tags: 'firewall' });
  });

  it('asks the server for the words of its address, and suggests nothing for them', async () => {
    setMockSearchParams(new URLSearchParams('search=printer'));
    fetchMock.mockResolvedValue(Response.json(TWO));
    render(<SecurityStoriesView endpoint="/content/stories" />);
    await screen.findByText('2 stories', { selector: 'p' });
    fireEvent.focus(bar());
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const asked = new URL(String(fetchMock.mock.calls[0][0]), 'https://x.test');
    expect([asked.pathname, asked.searchParams.get('search')]).toEqual(['/content/stories', 'printer']);
  });

  it('says what it searched instead of a misspelled name', () => {
    setMockSearchParams(new URLSearchParams('search=memensiis'));
    render(<SecurityStoriesView initialData={listOf({ searchedFor: 'NemesIIS' })} />);
    // Beside the count, and on a phone, where the open bar covers the count, over the list.
    for (const said of ['1 story for NemesIIS.', 'Showing stories for NemesIIS.'])
      expect(
        screen.getByText((_, el) => el?.tagName === 'P' && el.textContent === `${said} Nothing matches “memensiis”.`),
      ).toBeInTheDocument();
  });
});
