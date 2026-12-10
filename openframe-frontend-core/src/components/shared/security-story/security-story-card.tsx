'use client';

/**
 * `<SecurityStoryCard>`: one security story in a list (the Latest list, a home section, the recap, About's example), in
 * the content card frame it owns, the whole card a link to the story (the lib's ONE content-card link,
 * `useContentCardLink`). ONE shape, little text: the meta row (the software's logo, the urgency badge, the date), the
 * title (always whole), the fix (whole on a phone, two lines from the content's md step) and where it was reported (`SourcesRow`). Fix with OpenFrame Mingo is NOT on a card: it belongs on the story page, after the
 * reader's check.
 *
 * `<SecurityStoryCardList>` is THE list of story cards: every surface that lists stories mounts it.
 *
 * `loading` (or a page's loading scope) draws each card's own skeleton: the same frame, rows and line boxes.
 */

import Link from '../../../embed-shims/next-link';
import {
  SECURITY_STORY_BASE_PATH,
  SECURITY_STORY_DOCUMENT_TYPE,
  SECURITY_STORY_FIX_LABEL,
  type SecurityStorySummary,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import {
  CONTENT_CARD_FRAME_CLASS,
  CONTENT_CARD_SKELETON_FRAME_CLASS,
} from '../../chat/entity-cards/content-card-frame';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { NAV_FOCUS_CLASS } from '../../navigation/site-nav-link';
import { AvatarStack } from '../../ui/avatar-stack';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryCover } from './security-story-cover';
import { SecurityStoryMetaRow } from './security-story-meta-row';

/** The meta row's loading form reads no field; it is handed an empty story. */
const LOADING_META = {
  softwareLogo: null,
  icon: null,
  coverUrl: null,
  softwareNames: [] as string[],
  title: '',
  urgency: 'watch',
  firstReportedAt: null,
  checkedAt: null,
  postCount: 0,
  linkCount: 0,
} as const;

/**
 * The card's body: the meta row, the title, the fix, and the sources row pinned to the foot (`mt-auto`), so cards of a
 * row (a carousel, the home's stage) end on one line whatever their titles' length.
 */
const BODY_CLASS = 'flex h-full min-w-0 flex-col gap-[var(--spacing-system-sf)]';
/** The card's sizes: one layout, two paddings (a list's card, and the home stage's large one). */
const SIZE_BODY_CLASS: Record<SecurityStoryCardSize, string> = {
  default: 'p-[var(--spacing-system-mf)]',
  large: 'p-[var(--spacing-system-lf)] gap-[var(--spacing-system-mf)]',
};
export type SecurityStoryCardSize = 'default' | 'large';
const SOURCES_ROW_CLASS = 'mt-auto pt-[var(--spacing-system-xsf)]';
/** A large card's key points: the story's first highlights, one line each, between the fix and the sources. */
const LARGE_HIGHLIGHTS = 4;
/** A large card's labelled lines (who it is for, the fix): two lines each. */
/**
 * A text block of a FIXED number of lines (`line-clamp` + `min-h` in lines): the class and the skeleton's line count are
 * read from one number, so a card is one height whatever its story says.
 */
const LINES_CLASS: Record<2 | 3 | 4, string> = {
  2: 'line-clamp-2 min-h-[2lh]',
  3: 'line-clamp-3 min-h-[3lh]',
  4: 'line-clamp-4 min-h-[4lh]',
};
/** Every secondary line of a card (the story's line, a large card's labelled lines and key points): two lines of h4. */
const SECONDARY_LINES = 2;
const SECONDARY_CLASS = cn(LINES_CLASS[SECONDARY_LINES], 'text-ods-text-secondary text-h4');
const FOR_YOU_CLASS = SECONDARY_CLASS;
const HIGHLIGHTS_CLASS =
  'flex list-disc flex-col gap-[var(--spacing-system-xsf)] border-t border-ods-border pl-[var(--spacing-system-l)] pt-[var(--spacing-system-mf)] marker:text-ods-accent';
const HIGHLIGHT_CLASS = SECONDARY_CLASS;
/**
 * Every text block of a card holds a FIXED number of lines (`line-clamp` + `min-h` in lines), so a card is one height
 * whatever its story says: a list is one height loading, loaded and under every filter. The title: the section
 * heading's style, sized so a whole headline fits its lines (a headline is at most 90 characters): a list's card in
 * three lines of h3, the lead card in four lines of h2. A longer one is clipped, whole in its tooltip.
 */
const TITLE: Record<SecurityStoryCardSize, { type: 'h2' | 'h3'; lines: 3 | 4 }> = {
  default: { type: 'h3', lines: 3 },
  large: { type: 'h2', lines: 4 },
};
const TITLE_TYPE_CLASS = { h2: 'text-h2', h3: 'text-h3' } as const;
const titleClass = (size: SecurityStoryCardSize) =>
  cn(LINES_CLASS[TITLE[size].lines], 'text-pretty text-ods-text-primary', TITLE_TYPE_CLASS[TITLE[size].type]);
/** The story's line, in the body's secondary colour under the title: two lines. */
const FIX_CLASS = SECONDARY_CLASS;
/**
 * A card inside another frame (the recap email's): at every width it draws no frame of its own (never a card in a
 * card), so its text takes the outer frame's whole width; the list parts nested cards with hairlines.
 */
const NESTED_FRAME_CLASS = 'rounded-none border-0 bg-transparent';
const NESTED_BODY_CLASS = 'px-0';

export interface SecurityStoryCardProps {
  /** The story. Not needed while `loading`. */
  story?: SecurityStorySummary;
  /** The story is still read: the card draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  /** The card sits inside another frame (the recap email): no frame of its own at any width. */
  nested?: boolean;
  /** `large`: the home stage's card, the same layout with more room. */
  size?: SecurityStoryCardSize;
  /** Show the story's cover across the card's top (a grid's cards; never a nested card). */
  cover?: boolean;
  /** The cover is the page's largest paint: fetched first (see `SecurityStoryCover`). */
  coverPriority?: boolean;
  className?: string;
}

export function SecurityStoryCard({
  story,
  loading,
  basePath = SECURITY_STORY_BASE_PATH,
  nested = false,
  size = 'default',
  cover = false,
  coverPriority = false,
  className,
}: SecurityStoryCardProps) {
  const frame = cn(nested && NESTED_FRAME_CLASS, 'overflow-hidden', className);
  const coverVariant = cover && !nested ? (size === 'large' ? 'lead' : 'card') : null;
  if (useLoadingScope() || loading || !story)
    return <SecurityStoryCardSkeleton nested={nested} size={size} cover={coverVariant} className={frame} />;
  return (
    <LoadedSecurityStoryCard
      story={story}
      basePath={basePath}
      nested={nested}
      size={size}
      cover={coverVariant}
      coverPriority={coverPriority}
      className={frame}
    />
  );
}

function LoadedSecurityStoryCard({
  story,
  basePath,
  nested,
  size,
  cover,
  coverPriority,
  className,
}: {
  story: SecurityStorySummary;
  basePath: string;
  nested: boolean;
  size: SecurityStoryCardSize;
  cover: 'card' | 'lead' | null;
  coverPriority: boolean;
  className?: string;
}) {
  const link = useContentCardLink({ type: SECURITY_STORY_DOCUMENT_TYPE, slug: story.slug, basePath, url: story.url });
  return (
    <Link {...link} className={cn(CONTENT_CARD_FRAME_CLASS, 'flex flex-col', NAV_FOCUS_CLASS, className)}>
      {cover && <SecurityStoryCover story={story} variant={cover} priority={coverPriority} className="shrink-0" />}
      <article className={cn(BODY_CLASS, SIZE_BODY_CLASS[size], nested && NESTED_BODY_CLASS)}>
        <SecurityStoryMetaRow story={story} compact />
        <h3 className={titleClass(size)} title={story.title}>
          {story.title}
        </h3>
        {/* What it means: the story's own line (a fix line nearly always opens "Ask your IT provider"); the fix where none. */}
        <p className={FIX_CLASS}>{story.subtitle ?? story.fixLine}</p>
        {/* A large card's lines are always drawn, empty when the story has no such line, so its height never changes. */}
        {size === 'large' && (
          <p className={FOR_YOU_CLASS}>
            {story.forYou && (
              <>
                <span className="text-ods-text-primary">For you if </span>
                {story.forYou}
              </>
            )}
          </p>
        )}
        {size === 'large' && (
          <p className={FOR_YOU_CLASS}>
            {story.subtitle && story.fixLine && (
              <>
                <span className="text-ods-text-primary">{SECURITY_STORY_FIX_LABEL}: </span>
                {story.fixLine}
              </>
            )}
          </p>
        )}
        {size === 'large' && (
          <ul className={HIGHLIGHTS_CLASS}>
            {Array.from({ length: LARGE_HIGHLIGHTS }, (_, i) => story.highlights[i]).map((h, i) => (
              <li key={i} className={cn(HIGHLIGHT_CLASS, !h && 'invisible')} aria-hidden={h ? undefined : true}>
                {h?.text}
              </li>
            ))}
          </ul>
        )}
        <div className={SOURCES_ROW_CLASS}>
          <SourcesRow story={story} />
        </div>
      </article>
    </Link>
  );
}

/** How many sources a card pictures before its "+N" circle. */
const SOURCES_FACES = 4;

/**
 * Where the story was reported: the sources' pictures (the shared avatar stack: an author's X avatar, a publisher's
 * site icon) and the first two names. Every published story has a source, so the row is always drawn.
 */
function SourcesRow({
  story,
  loading,
}: {
  story?: Pick<SecurityStorySummary, 'sources' | 'postCount' | 'linkCount'>;
  loading?: boolean;
}) {
  const sources = story?.sources ?? [];
  const total = story ? story.postCount + story.linkCount : 0;
  const named = sources.slice(0, 2).map(s => s.name);
  const more = Math.max(total - named.length, 0);
  return (
    <div className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
      <AvatarStack people={sources} total={total} max={SOURCES_FACES} size="xs" label="Sources" loading={loading} />
      {loading ? (
        <TextLineSkeleton type="h6" className="w-40" />
      ) : (
        <span className="min-w-0 truncate text-ods-text-secondary text-h6">
          {named.join(', ')}
          {more > 0 ? ` and ${more} more` : ''}
        </span>
      )}
    </div>
  );
}

/** The card while its story is read: the same frame, rows and line boxes. */
function SecurityStoryCardSkeleton({
  nested,
  size,
  cover,
  className,
}: {
  nested: boolean;
  size: SecurityStoryCardSize;
  cover: 'card' | 'lead' | null;
  className?: string;
}) {
  return (
    <div className={cn(CONTENT_CARD_SKELETON_FRAME_CLASS, 'flex flex-col', className)} aria-hidden="true">
      {cover && <SecurityStoryCover loading variant={cover} className="shrink-0" />}
      <div className={cn(BODY_CLASS, SIZE_BODY_CLASS[size], nested && NESTED_BODY_CLASS)}>
        <SecurityStoryMetaRow story={LOADING_META} loading compact />
        <TextLineSkeleton type={TITLE[size].type} lines={TITLE[size].lines} className="w-full" />
        <TextLineSkeleton type="h4" lines={SECONDARY_LINES} className="w-full" />
        {size === 'large' && (
          <>
            <TextLineSkeleton type="h4" lines={SECONDARY_LINES} className="w-full" />
            <TextLineSkeleton type="h4" lines={SECONDARY_LINES} className="w-full" />
          </>
        )}
        {size === 'large' && (
          <div className={HIGHLIGHTS_CLASS}>
            {Array.from({ length: LARGE_HIGHLIGHTS }, (_, i) => (
              <TextLineSkeleton key={i} type="h4" lines={SECONDARY_LINES} className="w-full" />
            ))}
          </div>
        )}
        <div className={SOURCES_ROW_CLASS}>
          <SourcesRow loading />
        </div>
      </div>
    </div>
  );
}

export interface SecurityStoryCardListProps {
  /** The stories. Not needed while `loading`. */
  stories?: SecurityStorySummary[];
  /** Still read: `skeletonRows` cards draw their skeleton. */
  loading?: boolean;
  /** The cards the list draws while loading: the list's page size or limit. */
  skeletonRows: number;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  /** The cards sit inside another frame (the recap email): see `SecurityStoryCard`'s `nested`. */
  nested?: boolean;
  className?: string;
}

/** THE list of story cards: one column of framed cards, the gap between them the only divider. */
export function SecurityStoryCardList({
  stories = [],
  loading: loadingProp,
  skeletonRows,
  basePath,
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
          <SecurityStoryCard story={story} loading={loading} basePath={basePath} nested={nested} />
        </li>
      ))}
    </ul>
  );
}

/** THE story grid: one large card over two rows, the rest at the default size, every row at least one card's height. */
const STORY_GRID_CLASS =
  'grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-2 content-lg:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)_minmax(0,1fr)] content-lg:auto-rows-[minmax(340px,auto)]';
/** The first story's cell: both rows on a wide screen, the whole first row on a tablet. */
const STORY_GRID_LEAD_CLASS = 'content-md:col-span-2 content-lg:col-span-1 content-lg:row-span-2';

export interface SecurityStoryGridProps {
  stories?: SecurityStorySummary[];
  loading?: boolean;
  /** The cells drawn while loading (the page size, or a section's limit). */
  skeletonCount: number;
  /**
   * Keep the height of this many cards when fewer are shown (a filtered page): the missing cells are drawn as
   * invisible card boxes, so a list is one height loading, loaded and filtered, at every width.
   */
  reserveSlots?: number;
  /** The lead card's cover is the page's largest paint (a list that opens the page): fetched first. Default off. */
  priorityCover?: boolean;
  basePath?: string;
  className?: string;
}

/**
 * THE grid of story cards (a home page's latest stories, the full list): the first story large over two rows, the
 * others beside and under it. One height loading and loaded: while loading it draws `skeletonCount` cards' own skeletons.
 */
export function SecurityStoryGrid({
  stories = [],
  loading: loadingProp,
  skeletonCount,
  reserveSlots = 0,
  priorityCover = false,
  basePath,
  className,
}: SecurityStoryGridProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const cells: (SecurityStorySummary | undefined)[] = loading
    ? Array.from({ length: skeletonCount }, () => undefined)
    : stories;
  const fillers = Math.max(0, reserveSlots - cells.length);
  return (
    <ul className={cn(STORY_GRID_CLASS, className)}>
      {cells.map((story, i) => (
        <li
          key={story?.slug ?? `story-${i}`}
          data-loading-item
          className={cn('flex', i === 0 && STORY_GRID_LEAD_CLASS)}
        >
          <SecurityStoryCard
            story={story}
            loading={loading}
            size={i === 0 ? 'large' : 'default'}
            cover
            coverPriority={priorityCover && i === 0}
            basePath={basePath}
            className="h-full w-full"
          />
        </li>
      ))}
      {/* Room kept for the cards a filtered page does not have: invisible, out of the reading order. */}
      {Array.from({ length: fillers }, (_, i) => {
        const lead = cells.length + i === 0;
        return (
          <li key={`slot-${i}`} aria-hidden="true" className={cn('invisible flex', lead && STORY_GRID_LEAD_CLASS)}>
            <SecurityStoryCard loading cover size={lead ? 'large' : 'default'} className="h-full w-full" />
          </li>
        );
      })}
    </ul>
  );
}
