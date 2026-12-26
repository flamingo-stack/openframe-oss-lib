/**
 * The pure facts every security story surface prints the same way: the date, the sources
 * line, the facts line and how a figure's value is drawn. The card, the list, the detail page and its PDF read them
 * from here, so a story reads alike wherever it is shown. No component lives here.
 */

import type { SecurityStorySummary } from '../../../types/security-story';
import { countOf } from '../../../utils/count-of';
import { formatDateShort, formatDayShort } from '../../../utils/date-formatters';

/** One row of a story page's list (a piece of software, a tool): hairlines between rows. */
export const SECURITY_STORY_ROW_CLASS =
  'flex flex-col gap-[var(--spacing-system-xsf)] border-b border-ods-border py-[var(--spacing-system-mf)] last:border-b-0';

/** A stored date as the stories print it ("Jul 20, 2025"); nothing for none. */
export function storyDate(value: string | null | undefined): string | null {
  return value ? formatDateShort(value) : null;
}

/** A story card's day: "Jul 20", and its year only when it is not `now`'s ("Jul 20, 2025"). */
export function storyCardDate(value: string, now: Date = new Date()): string {
  return value.startsWith(`${now.getUTCFullYear()}-`) ? formatDayShort(value) : formatDateShort(value);
}

/** "3 sources": what a story is built on, in the words a business reader uses (posts and links alike). */
export function securityStorySourcesLine(story: Pick<SecurityStorySummary, 'postCount' | 'linkCount'>): string | null {
  const sources = story.postCount + story.linkCount;
  if (sources === 0) return null;
  return countOf(sources, 'source', 'sources');
}

/**
 * THE facts of a story, wherever they are shown (a card, the story page): when it was first reported, when we published
 * it, when it was rechecked and what it is built on (["Reported Nov 27, 2026", "published Nov 28, 2026", "updated Dec 8,
 * 2026", "3 sources"]); a date the one before it already states is left out. `compact` (a card): the date it was first
 * reported only.
 */
export function securityStoryFacts(
  story: Pick<SecurityStorySummary, 'firstReportedAt' | 'publishedAt' | 'checkedAt' | 'postCount' | 'linkCount'>,
  compact = false,
): string[] {
  const reported = storyDate(story.firstReportedAt);
  // A card pictures its sources on a row of their own; the count is the story page's.
  if (compact) return reported ? [reported] : [];
  const published = storyDate(story.publishedAt);
  const checked = storyDate(story.checkedAt);
  const ourDate = published && published !== reported ? published : null;
  return [
    reported ? (ourDate ? `Reported ${reported}` : reported) : null,
    ourDate ? `${reported ? 'published' : 'Published'} ${ourDate}` : null,
    checked && checked !== reported && checked !== published ? `updated ${checked}` : null,
    securityStorySourcesLine(story),
  ].filter((fact): fact is string => !!fact);
}

/** One part of a figure as it is drawn: a number ("$141K", "241", "30%") or the words around it ("days", "to"). */
export interface FigurePart {
  text: string;
  number: boolean;
}

/** A number as a figure states it: an optional sign or currency, digits, and a scale or a percent after them. */
const FIGURE_NUMBER = /^[~<>≈+\-−]?[$€£¥]?\d[\d.,]*[KMBT%+]?$/i;

/**
 * A figure split into its numbers and the words around them ("30 to 60 days" → 30 · to · 60 · days), so every number is
 * drawn at one size on every card and the words at a smaller one. A value with no number ("Every US state") is one part
 * of words. Neighbouring words stay one part, with their spaces.
 */
export function splitFigure(value: string): FigurePart[] {
  const parts: FigurePart[] = [];
  for (const token of value.trim().split(/\s+/).filter(Boolean)) {
    const number = FIGURE_NUMBER.test(token);
    const last = parts[parts.length - 1];
    if (last && !last.number && !number) last.text += ` ${token}`;
    else parts.push({ text: token, number });
  }
  return parts;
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
