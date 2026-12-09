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

/** One source in the strip; `story` names the story it is behind when the strip spans several. */
export interface SecurityStoryEvidenceStripItem {
  item: SecurityStoryEvidence;
  story?: { title: string; url: string };
}

/** One card: a fixed width, so the row drifts at one pace. */
const CARD_CLASS = 'w-[320px] shrink-0';
/** A source's text lines on a card (the cards of a row stay one height). */
const TEXT_LINES = 3;
/** The cards the strip draws while its sources are read (a typical count: the strip has no page size). */
const SKELETON_CARDS = 4;

export interface SecurityStoryEvidenceStripProps {
  items: SecurityStoryEvidenceStripItem[];
  /** The strip spans several stories: each card names its story on one line (always true while loading on a home). */
  withStory?: boolean;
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
  const rows: (SecurityStoryEvidenceStripItem | undefined)[] = loading
    ? Array.from({ length: SKELETON_CARDS }, () => undefined)
    : items;
  return (
    <div id={id} tabIndex={id ? -1 : undefined} className={className}>
      <CardsStrip
        showTitle={false}
        showChevrons={false}
        autoScroll={!loading}
        items={rows}
        itemKey={(row, i) => (row ? `${row.item.url}-${row.item.position}` : `source-${i}`)}
        renderCard={(row, ctx) => (
          <div
            key={ctx.cardKey}
            aria-hidden={ctx.isClone || undefined}
            onPointerEnter={ctx.isTouch ? undefined : () => ctx.onActivate(ctx.cardKey)}
            onPointerLeave={ctx.isTouch ? undefined : () => ctx.onDeactivate(ctx.cardKey)}
            className={CARD_CLASS}
          >
            <SecurityStoryEvidenceCard
              item={row?.item}
              story={row ? row.story : withStory ? { title: '', url: '' } : undefined}
              loading={!row}
              textLines={TEXT_LINES}
              className="h-full"
            />
          </div>
        )}
      />
    </div>
  );
}
