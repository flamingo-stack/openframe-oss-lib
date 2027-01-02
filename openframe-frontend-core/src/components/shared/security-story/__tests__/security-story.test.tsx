import { fireEvent, render, screen, within } from '@testing-library/react';
import type { ReactElement } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { recordHref } from '../../../../chat-protocol/record-link';
import { type ChatRuntime, ChatRuntimeContext } from '../../../../contexts/chat-runtime-context';
import { currentPageRecord } from '../../../../contexts/page-record';
import { SECURITY_STORY_DOCUMENT_TYPE } from '../../../../types/security-story';
import type { ComposeContentUrl } from '../../../../utils/content-href';
import { ownRouteOf } from '../../../../utils/own-routes';
import { AgentIdentityProvider } from '../../../agent-identity';
import { SecurityStoriesListPage } from '../../../help-center-pages/security-stories-list-page';
import { LoadingScope } from '../../../ui/loading-scope';
import { SecurityStoryCard } from '../security-story-card';
import { SecurityStoryDetailPage } from '../security-story-detail-page';
import type { SecurityStoryHostFacts } from '../security-story-host-facts';
import { fillStoryLink, providerMailto, storyTryFreeUrl } from '../security-story-links';
import { STORY } from './fixtures';

const HOST = { downloadUrl: 'https://f.test/download', sourceTag: 'site-a' };
/** The window opens OpenFrame through the host's navigation. */
const RUNTIME = { endpoints: {}, navigation: { mode: 'host' } } as unknown as ChatRuntime;
/** The story's byline: the paragraph that opens "Edited by". */
const bylineText = (_: string, el: Element | null) => el?.tagName === 'P' && !!el.textContent?.startsWith('Edited by');

const fetchMock = vi.fn<typeof fetch>();
beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

describe('SecurityStoryCard', () => {
  it('links to the story and shows its urgency in words, the date, the title, its line and its sources', () => {
    render(<SecurityStoryCard story={STORY} />);
    const link = screen.getByRole('link');
    expect(within(link).getByText(/Jul 20, 2025/)).toBeInTheDocument();
    expect(within(link).queryByText(/First reported/)).not.toBeInTheDocument();
    expect(within(link).getByRole('heading', { name: STORY.title })).toBeInTheDocument();
    // The same fields everywhere: what it means, who it is for and the fix, each whole in its tooltip where it is cut.
    for (const text of [STORY.subtitle, STORY.forYou, STORY.fixLine] as string[])
      expect(within(link).getByTitle(text)).toHaveTextContent(text);
    expect(within(link).getByText('For you if:')).toBeInTheDocument();
    expect(within(link).getByText('The fix:')).toBeInTheDocument();
    // The kind of problem, never the software's logo.
    expect(within(link).getByRole('img', { name: 'Software weakness' })).toBeInTheDocument();
    expect(within(link).getByText('Khoa Dinh, Microsoft Threat Intelligence and 1 more')).toBeInTheDocument();
    // The card is the link: no second control, and Mingo is not on a card.
    expect(within(link).queryByRole('button')).not.toBeInTheDocument();
    expect(within(link).queryByText(/Fix with OpenFrame/)).not.toBeInTheDocument();
  });

  it.each([
    ['default', true],
    ['digest', false],
  ] as const)('a %s card stands on its own ground: %s', (size, ground) => {
    render(<SecurityStoryCard story={STORY} size={size} />);
    expect(screen.getByRole('link').classList.contains('bg-ods-card')).toBe(ground);
  });

  it('counts each publisher once where the host says how many there are, else the posts and links', () => {
    const story = { ...STORY, sources: [{ name: 'The Hacker News', avatarUrl: null }], postCount: 2, linkCount: 1 };
    const { rerender } = render(<SecurityStoryCard story={{ ...story, sourceCount: 1 }} />);
    expect(screen.getByText('The Hacker News')).toBeInTheDocument();
    rerender(<SecurityStoryCard story={story} />);
    expect(screen.getByText('The Hacker News and 2 more')).toBeInTheDocument();
  });

  it('is one height whatever its story says: every run keeps its lines, also one the story does not have', () => {
    const { rerender } = render(<SecurityStoryCard story={STORY} />);
    const runs = () =>
      [screen.getByRole('heading'), ...screen.getAllByRole('paragraph')].map(
        el => /min-h-\[\dlh\]/.exec(el.className)?.[0],
      );
    const full = runs();
    expect(full).toEqual(['min-h-[4lh]', 'min-h-[3lh]', 'min-h-[2lh]', 'min-h-[3lh]']);
    rerender(<SecurityStoryCard story={{ ...STORY, subtitle: null, forYou: null, fixLine: null }} />);
    expect(runs()).toEqual(full);
  });

  it('draws no checkers when the host names none', () => {
    render(<SecurityStoryCard story={{ ...STORY, checkers: undefined }} />);
    expect(screen.queryByRole('group', { name: /checked by/i })).not.toBeInTheDocument();
  });

  it('draws its own skeleton, with no link and no invented words, while loading', () => {
    render(<SecurityStoryCard loading />);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    expect(screen.queryByText('Act today')).not.toBeInTheDocument();
    expect(screen.queryByRole('heading')).not.toBeInTheDocument();
  });

  it('is its skeleton inside a loading scope too', () => {
    render(
      <LoadingScope>
        <SecurityStoryCard story={STORY} />
      </LoadingScope>,
    );
    expect(screen.queryByText(STORY.title)).not.toBeInTheDocument();
  });
});

describe('SecurityStoryDetailPage', () => {
  it('renders a seeded story without a request, sections in order, the assistant named by its identity', () => {
    // A host mounts the identities once at its root; the name here is the identity's, never a typed one.
    render(
      <ChatRuntimeContext.Provider value={RUNTIME}>
        <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo AI' } }}>
          <SecurityStoryDetailPage initialData={STORY} host={HOST} />
        </AgentIdentityProvider>
      </ChatRuntimeContext.Provider>,
    );
    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(STORY.title);
    expect(screen.getByText(/Install Microsoft's July 2025 SharePoint update/)).toBeInTheDocument();
    const headings = screen.getAllByRole('heading', { level: 2 }).map(h => h.textContent);
    expect(headings.slice(0, 6)).toEqual([
      'How to fix it.',
      'Who this affects.',
      'What happened.',
      'What it could cost a company like yours.',
      'What fixing it may disrupt.',
      'What the sources say.',
    ]);
    // No accordion: nothing on the page is folded.
    expect(screen.queryByRole('button', { name: 'The software with the problem' })).not.toBeInTheDocument();
    // The fix card: the assistant doing it, or the steps by email. This host has no page for how it does it.
    const rail = within(screen.getByRole('complementary', { name: 'What to do now' }));
    expect(rail.getByRole('button', { name: 'Fix with OpenFrame Mingo AI' })).toBeInTheDocument();
    expect(rail.getByRole('link', { name: 'Email these steps to my IT person' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'See how Mingo AI fixes it' })).not.toBeInTheDocument();
  });

  it('links to "How Mingo fixes it" from the fix card, only on a host that has the page', () => {
    const view = (story: typeof STORY, fixPage?: boolean) => (
      <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo AI' } }}>
        <SecurityStoryDetailPage initialData={story} host={{ ...HOST, fixPage }} />
      </AgentIdentityProvider>
    );
    const links = () => screen.queryAllByRole('link', { name: 'See how Mingo AI fixes it' });
    const { rerender } = render(view(STORY, true));
    expect(links()).toHaveLength(1);
    for (const link of links()) expect(link.getAttribute('href')).toMatch(new RegExp(`/${STORY.slug}/fix$`));
    rerender(view({ ...STORY, withdrawn: true }, true));
    expect(links()).toHaveLength(0);
    rerender(view(STORY));
    expect(links()).toHaveLength(0);
  });

  it('hands the command to a host with its own Mingo, with no window, download or trial', () => {
    const runInMingo = vi.fn();
    render(
      <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo AI' } }}>
        <SecurityStoryDetailPage initialData={STORY} host={{ runInMingo }} shell={false} />
      </AgentIdentityProvider>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Fix with Mingo AI' }));
    expect(runInMingo).toHaveBeenCalledExactlyOnceWith(STORY.script?.command);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.queryByText('Try OpenFrame free')).not.toBeInTheDocument();
  });

  it('tells the chat beside it which story is open: on a site, and in a host with its own Mingo, not in a preview', () => {
    const uri = recordHref(SECURITY_STORY_DOCUMENT_TYPE, STORY.id);
    const statedBy = (page: ReactElement) => {
      const { unmount } = render(page);
      const record = currentPageRecord()?.uri ?? null;
      unmount();
      return record;
    };
    expect(statedBy(<SecurityStoryDetailPage initialData={STORY} host={HOST} />)).toBe(uri);
    expect(
      statedBy(<SecurityStoryDetailPage initialData={STORY} host={{ runInMingo: () => {} }} shell={false} />),
    ).toBe(uri);
    expect(statedBy(<SecurityStoryDetailPage initialData={STORY} host={HOST} shell={false} />)).toBeNull();
  });

  it('draws the list page with no <main> of its own inside a host page', () => {
    const { rerender } = render(<SecurityStoriesListPage initialData={{ data: [], count: 0 }} />);
    expect(screen.getAllByRole('main')).toHaveLength(1);
    rerender(<SecurityStoriesListPage initialData={{ data: [], count: 0 }} shell={false} />);
    expect(screen.queryByRole('main')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
  });

  it('offers a retry when the request failed, and says "not found" only on the server\'s 404', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    fetchMock.mockResolvedValueOnce(new Response('{}', { status: 429 }));
    const { unmount } = render(<SecurityStoryDetailPage slug={STORY.slug} host={HOST} />);
    const retry = await screen.findByRole('button', { name: 'Try Again' });
    expect(screen.queryByText('Story not found')).not.toBeInTheDocument();
    fetchMock.mockResolvedValueOnce(Response.json(STORY));
    fireEvent.click(retry);
    expect(await screen.findByRole('heading', { level: 1, name: STORY.title })).toBeInTheDocument();
    unmount();
    fetchMock.mockResolvedValueOnce(new Response('{}', { status: 404 }));
    render(<SecurityStoryDetailPage slug="gone" host={HOST} />);
    expect(await screen.findByText('Story not found')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Try Again' })).not.toBeInTheDocument();
  });

  it('speaks to an IT person in OpenFrame, and to a business owner on a site', () => {
    const at = (host: SecurityStoryHostFacts) => (
      <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
        <SecurityStoryDetailPage initialData={STORY} host={host} />
      </AgentIdentityProvider>
    );
    const { rerender } = render(at({ runInMingo: () => {} }));
    // One, by any query: the phone's bar, which spans the window over the app's own message box, is a site's.
    expect(screen.getAllByText('Email these steps')).toHaveLength(1);
    expect(screen.getByRole('button', { name: 'Fix with Mingo' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /^Technical details/ })).toBeInTheDocument();
    expect(screen.queryByText(/my IT person|For your IT person|is OpenFrame's assistant/)).not.toBeInTheDocument();
    rerender(at(HOST));
    expect(screen.getAllByText('Email these steps to my IT person')).toHaveLength(2);
    expect(screen.getByRole('button', { name: 'Fix with OpenFrame Mingo' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /^For your IT person/ })).toBeInTheDocument();
  });

  /** The story inside a host, which opens its links; one with a rule of its own for an address wires it. */
  const inHost = (composeContentUrl?: ComposeContentUrl, ownPage?: (href: string) => string | null) => {
    const navigate = vi.fn(() => true);
    const openExternal = vi.fn();
    const runtime = {
      endpoints: {},
      source: 'site-a',
      navigation: { mode: 'host', navigate, openExternal, ownPage },
      composeContentUrl,
    } as unknown as ChatRuntime;
    render(
      <ChatRuntimeContext.Provider value={runtime}>
        <SecurityStoryDetailPage initialData={STORY} host={HOST} />
      </ChatRuntimeContext.Provider>,
    );
    // The byline and the timeline.
    const links = screen.getAllByRole('link', { name: 'Ada Lovelace' });
    expect(links).toHaveLength(2);
    return { links, navigate, openExternal };
  };

  it("opens a person's page in place on a host that has it", () => {
    const { links, navigate, openExternal } = inHost(({ type, identifier }) => ({
      href: `/${type}s/${identifier}`,
      targetPlatform: null,
    }));
    for (const link of links) {
      expect(link).toHaveAttribute('href', '/authors/ada-lovelace');
      expect(link).not.toHaveAttribute('target');
      fireEvent.click(link);
    }
    expect(navigate).toHaveBeenCalledTimes(2);
    expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ href: '/authors/ada-lovelace' }));
    expect(openExternal).not.toHaveBeenCalled();
  });

  it("opens a person's page on its own site, the host's way, from an app that embeds the story", () => {
    const { links, navigate, openExternal } = inHost(undefined, href =>
      ownRouteOf(href, { '/stories/:slug': slug => `/in-app/stories?slug=${slug}` }),
    );
    for (const link of links) {
      expect(link).toHaveAttribute('href', 'https://site-a.test/authors/ada-lovelace');
      expect(link).toHaveAttribute('target', '_blank');
      // An app shell drops a plain new-tab link, so the click is the host's to open.
      expect(fireEvent.click(link)).toBe(false);
    }
    expect(openExternal).toHaveBeenCalledTimes(2);
    expect(openExternal).toHaveBeenCalledWith('https://site-a.test/authors/ada-lovelace');
    expect(navigate).not.toHaveBeenCalled();
  });

  it('says "Fact checked by" for everyone when the host does not name an editor', () => {
    const checkers = (STORY.checkers ?? []).map(({ editor: _editor, ...person }) => person);
    render(<SecurityStoryDetailPage initialData={{ ...STORY, checkers }} host={HOST} />);
    expect(screen.getByRole('group', { name: /^Fact checked by: Ada Lovelace/ })).toBeInTheDocument();
    expect(screen.queryByText(/Edited by/)).not.toBeInTheDocument();
  });

  it('opens the window on a site, whose reader may not have the app', () => {
    render(
      <ChatRuntimeContext.Provider value={RUNTIME}>
        <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo AI' } }}>
          <SecurityStoryDetailPage initialData={STORY} host={HOST} />
        </AgentIdentityProvider>
      </ChatRuntimeContext.Provider>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Fix with OpenFrame Mingo AI' }));
    expect(within(screen.getByRole('dialog')).getByText('Try OpenFrame free')).toBeInTheDocument();
  });

  it('states who edited and who fact checked it in a byline under the title, and on its timeline', () => {
    render(
      <SecurityStoryDetailPage initialData={STORY} host={{ ...HOST, factCheckPolicyHref: '/editorial-guidelines' }} />,
    );
    const byline = screen.getByText(bylineText);
    expect(byline).toHaveTextContent(
      'Edited by Ada Lovelace · Fact checked by Lin Chen, on Dec 8, 2026. How we fact check',
    );
    // Several reviewers: each title is in their face's tooltip, not the line.
    expect(
      screen.getByRole('group', { name: 'Edited and fact checked by: Ada Lovelace, Security editor, Lin Chen' }),
    ).toBeInTheDocument();
    expect(within(byline).getAllByRole('link', { name: 'Ada Lovelace' })[0]).toHaveAttribute(
      'href',
      'https://site-a.test/authors/ada-lovelace',
    );
    expect(within(byline).getByRole('link', { name: 'How we fact check' })).toHaveAttribute(
      'href',
      '/editorial-guidelines',
    );
    // A name with no page is said, not linked.
    expect(within(byline).queryByRole('link', { name: 'Lin Chen' })).not.toBeInTheDocument();
    expect(screen.getByText('edited this story')).toBeInTheDocument();
    expect(screen.getByText('fact checked this story')).toBeInTheDocument();
    // Its page on how stories are checked is also in "How this story was made".
    expect(screen.getAllByRole('link', { name: 'How we fact check' })).toHaveLength(2);
  });

  it("names a single person's title after their name", () => {
    const [ada] = STORY.checkers ?? [];
    render(<SecurityStoryDetailPage initialData={{ ...STORY, checkers: [ada] }} host={HOST} />);
    expect(screen.getByText(bylineText)).toHaveTextContent('Edited by Ada Lovelace, Security editor, on Dec 8, 2026.');
  });

  it('says who is and is not affected up front, and never folds the steps', () => {
    render(<SecurityStoryDetailPage initialData={STORY} host={HOST} />);
    expect(screen.getByText('Affected')).toBeInTheDocument();
    expect(screen.getByText(STORY.whoAffected as string)).toBeInTheDocument();
    expect(screen.getByText('Not affected')).toBeInTheDocument();
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
    expect(screen.getByText('Take the server off the internet')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Stories' })).toHaveAttribute('href', '/stories');
  });

  it('says what the fix may disrupt, every row answered, and repeats it in the Fix window', () => {
    render(
      <ChatRuntimeContext.Provider value={RUNTIME}>
        <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
          <SecurityStoryDetailPage initialData={STORY} host={HOST} />
        </AgentIdentityProvider>
      </ChatRuntimeContext.Provider>,
    );
    expect(screen.getByText('Disruption: Medium')).toBeInTheDocument();
    // Once in the cost grid's Cost of fixing it tile, once in the section's table.
    expect(screen.getAllByText('Restarts the computer or server')).toHaveLength(2);
    expect(screen.getByText('About 10 minutes per server')).toBeInTheDocument();
    expect(screen.getByText('Can be undone')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Fix with OpenFrame Mingo' }));
    expect(
      within(screen.getByRole('dialog')).getByText(
        'Before you run: medium disruption, restarts the computer or server, can be undone.',
      ),
    ).toBeInTheDocument();
  });

  it('picks the money figure from the reader revenue band', () => {
    render(<SecurityStoryDetailPage initialData={STORY} host={HOST} />);
    expect(screen.getByText('$142K')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '$50M to $300M a year' }));
    expect(screen.getByText('$374K')).toBeInTheDocument();
  });

  it('draws its loading state while the story is fetched, then the story', async () => {
    fetchMock.mockResolvedValue(new Response(JSON.stringify(STORY), { status: 200 }));
    render(<SecurityStoryDetailPage slug="sharepoint-toolshell" host={HOST} />);
    expect(screen.queryByRole('heading', { level: 1 })).not.toBeInTheDocument();
    expect(screen.queryByText(STORY.title)).not.toBeInTheDocument();
    expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent(STORY.title);
    expect(String(fetchMock.mock.calls[0][0])).toContain('/api/stories/sharepoint-toolshell');
  });

  it('says a withdrawn story is withdrawn', () => {
    render(
      <SecurityStoryDetailPage
        initialData={{ ...STORY, withdrawn: true, correctionNote: 'It was wrong.' }}
        host={HOST}
      />,
    );
    const note = screen.getByRole('note');
    expect(note).toHaveTextContent('Withdrawn.');
    expect(note).toHaveTextContent('This story was wrong and has been withdrawn. It was wrong.');
  });
});

describe('story links', () => {
  it('fills {link}, tags the try-free link with the story, and mails the provider message', () => {
    expect(fillStoryLink('see {link} now', 'https://s.test/x')).toBe('see https://s.test/x now');
    expect(storyTryFreeUrl('https://f.test/download', 'abc', 'site-a')).toBe(
      'https://f.test/download?utm_source=site-a&utm_medium=story&utm_campaign=abc',
    );
    expect(decodeURIComponent(providerMailto(STORY))).toContain(`A problem was reported: ${STORY.url}`);
  });
});
