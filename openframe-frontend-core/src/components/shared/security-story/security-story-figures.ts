/**
 * The pure facts every security story surface prints the same way: the date, the sources
 * line, the facts line and how a figure's value is drawn. The card, the list, the detail page and its PDF read them
 * from here, so a story reads alike wherever it is shown. No component lives here.
 */

import type { SecurityStorySummary } from '../../../types/security-story';
import { countOf } from '../../../utils/count-of';
import { formatDateShort } from '../../../utils/date-formatters';

/** One row of a story page's list (a piece of software, a tool): hairlines between rows. */
export const SECURITY_STORY_ROW_CLASS =
  'flex flex-col gap-[var(--spacing-system-xsf)] border-b border-ods-border py-[var(--spacing-system-mf)] last:border-b-0';

/** A stored date as the stories print it ("Jul 20, 2025"); nothing for none. */
export function storyDate(value: string | null | undefined): string | null {
  return value ? formatDateShort(value) : null;
}

/** "3 sources": what a story is built on, in the words a business reader uses (posts and links alike). */
export function securityStorySourcesLine(story: Pick<SecurityStorySummary, 'postCount' | 'linkCount'>): string | null {
  const sources = story.postCount + story.linkCount;
  if (sources === 0) return null;
  return countOf(sources, 'source', 'sources');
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

/** A tile's value is a figure when it starts with a number or a currency sign ("$142,000", "241 days", "30%"). */
const FIGURE_START = /^[\d$€£¥]/;

/** Whether a figure's value is a number a tile sets in figure type (else it is a phrase, set as the tile's sentence). */
export function isFigureValue(value: string): boolean {
  return FIGURE_START.test(value.trim());
}

/**
 * A figure a tile sets at its largest step: one number, with at most one word after it ("$142K", "241 days", "30%").
 * A range or a sentence ("30 to 60 days", "up to 4% of revenue") takes the next step, so it fits its tile.
 */
export function isSingleFigure(value: string): boolean {
  return /^[\d$€£¥]\S*(\s\S+)?$/.test(value.trim());
}

/** A day count under this is drawn as its number alone (it would round to a month). */
const SHARE_MIN_DAYS = 15;

/** A figure that is a share of a whole: days of a year (12 months), or a percentage (10 blocks). Null for any other. */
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
