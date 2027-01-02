'use client';

/**
 * THE share bar of a public page (a blog post, a security story, a CVE): the networks a reader can send the page to,
 * the copy button, and the page's feed when its host publishes one.
 *
 * What it shares is the page's own address, without its query or hash: a campaign tag or a partner's code in the
 * reader's address is about that reader's visit, and a hash would open the page at a place the sharer happened to be.
 */

import { useChatRuntime } from '../../contexts/chat-runtime-context';
import { useCopyToClipboard } from '../../hooks/use-copy-to-clipboard';
import { cn } from '../../utils/cn';
import type { SocialIconLink } from '../../utils/social-platforms';
import { executeNewTabNavigation } from '../chat/utils/execute-navigation';
import { SocialIconRow } from '../social-icon-row';
import { useLoadingScope } from '../ui/loading-scope';

/** The networks, in the order they are drawn, each with the address that opens its own share form. */
const SHARE_NETWORKS: ReadonlyArray<{
  platform: string;
  label: string;
  shareUrl: (url: string, title: string) => string;
}> = [
  {
    platform: 'x',
    label: 'Share on X',
    shareUrl: (url, title) =>
      `https://twitter.com/intent/tweet?url=${encodeURIComponent(url)}&text=${encodeURIComponent(title)}`,
  },
  {
    // Facebook takes the address alone: it reads the title and the picture from the page.
    platform: 'facebook',
    label: 'Share on Facebook',
    shareUrl: url => `https://www.facebook.com/sharer/sharer.php?u=${encodeURIComponent(url)}`,
  },
  {
    platform: 'linkedin',
    label: 'Share on LinkedIn',
    shareUrl: (url, title) =>
      `https://www.linkedin.com/sharing/share-offsite/?url=${encodeURIComponent(url)}&title=${encodeURIComponent(title)}`,
  },
  {
    // WhatsApp has one field, the message: the title, then the address it draws the preview from.
    platform: 'whatsapp',
    label: 'Share on WhatsApp',
    shareUrl: (url, title) => `https://wa.me/?text=${encodeURIComponent(`${title} ${url}`)}`,
  },
];

export interface ShareBarProps {
  /** What the page is called in a shared message. */
  title: string;
  /** The host's feed of such pages, drawn last: a link, never an action. */
  feed?: SocialIconLink;
  className?: string;
}

/** The page's address as it is shared. Read on the click, so a page that changed its address shares the current one. */
const pageAddress = () => `${window.location.origin}${window.location.pathname}`;

/** In a loading scope the bar is drawn whole and inert: its controls are the page's own, and its room is held. */
export function ShareBar({ title, feed, className }: ShareBarProps) {
  const loading = useLoadingScope();
  const runtime = useChatRuntime();
  const { copy } = useCopyToClipboard({ successTitle: 'Link copied', successDescription: '' });
  const links: SocialIconLink[] = [
    ...SHARE_NETWORKS.map(({ platform, label, shareUrl }) => ({
      platform,
      label,
      onClick: () => executeNewTabNavigation({ runtime, href: shareUrl(pageAddress(), title) }),
    })),
    { platform: 'copy', label: 'Copy link', onClick: () => void copy(pageAddress()) },
    ...(feed ? [feed] : []),
  ];
  return (
    <div
      className={cn('flex items-center gap-[var(--spacing-system-s)]', className)}
      inert={loading || undefined}
      aria-hidden={loading || undefined}
    >
      <span className="mr-[var(--spacing-system-xsf)] hidden text-ods-text-secondary text-h5 md:block">Share</span>
      <SocialIconRow compact links={links} />
    </div>
  );
}
