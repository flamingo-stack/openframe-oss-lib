'use client';

/**
 * The small pieces every security story surface draws the same way: the urgency chip (always with its word), the trend
 * chip, the date line, the sources line, the figure tile and the inline link. The card, the list and the detail page read them from
 * here, so a story reads alike wherever it is shown.
 */

import { AlertTriangle, Clock, Eye } from 'lucide-react';
import type { ReactNode } from 'react';

import Image from '../../../embed-shims/next-image';
import Link from '../../../embed-shims/next-link';
import { useImageFallback } from '../../../hooks/use-image-fallback';
import { AVATAR_SIZE, type AvatarSize } from '../../../styles/component-sizes';
import { IMAGE_SLOT } from '../../../styles/image-sizes';
import {
  SECURITY_STORY_URGENCIES,
  SECURITY_STORY_URGENCY_BADGE,
  SECURITY_STORY_URGENCY_LABELS,
  SECURITY_STORY_URGENCY_MEANINGS,
  QUIET_LINK_CLASS,
  type SecurityStoryFigure,
  type SecurityStorySummary,
  type SecurityStoryUrgency,
  SECURITY_STORY_ICON,
  securityStoryIconPaths,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { formatDateShort } from '../../../utils/date-formatters';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { StatusBadge } from '../../ui/status-badge';
import { VendorIcon } from '../../vendor-icon';

/** A story's secondary line (a date, a source, a hint): ONE class for the card, the page and its sections. */
export const SECURITY_STORY_SECONDARY_CLASS = 'text-ods-text-secondary text-h6';

/**
 * THE software logo, wherever a story or OpenSec names a piece of software: the directory's logo drawn the way every
 * vendor's is (`VendorIcon`), the name's letter only when the directory has no logo.
 */
export function SecurityStorySoftwareLogo({
  name,
  url,
  icon,
  size = 'sm',
  loading,
}: {
  name: string;
  url?: string | null;
  /** The story's own icon (`SecurityStorySummary.icon`), drawn where the software has no logo. */
  icon?: readonly string[] | null;
  size?: AvatarSize;
  loading?: boolean;
}) {
  const paths = securityStoryIconPaths(icon);
  if (!url && paths && !loading) return <SecurityStoryIcon paths={paths} size={size} label={name} />;
  return <VendorIcon vendor={{ title: name, logo: url ?? null }} size={size} loading={loading} />;
}

/** THE story icon: its line paths on the avatar's tile, in the theme's text colour. */
/** THE drawing of a story's icon paths: line art on the icon grid, in the text colour around it, sized by the caller. */
function SecurityStoryIconDrawing({ paths, className }: { paths: readonly string[]; className: string }) {
  const box = SECURITY_STORY_ICON.viewBox;
  return (
    <svg
      viewBox={`0 0 ${box} ${box}`}
      className={className}
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      {paths.map((d, i) => (
        <path key={i} d={d} />
      ))}
    </svg>
  );
}

export function SecurityStoryIcon({
  paths,
  size = 'sm',
  label,
}: {
  paths: readonly string[];
  size?: AvatarSize;
  label?: string;
}) {
  return (
    <span
      role={label ? 'img' : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
      className={cn(
        'flex shrink-0 items-center justify-center rounded-md border border-ods-border bg-ods-bg text-ods-text-primary',
        AVATAR_SIZE[size],
      )}
    >
      <SecurityStoryIconDrawing paths={paths} className="h-3/5 w-3/5" />
    </span>
  );
}

/** Each urgency's sign, beside its word: the badge never relies on colour alone. */
const URGENCY_ICON: Record<SecurityStoryUrgency, ReactNode> = {
  act_today: <AlertTriangle />,
  this_week: <Clock />,
  watch: <Eye />,
};

/**
 * The urgency, always as its word and its sign: one filled badge at the caption step (`text-h5`), coloured by
 * `SECURITY_STORY_URGENCY_BADGE` (the soft red for Act today).
 */
export function SecurityStoryUrgencyTag({
  urgency,
  loading,
  staticText,
}: {
  urgency: SecurityStoryUrgency;
  loading?: boolean;
  /** The urgency is written copy (a legend), not read data: the badge stays real in a loading scope. */
  staticText?: boolean;
}) {
  return (
    <StatusBadge
      staticText={staticText}
      variant="card"
      colorScheme={SECURITY_STORY_URGENCY_BADGE[urgency]}
      text={SECURITY_STORY_URGENCY_LABELS[urgency]}
      icon={URGENCY_ICON[urgency]}
      loading={loading}
    />
  );
}

/** A stored date as the stories print it ("Jul 20, 2025"); nothing for none. */
export function storyDate(value: string | null | undefined): string | null {
  return value ? formatDateShort(value) : null;
}

/** "3 sources": what a story is built on, in the words a business reader uses (posts and links alike). */
export function securityStorySourcesLine(story: Pick<SecurityStorySummary, 'postCount' | 'linkCount'>): string | null {
  const sources = story.postCount + story.linkCount;
  if (sources === 0) return null;
  return `${sources} ${sources === 1 ? 'source' : 'sources'}`;
}

/**
 * THE facts of a story, wherever they are shown (a card, the story page): when it was first reported, when it was
 * rechecked and what it is built on (["Nov 27, 2026", "updated Dec 8, 2026", "3 sources"]). `compact` (a card): the
 * date and the sources only.
 */
export function securityStoryFacts(
  story: Pick<SecurityStorySummary, 'firstReportedAt' | 'checkedAt' | 'postCount' | 'linkCount'>,
  compact = false,
): string[] {
  const reported = storyDate(story.firstReportedAt);
  const checked = storyDate(story.checkedAt);
  return [
    reported,
    !compact && checked && checked !== reported ? `updated ${checked}` : null,
    // A card pictures its sources on a row of their own; the count is the story page's.
    compact ? null : securityStorySourcesLine(story),
  ].filter((fact): fact is string => !!fact);
}

/** The row keeps a logo's height whether or not the story has one, so a row (and its skeleton) is one height. */
const META_ROW_CLASS = 'flex min-h-8 flex-wrap items-center gap-[var(--spacing-system-sf)]';

/**
 * THE first line of a story, above its title on a card and on its page: the software's directory logo (when the
 * directory lists it), the urgency and the facts line. Its loading form (`loading`, or a loading scope) is the badge's
 * box and the facts' bar.
 */
export function SecurityStoryMetaRow({
  story,
  loading: loadingProp,
  compact = false,
}: {
  story: Pick<
    SecurityStorySummary,
    | 'softwareLogo'
    | 'icon'
    | 'softwareNames'
    | 'title'
    | 'urgency'
    | 'firstReportedAt'
    | 'checkedAt'
    | 'postCount'
    | 'linkCount'
  >;
  loading?: boolean;
  /** A card's row: the date and the sources only. */
  compact?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading) {
    return (
      <div className={META_ROW_CLASS}>
        <SecurityStoryUrgencyTag urgency="watch" loading />
        <TextLineSkeleton type="h6" as="span" className={compact ? 'w-36' : 'w-56'} />
      </div>
    );
  }
  const facts = securityStoryFacts(story, compact);
  return (
    <div className={META_ROW_CLASS}>
      {(story.softwareLogo || story.icon) && (
        <SecurityStorySoftwareLogo
          name={story.softwareLogo?.name ?? story.softwareNames[0] ?? story.title}
          url={story.softwareLogo?.url}
          icon={story.icon}
        />
      )}
      <SecurityStoryUrgencyTag urgency={story.urgency} />
      {facts.length > 0 && (
        // Each fact keeps its words together, so a wrap never leaves "sources" alone on a line.
        <span className={cn(SECURITY_STORY_SECONDARY_CLASS, 'flex flex-wrap gap-x-[var(--spacing-system-xxs)]')}>
          {facts.map((fact, i) => (
            <span key={i} className="whitespace-nowrap">
              {i > 0 && '· '}
              {fact}
            </span>
          ))}
        </span>
      )}
    </div>
  );
}

/**
 * Where a figure is from: its study as a link, else the story itself.
 */
export function SecurityStoryStudyLink({ figure }: { figure: SecurityStoryFigure }) {
  if (!figure.study) return <span className={SECURITY_STORY_SECONDARY_CLASS}>From the story</span>;
  return (
    <Link className={QUIET_LINK_CLASS} href={figure.study.url} target="_blank" rel="noopener noreferrer">
      {figure.study.name}
    </Link>
  );
}

/** A tile's value is a figure when it starts with a number or a currency sign ("$142,000", "241 days", "30%"). */
const FIGURE_START = /^[\d$€£¥]/;

/** Whether a figure's value is a number a tile sets in figure type (else it is a phrase, set as the tile's sentence). */
export function isFigureValue(value: string): boolean {
  return FIGURE_START.test(value.trim());
}

/** A figure that is a share of a whole: days of a year (12 months), or a percentage (10 blocks). Null for any other. */
/** A day count under this is drawn as its number alone (it would round to a month). */
const SHARE_MIN_DAYS = 15;

export function figureShare(value: string): { filled: number; cells: number; words: string } | null {
  const v = value.trim();
  const days = /^([\d,]+)\s*days?$/i.exec(v);
  if (days) {
    const n = Number(days[1].replace(/,/g, ''));
    // Under half a month, or more than a year, a month strip would say something the number does not.
    if (!Number.isFinite(n) || n < SHARE_MIN_DAYS || n > 365) return null;
    const months = Math.round(n / (365 / 12));
    return { filled: months, cells: 12, words: `About ${months} of the 12 months of a year` };
  }
  const pct = /^(\d+(?:\.\d+)?)\s*%$/.exec(v);
  if (pct) {
    const n = Number(pct[1]);
    if (n > 100) return null;
    const tenths = Math.round(n / 10);
    return { filled: tenths, cells: 10, words: `${n}% of them` };
  }
  return null;
}

/**
 * A figure's share as a row of blocks (the year's 12 months, or 10 tenths): the filled ones in the accent, the rest in
 * the border tone, its words beside it for a screen reader and as a caption. Drawn only for a true share
 * (`figureShare`): a sum of money has no whole to show and stays a headline number.
 */
function FigureShare({ value }: { value: string }) {
  const share = figureShare(value);
  if (!share) return null;
  return (
    <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
      <div role="img" aria-label={share.words} className="flex gap-[var(--spacing-system-xxs)]">
        {Array.from({ length: share.cells }, (_, i) => (
          <span key={i} className={cn('h-3 flex-1 rounded-sm', i < share.filled ? 'bg-ods-accent' : 'bg-ods-border')} />
        ))}
      </div>
      <span aria-hidden className="text-ods-text-secondary text-h6">
        {share.words}
      </span>
    </div>
  );
}

export interface SecurityStoryFigureTileProps {
  /** The figure. Not needed while `loading`. */
  figure?: SecurityStoryFigure | null;
  /** A small label over the number ("Money", "Time"). */
  caption?: string;
  /** The figure is still read: the tile draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** `lead`: a figure on its own (the story page's money figure); `tile`: one of a grid, in the content card frame. */
  size?: 'lead' | 'tile';
  className?: string;
}

/** A tile's frame: THE content card frame and its padding. */
const FIGURE_TILE_FRAME_CLASS = cn(CONTENT_CARD_FRAME_CLASS, 'p-[var(--spacing-system-mf)]');

/**
 * THE impact figure, wherever a story states one, one anatomy everywhere: its label (`text-h5`), the figure (primary
 * text, `text-h2`: the brand's yellow is the call to action's), what it counts and where it is from. The story page's cost grid and its money figure draw it.
 */
export function SecurityStoryFigureTile({
  figure,
  caption,
  loading: loadingProp,
  size = 'tile',
  className,
}: SecurityStoryFigureTileProps) {
  const loading = useLoadingScope() || !!loadingProp;
  return (
    <div
      className={cn(
        'flex flex-col gap-[var(--spacing-system-xxs)]',
        size === 'tile' && FIGURE_TILE_FRAME_CLASS,
        className,
      )}
    >
      {caption && <span className="text-ods-text-secondary text-h5">{caption}</span>}
      {loading || !figure ? (
        <>
          <TextLineSkeleton type="h1" className="w-1/2" />
          <TextLineSkeleton type="h4" lines={2} className="w-full" />
        </>
      ) : (
        <>
          {/*
            Every tile has the same slots (the figure, what it counts, its source), so a row's tiles line up: on a tile a
            value that is a phrase, not a number, takes the figure's own slot and step. Elsewhere a phrase is a headline.
          */}
          <b
            className={cn(
              'text-ods-text-primary',
              // A number is the tile's headline, at the page's largest step; a phrase stays a sub-heading.
              isFigureValue(figure.value) ? 'text-h1' : size === 'tile' ? 'text-h2' : 'text-h3',
            )}
          >
            {figure.value}
          </b>
          {/* What the figure counts, at reading size: the sentence that makes the number mean something. */}
          <span className="text-ods-text-secondary text-h4">{figure.label}</span>
          <FigureShare value={figure.value} />
          {/* The study sits at the tile's foot, so tiles of one row end on one line whatever their labels' length. */}
          <span className={cn(size === 'tile' && 'mt-auto pt-[var(--spacing-system-xxs)]')}>
            <SecurityStoryStudyLink figure={figure} />
          </span>
        </>
      )}
    </div>
  );
}

export interface SecurityStoryUrgencyKeyProps {
  className?: string;
}

/** THE urgency key: each badge above what it means, wherever a page explains the labels (the list filter's hint). */
export function SecurityStoryUrgencyKey({ className }: SecurityStoryUrgencyKeyProps) {
  return (
    <dl className={cn('flex flex-col gap-[var(--spacing-system-sf)]', className)}>
      {SECURITY_STORY_URGENCIES.map(u => (
        <div key={u} className="flex flex-col gap-[var(--spacing-system-xxs)]">
          <dt className="flex items-center">
            <SecurityStoryUrgencyTag urgency={u} staticText />
          </dt>
          <dd className="text-ods-text-secondary text-h6">{SECURITY_STORY_URGENCY_MEANINGS[u]}</dd>
        </div>
      ))}
    </dl>
  );
}

export interface SecurityStoryUrgencyCardsProps {
  /** How many stories each urgency holds (a list's filter). Omitted: the cards only explain the labels (an About page). */
  counts?: Partial<Record<SecurityStoryUrgency, number>>;
  /** The urgency chosen, when the cards filter a list. */
  selected?: SecurityStoryUrgency | null;
  /** Choose an urgency (the chosen one again clears it). Given, each card is a toggle button. */
  onSelect?: (urgency: SecurityStoryUrgency | null) => void;
  className?: string;
}

/**
 * THE urgency cards: each label's badge above what it means, three across. The same cards explain the labels (About)
 * and filter a story list (Latest stories), there with each one's count and the chosen card in the accent.
 */
export function SecurityStoryUrgencyCards({
  counts,
  selected = null,
  onSelect,
  className,
}: SecurityStoryUrgencyCardsProps) {
  return (
    <div className={cn('grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-3', className)}>
      {SECURITY_STORY_URGENCIES.map(urgency => {
        const chosen = selected === urgency;
        const count = counts ? (counts[urgency] ?? 0) : undefined;
        const body = (
          <>
            <span className="flex w-full items-center justify-between gap-[var(--spacing-system-sf)]">
              <SecurityStoryUrgencyTag urgency={urgency} staticText />
              {count !== undefined && (
                <span className="text-ods-text-secondary text-h6">
                  {count} {count === 1 ? 'story' : 'stories'}
                </span>
              )}
            </span>
            <span className="text-left text-ods-text-primary text-h3">{SECURITY_STORY_URGENCY_MEANINGS[urgency]}</span>
          </>
        );
        const frame = cn(
          CONTENT_CARD_FRAME_CLASS,
          'flex flex-col items-start gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]',
          chosen && 'border-ods-accent',
        );
        if (!onSelect) {
          return (
            <div key={urgency} className={frame}>
              {body}
            </div>
          );
        }
        return (
          <button
            key={urgency}
            type="button"
            aria-pressed={chosen}
            // An urgency that holds no story has nothing to show (unless it is the one chosen).
            disabled={count === 0 && !chosen}
            onClick={() => onSelect(chosen ? null : urgency)}
            className={cn(
              frame,
              'cursor-pointer hover:border-ods-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ods-accent',
              'disabled:cursor-default disabled:opacity-60 disabled:hover:border-ods-border',
            )}
          >
            {body}
          </button>
        );
      })}
    </div>
  );
}

/**
 * THE story cover: its AI illustration in a 21:9 band (wide and low, so the story starts on the first screen), or (until one is drawn) the story's own line icon large on the same
 * box, so the box is always there and the page never moves when the picture arrives. Its loading form is the box.
 */
type SecurityStoryCoverVariant = 'page' | 'card' | 'lead';
/** Each place's box (its ratio fixed up front) and the widths the browser picks a file for. */
const COVER_VARIANTS: Record<SecurityStoryCoverVariant, { frame: string; sizes: string }> = {
  page: { frame: 'aspect-[21/9] rounded-2xl border border-ods-border', sizes: IMAGE_SLOT.hero },
  card: { frame: 'aspect-[2/1] border-b border-ods-border', sizes: IMAGE_SLOT.card },
  lead: { frame: 'aspect-[16/9] border-b border-ods-border', sizes: IMAGE_SLOT.half },
};

export function SecurityStoryCover({
  story,
  loading: loadingProp,
  variant = 'page',
  priority,
  className,
}: {
  story?: Pick<SecurityStorySummary, 'coverUrl' | 'icon' | 'title'> | null;
  loading?: boolean;
  /** `page`: the story page's band. `card` and `lead`: the top of a story card (a list's card, and its large lead card). */
  variant?: SecurityStoryCoverVariant;
  /**
   * Fetch it first (`fetchpriority=high`, never lazy): only the one cover that is the page's largest paint (the story
   * page's band, a list's lead card). Every other cover loads lazily as the reader scrolls near it.
   */
  priority?: boolean;
  className?: string;
}) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  // A cover that fails to load gives way to the story's icon on the same box (the shared fallback chain).
  const cover = useImageFallback(story?.coverUrl);
  const look = COVER_VARIANTS[variant];
  // The box has its ratio before a byte arrives, so the picture never moves the text under it.
  const frame = cn('relative w-full overflow-hidden bg-ods-card', look.frame, className);
  if (loading) return <UnifiedSkeleton variant="rectangular" className={frame} />;
  const paths = securityStoryIconPaths(story.icon);
  return (
    <div className={frame}>
      {cover.src ? (
        // Decorative: the headline beside it says what the story is, so a reader hears it once.
        <Image
          src={cover.src}
          onError={cover.onError}
          alt=""
          fill
          priority={priority ?? variant === 'page'}
          sizes={look.sizes}
          className="object-cover"
        />
      ) : paths ? (
        <div className="flex h-full w-full items-center justify-center text-ods-text-secondary">
          <SecurityStoryIconDrawing paths={paths} className="h-1/3 w-1/3" />
        </div>
      ) : null}
    </div>
  );
}
