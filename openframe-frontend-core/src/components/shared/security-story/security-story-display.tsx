'use client';

/**
 * The small pieces every security story surface draws the same way: the urgency chip (always with its word), the trend
 * chip, the date line, the sources line, the figure tile and the inline link. The card, the list and the detail page read them from
 * here, so a story reads alike wherever it is shown.
 */

import { AlertTriangle, Clock, Eye } from 'lucide-react';
import type { ReactNode } from 'react';

import Link from '../../../embed-shims/next-link';
import type { AvatarSize } from '../../../styles/component-sizes';
import {
  FOCUS_RING_CLASS,
  SECURITY_STORY_TREND_LABELS,
  SECURITY_STORY_URGENCIES,
  SECURITY_STORY_URGENCY_BADGE,
  SECURITY_STORY_URGENCY_LABELS,
  SECURITY_STORY_URGENCY_MEANINGS,
  QUIET_LINK_CLASS,
  type SecurityStoryFigure,
  type SecurityStorySummary,
  type SecurityStoryTrend,
  type SecurityStoryUrgency,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { formatDateShort } from '../../../utils/date-formatters';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SquareAvatar } from '../../ui/square-avatar';
import { StatusBadge } from '../../ui/status-badge';
import { Tag } from '../../ui/tag';

/** A story's secondary line (a date, a source, a hint): ONE class for the card, the page and its sections. */
export const SECURITY_STORY_SECONDARY_CLASS = 'text-ods-text-secondary text-h6';

/**
 * THE software logo, wherever a story or OpenSec names a piece of software: the directory's logo fitted on its tile,
 * a wide wordmark falling back to the name's letter tile (`wordmarkFallback`), the name's letter when it has none.
 */
export function SecurityStorySoftwareLogo({
  name,
  url,
  size = 'sm',
  loading,
}: {
  name: string;
  url?: string | null;
  size?: AvatarSize;
  loading?: boolean;
}) {
  if (loading) return <SquareAvatar loading size={size} />;
  return (
    <SquareAvatar src={url ?? undefined} alt="" fallback={name} size={size} fit="contain" padded wordmarkFallback />
  );
}

/** A rising story is the one trend worth a colour. */
const TREND_TAG_VARIANT: Record<SecurityStoryTrend, 'success' | 'outline'> = {
  rising: 'success',
  steady: 'outline',
  cooling: 'outline',
};

/** Each urgency's sign, beside its word: the badge never relies on colour alone. */
const URGENCY_ICON: Record<SecurityStoryUrgency, ReactNode> = {
  act_today: <AlertTriangle />,
  this_week: <Clock />,
  watch: <Eye />,
};

/**
 * The urgency, always as its word and its sign: one filled badge at the caption step (`text-h5`), coloured by
 * `SECURITY_STORY_URGENCY_BADGE` (filled red for Act today, the loudest thing on a story).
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

export function SecurityStoryTrendTag({ trend }: { trend: SecurityStoryTrend }) {
  return <Tag size="compact" variant={TREND_TAG_VARIANT[trend]} label={SECURITY_STORY_TREND_LABELS[trend]} />;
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
 * THE facts line of a story, wherever it is shown (a card, the story page): when it was first reported, when it was
 * rechecked and what it is built on ("First reported Nov 27, 2026 · rechecked Dec 8, 2026 · 3 sources").
 */
export function securityStoryFactsLine(
  story: Pick<SecurityStorySummary, 'firstReportedAt' | 'checkedAt' | 'postCount' | 'linkCount'>,
): string {
  const reported = storyDate(story.firstReportedAt);
  const checked = storyDate(story.checkedAt);
  return [
    reported && `First reported ${reported}`,
    checked && checked !== reported && `rechecked ${checked}`,
    securityStorySourcesLine(story),
  ]
    .filter(Boolean)
    .join(' · ');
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
}: {
  story: Pick<
    SecurityStorySummary,
    'softwareLogo' | 'urgency' | 'firstReportedAt' | 'checkedAt' | 'postCount' | 'linkCount'
  >;
  loading?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading) {
    return (
      <div className={META_ROW_CLASS}>
        <SecurityStoryUrgencyTag urgency="watch" loading />
        <TextLineSkeleton type="h6" as="span" className="w-56" />
      </div>
    );
  }
  const facts = securityStoryFactsLine(story);
  return (
    <div className={META_ROW_CLASS}>
      {story.softwareLogo && <SecurityStorySoftwareLogo name={story.softwareLogo.name} url={story.softwareLogo.url} />}
      <SecurityStoryUrgencyTag urgency={story.urgency} />
      {facts && <span className={SECURITY_STORY_SECONDARY_CLASS}>{facts}</span>}
    </div>
  );
}

/**
 * Where a figure is from: its study as a link, else the story itself. `asText`: the study's name without its link, for
 * a figure drawn inside another link (a featured card, which is one link to its story).
 */
export function SecurityStoryStudyLink({ figure, asText }: { figure: SecurityStoryFigure; asText?: boolean }) {
  if (!figure.study) return <span className={SECURITY_STORY_SECONDARY_CLASS}>From the story</span>;
  if (asText) return <span className={SECURITY_STORY_SECONDARY_CLASS}>{figure.study.name}</span>;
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

export interface SecurityStoryFigureTileProps {
  /** The figure. Not needed while `loading`. */
  figure?: SecurityStoryFigure | null;
  /** A small label over the number ("Money", "Time"). */
  caption?: string;
  /** The figure is still read: the tile draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** `lead`: a figure on its own (a home's lead story); `tile`: one of a grid, in the content card frame. */
  size?: 'lead' | 'tile';
  /** The tile sits inside a link (a featured card): its study is named, never a second link. */
  inLink?: boolean;
  className?: string;
}

/** A tile's frame: THE content card frame and its padding. */
const FIGURE_TILE_FRAME_CLASS = cn(CONTENT_CARD_FRAME_CLASS, 'p-[var(--spacing-system-mf)]');

/**
 * THE impact figure, wherever a story states one, one anatomy everywhere: its label (`text-h5`), the figure (primary
 * text, `text-h2`: the brand's yellow is the call to action's), what it counts and where it is from. The story page's cost grid and a home's lead story both draw it.
 */
export function SecurityStoryFigureTile({
  figure,
  caption,
  loading: loadingProp,
  size = 'tile',
  inLink,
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
          <TextLineSkeleton type="h2" className="w-1/2" />
          <TextLineSkeleton type="h6" lines={2} className="w-full" />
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
              isFigureValue(figure.value) || size === 'tile' ? 'text-h2' : 'text-h3',
            )}
          >
            {figure.value}
          </b>
          <span className={SECURITY_STORY_SECONDARY_CLASS}>{figure.label}</span>
          {/* The study sits at the tile's foot, so tiles of one row end on one line whatever their labels' length. */}
          <span className={cn(size === 'tile' && 'mt-auto pt-[var(--spacing-system-xxs)]')}>
            <SecurityStoryStudyLink figure={figure} asText={inLink} />
          </span>
        </>
      )}
    </div>
  );
}

export interface SecurityStoryUrgencyKeyProps {
  /** `column`: one badge under another (a side panel, a hint); `grid`: the three side by side from the content's md step. */
  layout?: 'column' | 'grid';
  /** How many stories each urgency holds: shown beside its badge. */
  counts?: Partial<Record<SecurityStoryUrgency, number>> | null;
  /** Where each urgency links to (the list at that urgency, `securityStoryUrgencyHref`). */
  href?: (urgency: SecurityStoryUrgency) => string;
  /** `held`: only the urgencies that hold a story (with `counts`). */
  only?: 'held';
  /** Still read: each row's badge and count draw their skeleton (the meanings are written copy). */
  loading?: boolean;
  className?: string;
}

const KEY_LAYOUT_CLASS: Record<NonNullable<SecurityStoryUrgencyKeyProps['layout']>, { list: string; row: string }> = {
  column: {
    list: 'flex flex-col gap-[var(--spacing-system-sf)]',
    row: 'flex flex-col gap-[var(--spacing-system-xxs)]',
  },
  grid: {
    list: 'grid grid-cols-1 gap-[var(--spacing-system-l)] content-md:grid-cols-3',
    row: 'flex flex-col gap-[var(--spacing-system-xsf)] border-t border-ods-border pt-[var(--spacing-system-mf)]',
  },
};

/**
 * THE urgency key: each badge above what it means, wherever a page explains the labels (About, a home's status panel,
 * a list's filter hint). With `counts`, each badge says how many stories it holds; with `href`, each row links to the
 * list at that urgency. While loading, one row (the typical week) draws its badge's and count's boxes.
 */
export function SecurityStoryUrgencyKey({
  layout = 'column',
  counts,
  href,
  only,
  loading: loadingProp,
  className,
}: SecurityStoryUrgencyKeyProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const all = SECURITY_STORY_URGENCIES as readonly SecurityStoryUrgency[];
  const rows = loading && only ? all.slice(0, 1) : only === 'held' ? all.filter(u => (counts?.[u] ?? 0) > 0) : all;
  const { list, row } = KEY_LAYOUT_CLASS[layout];
  // A key of links is a list of links; a key of words is a description list.
  const linked = !!href && !loading;
  const List = linked ? 'ul' : 'dl';
  const Row = linked ? 'li' : 'div';
  const Term = linked ? 'span' : 'dt';
  const Meaning = linked ? 'span' : 'dd';
  return (
    <List className={cn(list, className)}>
      {rows.map(u => {
        const body = (
          <>
            <Term className="flex items-center gap-[var(--spacing-system-sf)]">
              <SecurityStoryUrgencyTag urgency={u} staticText={!counts} loading={loading && !!counts} />
              {counts &&
                (loading ? (
                  <TextLineSkeleton type="h6" as="span" className="w-16" />
                ) : (
                  <span className="text-ods-text-primary text-h6">
                    {counts[u] ?? 0} {(counts[u] ?? 0) === 1 ? 'story' : 'stories'}
                  </span>
                ))}
            </Term>
            <Meaning className="text-ods-text-secondary text-h6">{SECURITY_STORY_URGENCY_MEANINGS[u]}</Meaning>
          </>
        );
        return (
          <Row key={u} className={linked ? undefined : row} data-loading-item={only ? true : undefined}>
            {linked ? (
              <Link href={href(u)} className={cn(row, 'group', FOCUS_RING_CLASS)}>
                {body}
              </Link>
            ) : (
              body
            )}
          </Row>
        );
      })}
    </List>
  );
}
