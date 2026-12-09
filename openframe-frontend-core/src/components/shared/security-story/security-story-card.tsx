'use client';

/**
 * `<SecurityStoryCard>`: one security story in a list (the Latest list, a home section, the recap), in the content card
 * frame it owns, the whole card a link to the story (the lib's ONE content-card link, `useContentCardLink`). Little
 * text: the meta row (the software's logo, the urgency badge, the dates, the sources), the title, and the fix in one
 * line. Fix with OpenFrame Mingo is NOT on a card: it belongs on the story page, after the reader's check.
 *
 * TWO sizes, no other: `featured` (a list's first card) states who it is for and the fix, with a side column of what
 * the story puts at risk and the typical incident cost it cites from the content's lg step, and "Read the story".
 * `compact` is every other card.
 *
 * `<SecurityStoryCardList>` is THE list of story cards: every surface that lists stories mounts it.
 *
 * `loading` (or a page's loading scope) draws each card's own skeleton: the same frame, rows and line boxes.
 */

import Link from '../../../embed-shims/next-link';
import {
  FOCUS_RING_CLASS,
  SECURITY_STORY_LINE_LABELS,
  type SecurityStory,
  type SecurityStoryFigure,
  type SecurityStorySummary,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import {
  CONTENT_CARD_FRAME_CLASS,
  CONTENT_CARD_SKELETON_FRAME_CLASS,
} from '../../chat/entity-cards/content-card-frame';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { InteractiveSkeleton, TextLinesByBreakpointSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { isFigureValue, SecurityStoryFigureTile, SecurityStoryMetaRow } from './security-story-display';

/** The document type a story is, in every registry (cards, routes, chat). */
const LOADING_META = {
  softwareLogo: null,
  urgency: 'watch',
  firstReportedAt: null,
  checkedAt: null,
  postCount: 0,
  linkCount: 0,
} as const;

export interface SecurityStoryCardListProps {
  /** The stories. Not needed while `loading`. */
  stories?: SecurityStorySummary[];
  /** Still read: `skeletonRows` cards draw their skeleton. */
  loading?: boolean;
  /** The cards the list draws while loading: the list's page size or limit. */
  skeletonRows: number;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  /** The first card at the featured size (a list's lead); every other card is compact. */
  featureFirst?: boolean;
  /** The cards sit inside another frame (the recap email): see `SecurityStoryCard`'s `nested`. */
  nested?: boolean;
  className?: string;
}

export const SECURITY_STORY_DOCUMENT_TYPE = 'security_advisory';

/**
 * The card's TWO sizes, ONE copy read by the card and its skeleton, so both are one size at every width:
 * `featured` (a week's lead, the first card of a list) adds, from the content's lg step, a side column with what the
 * story puts at risk and the typical incident cost it cites; `compact` (every other card, the recap email's stories)
 * is the title, the lines and the action. The title is the same at both sizes.
 */
const SIZE = {
  featured: { body: 'flex min-w-0 flex-col p-[var(--spacing-system-mf)]' },
  compact: { body: 'flex min-w-0 flex-col p-[var(--spacing-system-mf)]' },
} as const;
type CardSize = keyof typeof SIZE;
/**
 * ONE title at both sizes, so a story's name looks the same on every surface (a list, About, the recap email). It runs
 * the card's whole column (never balanced into two short lines, which left the column's right half empty); only the
 * fix sentence keeps a reading measure.
 */
const TITLE_CLASS = 'line-clamp-2 text-pretty text-ods-text-primary text-h2';
/** A compact card's one line under its title: the fix, in the body's secondary colour. */
const COMPACT_FIX_CLASS = 'line-clamp-1 text-ods-text-secondary text-h4';
const COMPACT_FIX_LINES = { phone: 1, md: 1, lg: 1 } as const;
const TITLE_LINES = { phone: 2, md: 2, lg: 2 } as const;
const COLUMN_CLASS = 'flex min-w-0 flex-col gap-[var(--spacing-system-sf)]';
const KICKER_CLASS = 'text-ods-text-secondary text-h5';
const BLOCK_CLASS = 'flex min-w-0 flex-col gap-[var(--spacing-system-xsf)]';
/**
 * The card's lines side by side from the content's md step, so the card's width is read, never left empty: "For you
 * if", "Puts at risk" (a compact card's; a featured card states it in its side column) and "The fix", by how many the
 * story has. The fix alone is one column.
 */
const BLOCKS_CLASS: Record<1 | 2, string> = {
  1: 'grid grid-cols-1 gap-[var(--spacing-system-m)]',
  2: 'grid grid-cols-1 gap-[var(--spacing-system-m)] content-md:grid-cols-2',
};
const FIX_ONLY_CLASS = BLOCKS_CLASS[1];
/**
 * A card inside another frame (the recap email's): at every width it draws no frame of its own (never a card in a
 * card), so its text takes the outer frame's whole width; the list parts nested cards with hairlines.
 */
const NESTED_FRAME_CLASS = 'rounded-none border-0 bg-transparent';
const NESTED_BODY_CLASS = 'px-0';
const FOR_YOU_CLASS = 'line-clamp-2 text-ods-text-primary text-h4';
/** The fix sentence runs the card's whole copy column, the title's edge (a reading measure is the story page's). */
const FIX_CLASS = 'line-clamp-2 text-ods-text-primary text-h4';
const FOR_YOU_LINES = { phone: 2, md: 2, lg: 2 } as const;
const FIX_LINES = { phone: 2, md: 2, lg: 2 } as const;
/**
 * The featured card's grid: from the content's lg step the story and its action on the left and the side column
 * beside both; stacked below it in reading order (story, side, action), so the action is always the card's last thing.
 */
const FEATURED_GRID_CLASS =
  'grid grid-cols-1 gap-[var(--spacing-system-m)] content-lg:grid-cols-[minmax(0,1fr)_minmax(0,320px)] content-lg:grid-rows-[auto_1fr]';
const FEATURED_MAIN_CLASS = cn(COLUMN_CLASS, 'content-lg:col-start-1 content-lg:row-start-1');
const FEATURED_ASIDE_CLASS = cn(
  COLUMN_CLASS,
  'border-t border-ods-border pt-[var(--spacing-system-m)]',
  'content-lg:col-start-2 content-lg:row-span-2 content-lg:row-start-1 content-lg:border-l content-lg:border-t-0 content-lg:pl-[var(--spacing-system-m)] content-lg:pt-0',
);
const FEATURED_ACTION_CLASS = 'flex content-lg:col-start-1 content-lg:row-start-2 content-lg:items-end';
const FEATURED_RISK_CLASS = 'line-clamp-3 text-ods-text-primary text-h4';

export interface SecurityStoryCardProps {
  /** The story. Not needed while `loading`. */
  story?: SecurityStorySummary | SecurityStory;
  /** The story is still read: the card draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** The lead's size (a home's week, a list's first card): its side column states what it puts at risk and costs. */
  featured?: boolean;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  /** The card sits inside another frame (the recap email): no frame of its own below the content's md step. */
  nested?: boolean;
  className?: string;
}

export function SecurityStoryCard({
  story,
  loading,
  featured = false,
  basePath = '/stories',
  nested = false,
  className,
}: SecurityStoryCardProps) {
  const frame = cn(nested && NESTED_FRAME_CLASS, className);
  if (useLoadingScope() || loading || !story)
    return <SecurityStoryCardSkeleton featured={featured} nested={nested} className={frame} />;
  return (
    <LoadedSecurityStoryCard story={story} featured={featured} basePath={basePath} nested={nested} className={frame} />
  );
}

/** What a story puts at risk and the typical incident cost it cites (a figure, never a phrase): the featured side. */
function featuredAside(story: SecurityStorySummary): { risk: string | null; cost: SecurityStoryFigure | null } | null {
  const risk = story.atRisk ?? null;
  const cost = story.typicalCost && isFigureValue(story.typicalCost.value) ? story.typicalCost : null;
  return risk || cost ? { risk, cost } : null;
}

/** The featured card's side column: what the story puts at risk, then the typical incident cost with its study. */
function FeaturedAside({ aside }: { aside: NonNullable<ReturnType<typeof featuredAside>> | null }) {
  return (
    <div className={FEATURED_ASIDE_CLASS}>
      {(!aside || aside.risk) && (
        <div className={BLOCK_CLASS}>
          <span className={KICKER_CLASS}>{SECURITY_STORY_LINE_LABELS.atRisk}</span>
          {aside ? (
            <p className={FEATURED_RISK_CLASS}>{aside.risk}</p>
          ) : (
            <TextLinesByBreakpointSkeleton type="h4" lines={FOR_YOU_LINES} />
          )}
        </div>
      )}
      {(!aside || aside.cost) && (
        <SecurityStoryFigureTile
          size="lead"
          caption={SECURITY_STORY_LINE_LABELS.typicalCost}
          figure={aside?.cost}
          loading={!aside}
          inLink
        />
      )}
    </div>
  );
}

/** The card's one action: the button's look on a span (the card is the link), never a second control. */
function ReadAction() {
  return (
    <Button asChild variant="outline" className="w-full content-md:w-auto">
      <span>{SECURITY_STORY_LINE_LABELS.readStory}</span>
    </Button>
  );
}

/** A featured card's lines: who it is for and the fix, side by side (what it puts at risk is in its side column). */
function StoryLines({ story }: { story: SecurityStorySummary }) {
  return (
    <div className={BLOCKS_CLASS[story.forYou ? 2 : 1]}>
      {story.forYou && (
        <div className={BLOCK_CLASS} data-loading-optional>
          <span className={KICKER_CLASS}>{SECURITY_STORY_LINE_LABELS.forYou}</span>
          <p className={FOR_YOU_CLASS}>{story.forYou}</p>
        </div>
      )}
      <div className={BLOCK_CLASS}>
        <span className={KICKER_CLASS}>{SECURITY_STORY_LINE_LABELS.fix}</span>
        {story.fixLine && <p className={FIX_CLASS}>{story.fixLine}</p>}
      </div>
    </div>
  );
}

function LoadedSecurityStoryCard({
  story,
  featured,
  basePath,
  nested,
  className,
}: {
  story: SecurityStorySummary;
  featured: boolean;
  basePath: string;
  nested: boolean;
  className?: string;
}) {
  const link = useContentCardLink({ type: SECURITY_STORY_DOCUMENT_TYPE, slug: story.slug, basePath, url: story.url });
  const size: CardSize = featured ? 'featured' : 'compact';
  const aside = featured ? featuredAside(story) : null;
  const main = (
    <>
      <SecurityStoryMetaRow story={story} />
      <h3 className={TITLE_CLASS}>{story.title}</h3>
      {featured ? <StoryLines story={story} /> : story.fixLine && <p className={COMPACT_FIX_CLASS}>{story.fixLine}</p>}
    </>
  );
  return (
    <Link {...link} className={cn(CONTENT_CARD_FRAME_CLASS, 'block', FOCUS_RING_CLASS, className)}>
      <article className={cn(SIZE[size].body, nested && NESTED_BODY_CLASS)}>
        {aside ? (
          <div className={FEATURED_GRID_CLASS}>
            <div className={FEATURED_MAIN_CLASS}>{main}</div>
            <FeaturedAside aside={aside} />
            <div className={FEATURED_ACTION_CLASS}>
              <ReadAction />
            </div>
          </div>
        ) : (
          <div className={COLUMN_CLASS}>{main}</div>
        )}
      </article>
    </Link>
  );
}

/** The card while its story is read: the same frame, rows and line boxes; a featured card adds its side column. */
function SecurityStoryCardSkeleton({
  featured,
  nested,
  className,
}: {
  featured: boolean;
  nested: boolean;
  className?: string;
}) {
  const size: CardSize = featured ? 'featured' : 'compact';
  const main = (
    <>
      <SecurityStoryMetaRow story={LOADING_META} loading />
      <TextLinesByBreakpointSkeleton type="h2" lines={TITLE_LINES} />
      <div className={FIX_ONLY_CLASS}>
        <div className={BLOCK_CLASS}>
          <span className={KICKER_CLASS}>{SECURITY_STORY_LINE_LABELS.fix}</span>
          <TextLinesByBreakpointSkeleton type="h4" lines={FIX_LINES} />
        </div>
      </div>
    </>
  );
  const action = <InteractiveSkeleton.Button className="w-full content-md:w-36" />;
  return (
    <div className={cn(CONTENT_CARD_SKELETON_FRAME_CLASS, 'block', className)} aria-hidden="true">
      <div className={cn(SIZE[size].body, nested && NESTED_BODY_CLASS)}>
        {featured ? (
          <div className={FEATURED_GRID_CLASS}>
            <div className={FEATURED_MAIN_CLASS}>{main}</div>
            <FeaturedAside aside={null} />
            <div className={FEATURED_ACTION_CLASS}>{action}</div>
          </div>
        ) : (
          <div className={COLUMN_CLASS}>
            <SecurityStoryMetaRow story={LOADING_META} loading />
            <TextLinesByBreakpointSkeleton type="h2" lines={TITLE_LINES} />
            <TextLinesByBreakpointSkeleton type="h4" lines={COMPACT_FIX_LINES} />
          </div>
        )}
      </div>
    </div>
  );
}

/** The meta row's loading form reads no field; it is handed an empty story. */

/** THE list of story cards: one column of framed cards, the gap between them the only divider. */
export function SecurityStoryCardList({
  stories = [],
  loading: loadingProp,
  skeletonRows,
  basePath,
  featureFirst = false,
  nested = false,
  className,
}: SecurityStoryCardListProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const rows: (SecurityStorySummary | undefined)[] = loading
    ? Array.from({ length: skeletonRows }, () => undefined)
    : stories;
  return (
    <ul
      className={cn(
        'flex flex-col',
        nested ? 'divide-y divide-ods-border' : 'gap-[var(--spacing-system-mf)]',
        className,
      )}
    >
      {rows.map((story, i) => (
        <li key={story?.slug ?? i} data-loading-item>
          <SecurityStoryCard
            story={story}
            loading={loading}
            featured={featureFirst && i === 0}
            basePath={basePath}
            nested={nested}
          />
        </li>
      ))}
    </ul>
  );
}
