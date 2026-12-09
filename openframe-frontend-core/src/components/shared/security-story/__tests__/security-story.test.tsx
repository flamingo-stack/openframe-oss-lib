import { fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { LoadingScope } from '../../../ui/loading-scope';
import { SecurityStoryCard } from '../security-story-card';
import { SecurityStoryDetailPage } from '../security-story-detail-page';
import { fillStoryLink, providerMailto, storyTryFreeUrl } from '../security-story-links';
import { STORY } from './fixtures';

const HOST = { downloadUrl: 'https://f.test/download', sourceTag: 'site-a' };

const fetchMock = vi.fn<typeof fetch>();
beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

describe('SecurityStoryCard', () => {
  it('links to the story and shows its urgency in words, who it is for, the fix, its sources and its one action', () => {
    render(<SecurityStoryCard story={STORY} />);
    const link = screen.getByRole('link');
    expect(link).toHaveAttribute('href', '/stories/sharepoint-toolshell');
    expect(within(link).getByText('Act today')).toBeInTheDocument();
    expect(within(link).queryByText('Steady')).not.toBeInTheDocument();
    expect(within(link).getByText(/First reported Jul 20, 2025/)).toBeInTheDocument();
    expect(within(link).getByRole('heading', { name: STORY.title })).toBeInTheDocument();
    expect(within(link).getByText('For you if')).toBeInTheDocument();
    expect(within(link).getByText('The fix')).toBeInTheDocument();
    expect(within(link).getByText(/3 sources/)).toBeInTheDocument();
    // The card is the link: its action is drawn inside it, never a second control; Mingo is not on a card.
    expect(within(link).getByText('Read the story')).toBeInTheDocument();
    expect(within(link).queryByRole('button')).not.toBeInTheDocument();
    expect(within(link).queryByText('Fix with OpenFrame Mingo')).not.toBeInTheDocument();
  });

  it("draws the same fields at the featured size (the highlights are the story page's)", () => {
    render(<SecurityStoryCard story={STORY} featured />);
    expect(within(screen.getByRole('link')).queryAllByRole('listitem').length).toBe(0);
    expect(within(screen.getByRole('link')).getByText('For you if')).toBeInTheDocument();
  });

  it('draws the fix alone when the story has no "For you if" line', () => {
    render(<SecurityStoryCard story={{ ...STORY, forYou: null }} />);
    expect(within(screen.getByRole('link')).queryByText('For you if')).not.toBeInTheDocument();
    expect(within(screen.getByRole('link')).getByText('The fix')).toBeInTheDocument();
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
  it('renders a seeded story without a request, sections in order', () => {
    render(<SecurityStoryDetailPage initialData={STORY} {...HOST} />);
    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(STORY.title);
    expect(screen.getByText(/Install Microsoft's July 2025 SharePoint update/)).toBeInTheDocument();
    const headings = screen.getAllByRole('heading', { level: 2 }).map(h => h.textContent);
    expect(headings).toEqual([
      'Does this affect you?',
      'What happened.',
      'What it could cost a company like yours.',
      'What to do.',
      'Details.',
    ]);
    const folded = ['What Mingo will do', 'Messages ready to send', 'Related software', 'What people are saying'];
    for (const name of folded) expect(screen.getByRole('button', { name })).toBeInTheDocument();
    // The action rail: before an answer the steps by email lead, and Mingo waits as the outline action.
    const rail = within(screen.getByRole('complementary', { name: 'What to do now' }));
    expect(rail.getByRole('button', { name: 'Fix with OpenFrame Mingo' })).toBeInTheDocument();
    expect(rail.getByRole('link', { name: 'Email these steps to my IT person' })).toBeInTheDocument();
    // The provider message's {link} is the story's own address.
    fireEvent.click(screen.getByRole('button', { name: 'Messages ready to send' }));
    expect(screen.getByText(`A problem was reported: ${STORY.url}. Can you check?`)).toBeInTheDocument();
  });

  it('folds the steps and messages for a "not affected" answer, and shows them again on request', () => {
    render(<SecurityStoryDetailPage initialData={STORY} {...HOST} />);
    fireEvent.click(screen.getByRole('radio', { name: 'No' }));
    expect(screen.getByText('You are not affected. Nothing to do.')).toBeInTheDocument();
    expect(screen.queryByText('Take the server off the internet')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Messages ready to send' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Show them anyway' }));
    expect(screen.getByText('Take the server off the internet')).toBeInTheDocument();
  });

  it('opens with the check: the title, then "Does this affect you?" before what happened', () => {
    render(<SecurityStoryDetailPage initialData={STORY} {...HOST} />);
    const check = screen.getByRole('heading', { name: 'Does this affect you?' });
    const happened = screen.getByRole('heading', { name: 'What happened.' });
    expect(check.compareDocumentPosition(happened) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // Who is affected explains the verdict: shown once the reader answers. The breadcrumb names the software.
    expect(screen.queryByText('Affects')).not.toBeInTheDocument();
    expect(screen.getByText('SharePoint Server')).toBeInTheDocument();
  });

  it('explains the verdict with who is or is not affected, after an answer', () => {
    render(<SecurityStoryDetailPage initialData={STORY} {...HOST} />);
    fireEvent.click(screen.getByRole('radio', { name: 'No' }));
    expect(screen.getByText('Not affected')).toBeInTheDocument();
    expect(screen.queryByText('Affects')).not.toBeInTheDocument();
  });

  it('picks the money figure from the reader revenue band', () => {
    render(<SecurityStoryDetailPage initialData={STORY} {...HOST} />);
    expect(screen.getByText('$142,000')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '$50M to $300M a year' }));
    expect(screen.getByText('$374,000')).toBeInTheDocument();
  });

  it('draws its loading state while the story is fetched, then the story', async () => {
    fetchMock.mockResolvedValue(new Response(JSON.stringify(STORY), { status: 200 }));
    render(<SecurityStoryDetailPage slug="sharepoint-toolshell" {...HOST} />);
    expect(screen.queryByRole('heading', { level: 1 })).not.toBeInTheDocument();
    expect(screen.queryByText(STORY.title)).not.toBeInTheDocument();
    expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent(STORY.title);
    expect(String(fetchMock.mock.calls[0][0])).toContain('/api/stories/sharepoint-toolshell');
  });

  it('says a withdrawn story is withdrawn', () => {
    render(
      <SecurityStoryDetailPage
        initialData={{ ...STORY, withdrawn: true, correctionNote: 'It was wrong.' }}
        {...HOST}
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
