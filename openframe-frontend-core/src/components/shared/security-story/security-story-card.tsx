'use client';

/**
 * `<SecurityStoryCard>`: one security story in a list (the Latest list, a home section, the recap, About's example), in
 * the content card frame it owns, the whole card a link to the story (the lib's ONE content-card link,
 * `useContentCardLink`). ONE shape, little text: the meta row (the software's logo, the urgency badge, the date), the
 * title (always whole), the fix (whole on a phone, two lines from the content's md step) and where it was reported (`SourcesRow`). Fix with OpenFrame Mingo is NOT on a card: it belongs on the story page, after the
 * reader's check.
 *
 * `<SecurityStoryCardList>` is THE list of story cards: every surface that lists stories mounts it. Its `digest` size
 * is the email's row (the recap): the urgency, the headline, one line of what it means and one line of the fix.
 *
 * `loading` (or a page's loading scope) draws each card's own skeleton: the same frame, rows and line boxes.
 */

import type { ReactNode } from 'react';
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
/** The card's sizes: one layout, three paddings (a list's card, the home stage's large one, an email's row). */
const SIZE_BODY_CLASS: Record<SecurityStoryCardSize, string> = {
  default: 'p-[var(--spacing-system-mf)]',
  large: 'p-[var(--spacing-system-lf)] gap-[var(--spacing-system-mf)]',
  digest: 'p-[var(--spacing-system-mf)] gap-[var(--spacing-system-xsf)]',
};
/**
 * `default`: a list's card. `large`: the home stage's card, the same layout with more room and the story's key points.
 * `digest`: an email digest's row (the recap): the meta row, the headline, ONE line of what it means and ONE line of
 * the fix, no sources row and never a cover, so a week's stories read as a short list.
 */
export type SecurityStoryCardSize = 'default' | 'large' | 'digest';
const SOURCES_ROW_CLASS = 'mt-auto pt-[var(--spacing-system-xsf)]';
/**
 * A large card's key points: the story's highlights (every story carries three), two lines at most each, between the
 * fix and the sources.
 */
const LARGE_HIGHLIGHTS = 3;
/**
 * A text block of a FIXED number of lines (`line-clamp` + `min-h` in lines): the class and the skeleton's line count are
 * read from one number, so a card is one height whatever its story says.
 */
const LINES_CLASS: Record<2 | 3 | 4, string> = {
  2: 'line-clamp-2 min-h-[2lh]',
  3: 'line-clamp-3 min-h-[3lh]',
  4: 'line-clamp-4 min-h-[4lh]',
};
/** Every secondary line of a large card (the story's line, its labelled lines and key points): two lines of h4. */
const SECONDARY_LINES = 2;
const SECONDARY_CLASS = cn(LINES_CLASS[SECONDARY_LINES], 'text-ods-text-secondary text-h4');
const FOR_YOU_CLASS = SECONDARY_CLASS;
/**
 * The story's line on a list's card: four lines, so a card of the grid (whose row is as tall as the lead card's half)
 * is filled with what the story means rather than empty room. The large card keeps two: it has its labelled lines and
 * key points under it.
 */
const DESCRIPTION_LINES: Record<Exclude<SecurityStoryCardSize, 'digest'>, 2 | 4> = {
  default: 4,
  large: SECONDARY_LINES,
};
/** The key points' rule above them, and the list: real bullets (`list-disc`, the story page's own highlights' form). */
const HIGHLIGHTS_FRAME_CLASS = 'border-t border-ods-border pt-[var(--spacing-system-mf)]';
/**
 * The list keeps the room of `LARGE_HIGHLIGHTS` points of `SECONDARY_LINES` lines (6 lines and 2 gaps, written as a
 * literal: a class built at runtime emits no CSS), so the card is one height whatever its points say, while each point
 * takes only its own lines and the gaps between points are even.
 */
const HIGHLIGHTS_CLASS =
  'flex min-h-[calc(6lh_+_2_*_var(--spacing-system-xsf))] list-disc flex-col gap-[var(--spacing-system-xsf)] pl-[var(--spacing-system-l)] text-ods-text-secondary text-h4 marker:text-ods-accent';
/** A point's text: clamped inside the list item, so the item stays a `list-item` and keeps its bullet. */
const HIGHLIGHT_TEXT_CLASS = 'line-clamp-2';
/**
 * Every text block of a card holds a FIXED number of lines (`line-clamp` + `min-h` in lines), so a card is one height
 * whatever its story says: a list is one height loading, loaded and under every filter. The title: the section
 * heading's style, sized so a whole headline fits its lines (a headline is at most 90 characters): a list's card in
 * three lines of h3, the lead card in four lines of h2. A longer one is clipped, whole in its tooltip.
 */
const TITLE: Record<Exclude<SecurityStoryCardSize, 'digest'>, { type: 'h2' | 'h3'; lines: 3 | 4 }> = {
  default: { type: 'h3', lines: 3 },
  large: { type: 'h2', lines: 4 },
};
const TITLE_TYPE_CLASS = { h2: 'text-h2', h3: 'text-h3' } as const;
const titleClass = (size: Exclude<SecurityStoryCardSize, 'digest'>) =>
  cn(LINES_CLASS[TITLE[size].lines], 'text-pretty text-ods-text-primary', TITLE_TYPE_CLASS[TITLE[size].type]);
/** The story's line, in the body's secondary colour under the title (`DESCRIPTION_LINES`). */
const fixClass = (size: Exclude<SecurityStoryCardSize, 'digest'>) =>
  cn(LINES_CLASS[DESCRIPTION_LINES[size]], 'text-ods-text-secondary text-h4');
/**
 * A digest row's text: the headline in three lines on a phone and two from the content's md step, and each of its two
 * lines (what it means, the fix) in two lines on a phone and one from md, the whole text in its tooltip. Its skeleton
 * draws the same counts per step (`DigestSkeletonLines`).
 */
const DIGEST_TITLE_CLASS =
  'line-clamp-3 min-h-[3lh] content-md:line-clamp-2 content-md:min-h-[2lh] text-pretty text-ods-text-primary text-h3';
const DIGEST_LINE_CLASS =
  'line-clamp-2 min-h-[2lh] content-md:line-clamp-1 content-md:min-h-[1lh] text-ods-text-secondary text-h4';

export interface SecurityStoryCardProps {
  /** The story. Not needed while `loading`. */
  story?: SecurityStorySummary;
  /** The story is still read: the card draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  /** See `SecurityStoryCardSize`. */
  size?: SecurityStoryCardSize;
  /**
   * Show the story's cover (a grid's cards; never a digest row): beside the title on a large card, as a small square at
   * the end of the meta row otherwise (`CardHead`). It never sits under text and adds no height.
   */
  cover?: boolean;
  /** The cover is the page's largest paint: fetched first (see `SecurityStoryCover`). */
  coverPriority?: boolean;
  className?: string;
}

export function SecurityStoryCard({
  story,
  loading,
  basePath = SECURITY_STORY_BASE_PATH,
  size = 'default',
  cover = false,
  coverPriority = false,
  className,
}: SecurityStoryCardProps) {
  const frame = cn('overflow-hidden', className);
  const withCover = cover && size !== 'digest';
  if (useLoadingScope() || loading || !story)
    return <SecurityStoryCardSkeleton size={size} cover={withCover} className={frame} />;
  return (
    <LoadedSecurityStoryCard
      story={story}
      basePath={basePath}
      size={size}
      cover={withCover}
      coverPriority={coverPriority}
      className={frame}
    />
  );
}

function LoadedSecurityStoryCard({
  story,
  basePath,
  size,
  cover,
  coverPriority,
  className,
}: {
  story: SecurityStorySummary;
  basePath: string;
  size: SecurityStoryCardSize;
  cover: boolean;
  coverPriority: boolean;
  className?: string;
}) {
  const link = useContentCardLink({ type: SECURITY_STORY_DOCUMENT_TYPE, slug: story.slug, basePath, url: story.url });
  return (
    <Link {...link} className={cn(CONTENT_CARD_FRAME_CLASS, 'flex flex-col', NAV_FOCUS_CLASS, className)}>
      <article className={cn('@container', BODY_CLASS, SIZE_BODY_CLASS[size])}>
        <CardHead size={size} cover={cover && story} coverPriority={coverPriority}>
          <SecurityStoryMetaRow story={story} compact />
          <h3 className={size === 'digest' ? DIGEST_TITLE_CLASS : titleClass(size)} title={story.title}>
            {story.title}
          </h3>
        </CardHead>
        {size === 'digest' ? (
          <DigestLines story={story} />
        ) : (
          // What it means: the story's own line (a fix line nearly always opens "Ask your IT provider"); the fix where none.
          <p className={fixClass(size)}>{story.subtitle ?? story.fixLine}</p>
        )}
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
          <div className={HIGHLIGHTS_FRAME_CLASS}>
            <ul className={HIGHLIGHTS_CLASS}>
              {story.highlights.slice(0, LARGE_HIGHLIGHTS).map((h, i) => (
                <li key={i}>
                  <span className={HIGHLIGHT_TEXT_CLASS}>{h.text}</span>
                </li>
              ))}
            </ul>
          </div>
        )}
        {size !== 'digest' && (
          <SourcesFoot cover={size === 'default' && cover ? story : null}>
            <SourcesRow story={story} />
          </SourcesFoot>
        )}
      </article>
    </Link>
  );
}

/**
 * The card's head: the meta row and the title, with the story's cover placed where it never meets text and adds no
 * height. A large card at least 440px wide inside (a container query on the card's body: the card's own width, not the
 * window's, decides, since a grid's lead card is narrow on a laptop) draws it in a column beside the title (the title
 * takes the start column, its four reserved lines unchanged, the cover vertically centred on them); every other card,
 * and a narrower large card, draws it as a small square at the end of the meta row, inside the row's own height. Below
 * 440px the title's column would be too narrow for a 90-character headline in four lines of h2. Loading draws the same
 * boxes (`SecurityStoryCover`'s loading form), so the head is one height and one layout loading and loaded.
 */
const HEAD_ROW_CLASS = 'flex items-center justify-between gap-[var(--spacing-system-sf)]';
const HEAD_COLUMNS_CLASS =
  'grid items-center gap-[var(--spacing-system-mf)] @[440px]:grid-cols-[minmax(0,1fr)_minmax(0,25%)]';

function CardHead({
  size,
  cover,
  coverPriority = false,
  loading = false,
  children: [metaRow, title],
}: {
  size: SecurityStoryCardSize;
  /** The story whose cover is shown (`true` while loading), or nothing for a card without one. */
  cover: SecurityStorySummary | boolean | null | undefined;
  coverPriority?: boolean;
  loading?: boolean;
  children: [ReactNode, ReactNode];
}) {
  // Only a large card draws its picture in its head; a list card draws it at its bottom right (`SourcesFoot`).
  if (!cover || size !== 'large')
    return (
      <>
        {metaRow}
        {title}
      </>
    );
  const story = typeof cover === 'object' ? cover : null;
  return (
    <>
      <div className={HEAD_ROW_CLASS}>
        {metaRow}
        <SecurityStoryCover story={story} loading={loading} variant="thumb" className="@[440px]:hidden" />
      </div>
      <div className={HEAD_COLUMNS_CLASS}>
        {title}
        <SecurityStoryCover
          story={story}
          loading={loading}
          variant="column"
          priority={coverPriority}
          className="hidden @[440px]:block"
        />
      </div>
    </>
  );
}

/**
 * A digest row's two lines, each always drawn (empty when the story has no such line) so every row is one height: what
 * it means (the story's own line, else its fix), then the fix, labelled.
 */
function DigestLines({ story }: { story: Pick<SecurityStorySummary, 'subtitle' | 'fixLine'> }) {
  const line = story.subtitle ?? story.fixLine;
  const fix = story.subtitle ? story.fixLine : null;
  return (
    <>
      <p className={DIGEST_LINE_CLASS} title={line ?? undefined}>
        {line}
      </p>
      <p className={DIGEST_LINE_CLASS} title={fix ?? undefined}>
        {fix && (
          <>
            <span className="text-ods-text-primary">{SECURITY_STORY_FIX_LABEL}: </span>
            {fix}
          </>
        )}
      </p>
    </>
  );
}

/** A digest row's headline and two lines while loading: the loaded counts at each step (`DIGEST_*_CLASS`). */
function DigestSkeletonLines() {
  return (
    <>
      <TextLineSkeleton type="h3" lines={3} className="w-full content-md:hidden" />
      <TextLineSkeleton type="h3" lines={2} className="hidden w-full content-md:block" />
      {[0, 1].map(i => (
        <div key={i}>
          <TextLineSkeleton type="h4" lines={2} className="w-full content-md:hidden" />
          <TextLineSkeleton type="h4" className="hidden w-full content-md:block" />
        </div>
      ))}
    </>
  );
}

/** How many sources a card pictures before its "+N" circle. */
const SOURCES_FACES = 4;

/**
 * The card's foot: the sources, and on a list card with a cover its picture at the bottom right, in the room the card's
 * text leaves above the sources (the picture's box is fixed, so the card is one height loading and loaded).
 */
function SourcesFoot({
  cover,
  loading = false,
  children,
}: {
  cover: SecurityStorySummary | boolean | null | undefined;
  loading?: boolean;
  children: ReactNode;
}) {
  if (!cover) return <div className={SOURCES_ROW_CLASS}>{children}</div>;
  return (
    <div className={cn(SOURCES_ROW_CLASS, 'flex items-end justify-between gap-[var(--spacing-system-sf)]')}>
      <div className="min-w-0">{children}</div>
      <SecurityStoryCover story={typeof cover === 'object' ? cover : null} loading={loading} variant="corner" />
    </div>
  );
}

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

/** The card while its story is read: the same frame, rows and line boxes (a cover adds no height, so none is drawn). */
function SecurityStoryCardSkeleton({
  size,
  cover,
  className,
}: {
  size: SecurityStoryCardSize;
  cover: boolean;
  className?: string;
}) {
  return (
    <div className={cn(CONTENT_CARD_SKELETON_FRAME_CLASS, 'flex flex-col', className)} aria-hidden="true">
      <div className={cn('@container', BODY_CLASS, SIZE_BODY_CLASS[size])}>
        <CardHead size={size} cover={cover} loading>
          <SecurityStoryMetaRow story={LOADING_META} loading compact />
          {size === 'digest' ? (
            <DigestSkeletonLines />
          ) : (
            <TextLineSkeleton type={TITLE[size].type} lines={TITLE[size].lines} className="w-full" />
          )}
        </CardHead>
        {size !== 'digest' && <TextLineSkeleton type="h4" lines={DESCRIPTION_LINES[size]} className="w-full" />}
        {size === 'large' && (
          <>
            <TextLineSkeleton type="h4" lines={SECONDARY_LINES} className="w-full" />
            <TextLineSkeleton type="h4" lines={DESCRIPTION_LINES[size]} className="w-full" />
          </>
        )}
        {size === 'large' && (
          <div className={HIGHLIGHTS_FRAME_CLASS}>
            <div className={HIGHLIGHTS_CLASS}>
              {Array.from({ length: LARGE_HIGHLIGHTS }, (_, i) => (
                <TextLineSkeleton key={i} type="h4" lines={SECONDARY_LINES} className="w-full" />
              ))}
            </div>
          </div>
        )}
        {size !== 'digest' && (
          <SourcesFoot cover={size === 'default' && cover} loading>
            <SourcesRow loading />
          </SourcesFoot>
        )}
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
  /** The cards' size: `digest` for an email's list of the week's stories (the recap). Default `default`. */
  size?: SecurityStoryCardSize;
  className?: string;
}

/** THE list of story cards: one column of framed cards, the gap between them the only divider. */
export function SecurityStoryCardList({
  stories = [],
  loading: loadingProp,
  skeletonRows,
  basePath,
  size = 'default',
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
        size === 'digest' ? 'gap-[var(--spacing-system-sf)]' : 'gap-[var(--spacing-system-mf)]',
        className,
      )}
    >
      {rows.map((story, i) => (
        <li key={story?.slug ?? i} data-loading-item>
          <SecurityStoryCard story={story} loading={loading} basePath={basePath} size={size} />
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
