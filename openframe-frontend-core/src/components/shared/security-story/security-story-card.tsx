'use client';

/**
 * `<SecurityStoryCard>`: one security story in a list (the Latest list, a home section, the recap, About's example), in
 * the content card frame it owns, the whole card a link to the story (the lib's ONE content-card link,
 * `useContentCardLink`). ONE shape, little text: the meta row (the software's logo, the urgency badge, the date), the
 * title (always whole), the fix (whole on a phone, two lines from the content's md step) and where it was reported (`SecurityStorySourcesRow`). Fix with OpenFrame Mingo is NOT on a card: it belongs on the story page, after the
 * reader's check.

 * Its `digest` size is the email's row (the recap): the urgency, the headline, one line of what it means and one line
 * of the fix. The list (`SecurityStoryCardList`) and the grid (`SecurityStoryGrid`) are in files of their own.
 *
 * `loading` (or a page's loading scope) draws each card's own skeleton: the same frame, rows and line boxes.
 */

import type { ReactNode } from 'react';
import Link from '../../../embed-shims/next-link';
import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_FIX_LABEL } from '../../../utils/security-story-copy';
import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import {
  CONTENT_CARD_FRAME_CLASS,
  CONTENT_CARD_SKELETON_FRAME_CLASS,
} from '../../chat/entity-cards/content-card-frame';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { NAV_FOCUS_CLASS } from '../../navigation/site-nav-link';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { SecurityStoryCheckers } from './security-story-checkers';
import { SecurityStoryCover } from './security-story-cover';
import { SecurityStoryDigestLines } from './security-story-digest-lines';
import { SecurityStoryMetaRow } from './security-story-meta-row';
import { SecurityStorySourcesRow } from './security-story-sources-row';

/** The meta row's loading form reads no field; it is handed an empty story. */
const LOADING_META = {
  softwareLogo: null,
  kind: 'weakness',
  coverUrl: null,
  softwareNames: [] as string[],
  title: '',
  urgency: 'watch',
  firstReportedAt: null,
  publishedAt: null,
  checkedAt: null,
  postCount: 0,
  linkCount: 0,
} as const;

/**
 * The card's body: the meta row, the title, the fix, and the foot (sources and fact checkers, `mt-auto`), so cards of a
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
 * the fix, no sources line (its foot holds only who fact checked it) and never a cover, so a week's stories read as a
 * short list.
 */
export type SecurityStoryCardSize = 'default' | 'large' | 'digest';
/**
 * The card's foot, pinned to the bottom: where it was reported (`SecurityStorySourcesRow`, whose names truncate) and, at
 * its end, who fact checked it (`SecurityStoryCheckers`). One line at every width, so it is one height on every story; a
 * digest row has no sources line and keeps the foot for the checkers alone, the row of a face's height.
 */
const CARD_FOOT_CLASS =
  'mt-auto flex min-h-6 items-center gap-[var(--spacing-system-sf)] pt-[var(--spacing-system-xsf)]';
const FOOT_CHECKERS_CLASS = 'ml-auto shrink-0';
/**
 * A large card's key points: the story's highlights (every story carries three), two lines at most each, between the
 * fix and the sources.
 */
const LARGE_HIGHLIGHTS_LIMIT = 3;
/**
 * A text block of a FIXED number of lines (`line-clamp` + `min-h` in lines): the class and the skeleton's line count are
 * read from one number, so a card is one height whatever its story says.
 */
const LINES_CLASS: Record<2 | 3 | 4 | 6, string> = {
  2: 'line-clamp-2 min-h-[2lh]',
  3: 'line-clamp-3 min-h-[3lh]',
  4: 'line-clamp-4 min-h-[4lh]',
  6: 'line-clamp-6 min-h-[6lh]',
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
/**
 * A large card's story line takes the lines of a labelled line the story does not have ("For you if", the fix), so its
 * text uses the room rather than stopping at two lines beside an empty block; the card's height is unchanged (an empty
 * labelled line keeps its place and reserves no lines).
 */
function largeDescriptionLines(story: Pick<SecurityStorySummary, 'forYou' | 'subtitle' | 'fixLine'>): 2 | 4 | 6 {
  const spare = (story.forYou ? 0 : SECONDARY_LINES) + (story.subtitle && story.fixLine ? 0 : SECONDARY_LINES);
  return (SECONDARY_LINES + spare) as 2 | 4 | 6;
}
/** A labelled line the story does not have: its place in the column, no lines (they went to the story line). */
const EMPTY_LINE_CLASS = 'text-h4';
/**
 * The key points' rule above them, and the list. Each point draws its own bullet (`HIGHLIGHT_BULLET_CLASS`) beside its
 * text: the text is clamped to two lines (a `-webkit-box`), and Safari draws no list marker for an item whose first child
 * is such a box, so a `list-disc` list showed no bullets on any iPhone.
 */
const HIGHLIGHTS_FRAME_CLASS = 'border-t border-ods-border pt-[var(--spacing-system-mf)]';
/**
 * The list keeps the room of `LARGE_HIGHLIGHTS_LIMIT` points of `SECONDARY_LINES` lines (6 lines and 2 gaps, written as a
 * literal: a class built at runtime emits no CSS), so the card is one height whatever its points say, while each point
 * takes only its own lines and the gaps between points are even.
 */
const HIGHLIGHTS_CLASS =
  'min-h-[calc(6lh_+_2_*_var(--spacing-system-xsf))] space-y-[var(--spacing-system-xsf)] text-ods-text-secondary text-h4';
/** A point: its bullet and its text side by side. */
const HIGHLIGHT_ITEM_CLASS = 'flex gap-[var(--spacing-system-xsf)]';
/** The bullet, in the accent, one line tall so it sits on the first line of the text. */
const HIGHLIGHT_BULLET_CLASS = 'shrink-0 text-ods-accent';
/** A point's text: two lines at most. */
const HIGHLIGHT_TEXT_CLASS = 'line-clamp-2 min-w-0';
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
 * draws the same counts per step (`SecurityStoryDigestLines` draws its lines' own loading form).
 */
const DIGEST_TITLE_CLASS =
  'line-clamp-3 min-h-[3lh] content-md:line-clamp-2 content-md:min-h-[2lh] text-pretty text-ods-text-primary text-h3';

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
   * Show the story's cover on a large card (the home stage's, a list's lead): beside the title when the card is wide
   * enough (`CardHead`). A list card and a digest row carry none: their text is the card.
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
          <SecurityStoryDigestLines story={story} />
        ) : (
          // What it means: the story's own line (a fix line nearly always opens "Ask your IT provider"); the fix where none.
          <p
            className={
              size === 'large'
                ? cn(LINES_CLASS[largeDescriptionLines(story)], 'text-ods-text-secondary text-h4')
                : fixClass(size)
            }
          >
            {story.subtitle ?? story.fixLine}
          </p>
        )}
        {/* A large card's lines are always drawn, empty when the story has no such line, so its height never changes. */}
        {size === 'large' && (
          <p className={story.forYou ? FOR_YOU_CLASS : EMPTY_LINE_CLASS}>
            {story.forYou && (
              <>
                <Span size="inherit">For you if </Span>
                {story.forYou}
              </>
            )}
          </p>
        )}
        {size === 'large' && (
          <p className={story.subtitle && story.fixLine ? FOR_YOU_CLASS : EMPTY_LINE_CLASS}>
            {story.subtitle && story.fixLine && (
              <>
                <Span size="inherit">{SECURITY_STORY_FIX_LABEL}: </Span>
                {story.fixLine}
              </>
            )}
          </p>
        )}
        {size === 'large' && (
          <div className={HIGHLIGHTS_FRAME_CLASS}>
            <ul className={HIGHLIGHTS_CLASS}>
              {story.highlights.slice(0, LARGE_HIGHLIGHTS_LIMIT).map((h, i) => (
                <li key={i} data-loading-item className={HIGHLIGHT_ITEM_CLASS}>
                  <span aria-hidden="true" className={HIGHLIGHT_BULLET_CLASS}>
                    •
                  </span>
                  <span className={HIGHLIGHT_TEXT_CLASS}>{h.text}</span>
                </li>
              ))}
            </ul>
          </div>
        )}
        <div className={CARD_FOOT_CLASS}>
          {size !== 'digest' && <SecurityStorySourcesRow story={story} />}
          <SecurityStoryCheckers checkers={story.checkers} className={FOOT_CHECKERS_CLASS} />
        </div>
      </article>
    </Link>
  );
}

/**
 * The card's head: the meta row and the title, with the story's cover placed where it never meets text and adds no
 * height. A large card at least 440px wide inside (a container query on the card's body: the card's own width, not the
 * window's, decides, since a grid's lead card is narrow on a laptop) draws it in a column beside the title (the title
 * takes the start column, its four reserved lines unchanged, the cover vertically centred on them); a narrower large
 * card draws none (below 440px the title's column would be too narrow for a 90-character headline in four lines of h2,
 * and a square in the meta row made a long urgency badge wrap to a second row). Loading draws the same boxes
 * (`SecurityStoryCover`'s loading form), so the head is one height and one layout loading and loaded.
 */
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
  // Only a large card draws its picture; a list card carries none (its text is the card).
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
      {metaRow}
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
            <>
              <TextLineSkeleton type="h3" lines={3} className="w-full content-md:hidden" />
              <TextLineSkeleton type="h3" lines={2} className="hidden w-full content-md:block" />
              <SecurityStoryDigestLines loading />
            </>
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
              {Array.from({ length: LARGE_HIGHLIGHTS_LIMIT }, (_, i) => (
                <div key={i} data-loading-item>
                  <TextLineSkeleton type="h4" lines={SECONDARY_LINES} className="w-full" />
                </div>
              ))}
            </div>
          </div>
        )}
        <div className={CARD_FOOT_CLASS}>
          {size !== 'digest' && <SecurityStorySourcesRow loading />}
          <SecurityStoryCheckers loading className={FOOT_CHECKERS_CLASS} />
        </div>
      </div>
    </div>
  );
}
