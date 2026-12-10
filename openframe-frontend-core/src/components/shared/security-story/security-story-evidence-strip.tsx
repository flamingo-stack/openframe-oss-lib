'use client';

/**
 * THE strip of a story's sources ("What people are saying"): the posts and reports behind one story (the story page) or
 * behind the newest stories (a home). It is the case studies' quote strip (`QuoteCardsStrip`, flamingo.run's hero
 * quotes), never a strip of its own: each source is one quote card (what was said, who said it with their picture),
 * drifting without end and pausing on a hovered card. A card opens the story it is behind (through the host's content
 * link rule, so it stays on the site), or on the story's own page the source itself.
 */
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import {
  SECURITY_STORY_DOCUMENT_TYPE,
  SECURITY_STORY_BASE_PATH,
  SECURITY_STORY_POST_ROLE_LABELS,
  type SecurityStoryEvidence,
} from '../../../types/security-story';
import { resolveContentHref } from '../../../utils/content-href';
import { normalizeDomain } from '../../../utils/generic-domain-utils';
import { type QuoteCard, QuoteCardsStrip } from '../../case-studies/quote-cards-strip';

/** The story a source is behind, linked through the host's content link rule, like every story card. */
export interface SecurityStoryEvidenceStory {
  title: string;
  slug: string;
  url: string;
}

/** One source in the strip; `story` names the story it is behind when the strip spans several. */
export interface SecurityStoryEvidenceStripItem {
  item: SecurityStoryEvidence;
  story?: SecurityStoryEvidenceStory;
}

/** The quote cards the strip draws while its sources are read (a typical count: the strip has no page size). */
const SKELETON_CARDS = 4;
/** A quote is one line: the text is cut at a word near this many characters. */
const QUOTE_MAX_CHARS = 90;

/** What was said, as one quote line: links and line breaks left out, cut at a word. */
function quoteLine(text: string): string {
  const flat = text
    .replace(/https?:\/\/\S+/g, '')
    .replace(/\s+/g, ' ')
    .trim();
  if (flat.length <= QUOTE_MAX_CHARS) return flat;
  const cut = flat.slice(0, QUOTE_MAX_CHARS);
  return `${cut.slice(0, Math.max(cut.lastIndexOf(' '), QUOTE_MAX_CHARS - 20)).trimEnd()}…`;
}

export interface SecurityStoryEvidenceStripProps {
  items: SecurityStoryEvidenceStripItem[];
  loading?: boolean;
  /** The element id (a story page's `[n]` refs scroll to it). */
  id?: string;
  className?: string;
}

export function SecurityStoryEvidenceStrip({ items, loading, id, className }: SecurityStoryEvidenceStripProps) {
  const runtime = useChatRuntime();
  const quotes: QuoteCard[] = items.map(({ item, story }) => {
    const who = item.authorName ?? item.publisher ?? (normalizeDomain(item.url) || item.url);
    const about = story?.title ?? (item.role ? SECURITY_STORY_POST_ROLE_LABELS[item.role] : null);
    return {
      key: `${item.url}-${item.position}`,
      text: quoteLine(item.text ?? item.title ?? ''),
      attribution: about ? `${who} · ${about}` : who,
      logoUrl: item.avatarUrl,
      href: story
        ? resolveContentHref(runtime?.composeContentUrl, {
            type: SECURITY_STORY_DOCUMENT_TYPE,
            slug: story.slug,
            basePath: SECURITY_STORY_BASE_PATH,
            url: story.url,
          }).href
        : item.url,
    };
  });
  return (
    <div id={id} tabIndex={id ? -1 : undefined} className={className}>
      <QuoteCardsStrip quotes={quotes} loading={loading} skeletonCount={SKELETON_CARDS} />
    </div>
  );
}
