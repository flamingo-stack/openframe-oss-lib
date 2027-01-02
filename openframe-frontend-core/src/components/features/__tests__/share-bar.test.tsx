import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { writeClipboard } from '../../../utils/clipboard';
import type { ShareNetwork } from '../../../utils/social-platforms';
import { LoadingWhen } from '../../ui/loading-scope';
import { ShareBar } from '../share-bar';

vi.mock('../../../utils/clipboard', () => ({ writeClipboard: vi.fn(() => Promise.resolve()) }));

const TITLE = 'Is 50% of SharePoint & Teams safe?';
const FEED = { platform: 'rss', label: 'Subscribe to Site Stories (RSS)', href: '/stories/rss.xml' };
/** Rows of `channel_platforms`, as a host hands them over. */
const NETWORKS: ShareNetwork[] = [
  { platform: 'twitter', name: 'X', urlPattern: 'https://twitter.com/intent/tweet?url={url}&text={title}' },
  { platform: 'facebook', name: 'Facebook', urlPattern: 'https://www.facebook.com/sharer/sharer.php?u={url}' },
  { platform: 'linkedin', name: 'LinkedIn', urlPattern: 'https://www.linkedin.com/share?url={url}&title={title}' },
  { platform: 'whatsapp', name: 'WhatsApp', urlPattern: 'https://wa.me/?text={title}%20{url}' },
];
const ADDRESS = 'https://site-a.test/stories/toolshell';

describe('ShareBar', () => {
  const open = vi.fn<typeof window.open>(() => null);
  beforeEach(() => {
    open.mockClear();
    vi.mocked(writeClipboard).mockClear();
    vi.stubGlobal('open', open);
    // The reader came through a partner's link and jumped to the sources.
    vi.stubGlobal('location', new URL(`${ADDRESS}?ref=partner&utm_source=x#story-sources`));
  });
  afterEach(() => void vi.unstubAllGlobals());

  /** What the button opened: the address, read back, and the new tab's features. */
  const opened = (name: string) => {
    fireEvent.click(screen.getByRole('button', { name }));
    const [href, target, features] = open.mock.calls[0];
    expect(target).toBe('_blank');
    expect(features).toBe('noopener,noreferrer');
    return new URL(String(href));
  };

  it('draws the networks in order, then the copy button, then the feed', () => {
    render(<ShareBar title={TITLE} networks={NETWORKS} feed={FEED} />);
    expect(screen.getAllByRole('button').map(b => b.getAttribute('aria-label'))).toEqual([
      'Share on X',
      'Share on Facebook',
      'Share on LinkedIn',
      'Share on WhatsApp',
      'Copy link',
    ]);
    expect(screen.getByRole('link', { name: FEED.label })).toHaveAttribute('href', FEED.href);
  });

  it('draws exactly the host’s networks, in the host’s order, one it has no mark for included', () => {
    const added = { platform: 'new-network', name: 'New Network', urlPattern: 'https://new.test/share?u={url}' };
    const { rerender } = render(<ShareBar title={TITLE} networks={[added, NETWORKS[3]]} />);
    const labels = () => screen.getAllByRole('button').map(b => b.getAttribute('aria-label'));
    expect(labels()).toEqual(['Share on New Network', 'Share on WhatsApp', 'Copy link']);
    expect(opened('Share on New Network').searchParams.get('u')).toBe(ADDRESS);
    rerender(<ShareBar title={TITLE} networks={[]} />);
    expect(labels()).toEqual(['Copy link']);
  });

  it('keeps a title that looks like a slot, or like a replacement pattern, as written', () => {
    const title = 'What {url} and $& do';
    render(<ShareBar title={title} networks={NETWORKS} />);
    expect(opened('Share on X').searchParams.get('text')).toBe(title);
  });

  it('draws no feed where the host has none', () => {
    render(<ShareBar title={TITLE} networks={NETWORKS} />);
    expect(screen.queryByRole('link')).toBeNull();
  });

  it.each([
    ['Share on X', 'twitter.com', { url: ADDRESS, text: TITLE }],
    ['Share on Facebook', 'www.facebook.com', { u: ADDRESS }],
    ['Share on LinkedIn', 'www.linkedin.com', { url: ADDRESS, title: TITLE }],
    ['Share on WhatsApp', 'wa.me', { text: `${TITLE} ${ADDRESS}` }],
  ])('%s opens its form with the page, without the reader’s own query and hash', (name, host, fields) => {
    render(<ShareBar title={TITLE} networks={NETWORKS} />);
    const url = opened(name);
    expect(url.hostname).toBe(host);
    expect(Object.fromEntries(url.searchParams)).toEqual(fields);
  });

  it('hands the form to a host that opens its own tabs', () => {
    const openExternal = vi.fn();
    const runtime = { navigation: { mode: 'embed', openExternal } } as unknown as ChatRuntime;
    render(
      <ChatRuntimeContext.Provider value={runtime}>
        <ShareBar title={TITLE} networks={NETWORKS} />
      </ChatRuntimeContext.Provider>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Share on Facebook' }));
    expect(openExternal).toHaveBeenCalledWith(
      `https://www.facebook.com/sharer/sharer.php?u=${encodeURIComponent(ADDRESS)}`,
    );
    expect(open).not.toHaveBeenCalled();
  });

  it('copies the same address', () => {
    render(<ShareBar title={TITLE} networks={NETWORKS} />);
    fireEvent.click(screen.getByRole('button', { name: 'Copy link' }));
    expect(writeClipboard).toHaveBeenCalledWith(ADDRESS);
  });

  it('is drawn while the page loads, with nothing to press', () => {
    render(
      <LoadingWhen loading>
        <ShareBar title="" networks={NETWORKS} feed={FEED} />
      </LoadingWhen>,
    );
    expect(screen.getAllByRole('button', { hidden: true })).toHaveLength(5);
    expect(screen.queryByRole('button')).toBeNull();
    expect(screen.queryByRole('link')).toBeNull();
  });
});
