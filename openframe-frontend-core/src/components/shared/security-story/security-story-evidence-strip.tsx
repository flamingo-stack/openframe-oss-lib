'use client';

/**
 * THE strip of a story's sources ("What people are saying"): the posts and reports behind one story (the story page) or
 * behind the newest stories (a home), as the calm evidence card, on the shared card strip (flamingo's case-study
 * quotes: it drifts on its own and pauses on hover). While the sources are read, the same strip, still, draws each
 * card's own loading form.
 */
import type { SecurityStoryEvidence } from '../../../types/security-story';
import { CardsStrip } from '../../features/cards-strip';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryEvidenceCard } from './security-story-evidence-card';
import type { SecurityStoryEvidenceStory } from './security-story-evidence-story-link';

/** One source in the strip; `story` names the story it is behind when the strip spans several. */
export interface SecurityStoryEvidenceStripItem {
  item: SecurityStoryEvidence;
  story?: SecurityStoryEvidenceStory;
}

/** One card's width, every breakpoint (the managed cell's), so the row drifts at one pace. */
const CARD_WIDTH = 320;
/** A source's text lines on a card (the cards of a row stay one height). */
const TEXT_LINES = 3;
/** The cards the strip draws while its sources are read (a typical count: the strip has no page size). */
const SKELETON_CARDS = 4;

export interface SecurityStoryEvidenceStripProps {
  items: SecurityStoryEvidenceStripItem[];
  /** The strip spans several stories: each card names its story on one line (always true while loading on a home). */ withStory?: boolean;
  loading?: boolean;
  /** The element id (a story page's `[n]` refs scroll to it). */
  id?: string;
  className?: string;
}

export function SecurityStoryEvidenceStrip({
  items,
  withStory = false,
  loading: loadingProp,
  id,
  className,
}: SecurityStoryEvidenceStripProps) {
  const loading = useLoadingScope() || !!loadingProp;
  if (!loading && items.length === 0) return null;
  const skeletonStory = withStory ? { title: '', slug: '', url: '' } : undefined;
  return (
    <div id={id} tabIndex={id ? -1 : undefined} className={className}>
      {/* The shared marquee (children mode, the logo and careers strips' engine): it loops without end once the cards
          overflow, and pauses on a hovered card. */}
      <CardsStrip
        showTitle={false}
        showChevrons={false}
        autoScroll={!loading}
        cardWidthDesktop={CARD_WIDTH}
        cardWidthMobile={CARD_WIDTH}
        skeleton={{
          card: <SecurityStoryEvidenceCard loading story={skeletonStory} textLines={TEXT_LINES} className="h-full" />,
          count: SKELETON_CARDS,
        }}
      >
        {/* Loading, the strip draws its own loading cards as its children: its form never depends on a scope above it. */}
        {loading
          ? Array.from({ length: SKELETON_CARDS }, (_, i) => (
              <SecurityStoryEvidenceCard
                key={i}
                loading
                story={skeletonStory}
                textLines={TEXT_LINES}
                className="h-full"
              />
            ))
          : items.map(row => (
              <SecurityStoryEvidenceCard
                key={`${row.item.url}-${row.item.position}`}
                item={row.item}
                story={row.story}
                textLines={TEXT_LINES}
                className="h-full"
              />
            ))}
      </CardsStrip>
    </div>
  );
}
