'use client';

import { useState } from 'react';

import Link from '../../../embed-shims/next-link';
import { DISRUPTION_LEVELS, type FixDisruption } from '../../../types/fix-disruption';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { DISRUPTION_LABEL, DISRUPTION_LEVEL_LABELS, FIX_RESTART_LABELS } from '../../../utils/fix-disruption-copy';
import {
  SECURITY_STORY_AT_RISK_LABEL,
  SECURITY_STORY_DISRUPTION_SECTION_ID,
  SECURITY_STORY_DISRUPTION_TITLE,
  SECURITY_STORY_IMPACT_LABELS,
  securityStoryMoneyFigure,
} from '../../../utils/security-story-copy';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { FilterPill } from '../../ui/filter-pill';
import { useLoadingScope } from '../../ui/loading-scope';
import { P, Span } from '../../ui/typography';
import { SecurityStoryFigureTile } from './security-story-figure-tile';
import { SecurityStoryImpactTile } from './security-story-impact-tile';
import { SECURITY_STORY_FACT_CARD_CLASS } from './security-story-page-frame';

/** The figure tiles every story's cost grid draws, in order. */
const IMPACT_TILE_LABELS = [
  SECURITY_STORY_IMPACT_LABELS.money,
  SECURITY_STORY_IMPACT_LABELS.time,
  SECURITY_STORY_IMPACT_LABELS.law,
] as const;
/**
 * The tiles: three a row on a tablet, and on a wide screen every tile in one row (`grid-flow-col`), so the grid is one
 * row high whether the story has three tiles or four (a law tile and the disruption tile both). A CVE's page's figures
 * are this grid too.
 */
export const IMPACT_GRID_CLASS =
  'grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-3 content-lg:grid-flow-col content-lg:auto-cols-fr content-lg:grid-cols-none';
/**
 * The story page's own tiles: its article is a column beside the fix card, so they fill its rows and leave no empty place:
 * three a row, two when there are two or four, and one on the whole row.
 */
const STORY_GRID_CLASS = 'grid grid-cols-1 gap-[var(--spacing-system-mf)]';
const STORY_COLUMNS_CLASS: Partial<Record<number, string>> = {
  2: 'content-md:grid-cols-2',
  3: 'content-md:grid-cols-3',
  4: 'content-md:grid-cols-2',
};
/** Money, time and disruption: what most stories carry (a law tile is the exception). */
const SKELETON_TILES = 3;
/** The tile's caption: the cost of FIXING, so it never reads as what the attack disrupts. */
const FIX_COST_CAPTION = 'Cost of fixing it';

/**
 * The fix's own disruption as one more tile of the cost grid, the same tile as money and time: the level as the
 * headline, "disruption while you apply the fix", a meter of the levels with the restart under it, and a link to the
 * full table in its own section. It is the cost of applying the fix, never the attack's.
 */
function DisruptionTile({ disruption, loading }: { disruption?: FixDisruption | null; loading?: boolean }) {
  const level = disruption?.level;
  return (
    <SecurityStoryImpactTile
      caption={FIX_COST_CAPTION}
      headline={loading || !level ? undefined : DISRUPTION_LEVEL_LABELS[level]}
      label={`${DISRUPTION_LABEL.toLowerCase()} while you apply the fix`}
      meter={
        disruption && level
          ? {
              cells: DISRUPTION_LEVELS.length,
              filled: DISRUPTION_LEVELS.indexOf(level) + 1,
              label: `${DISRUPTION_LEVEL_LABELS[level]} of ${DISRUPTION_LEVELS.map(l => DISRUPTION_LEVEL_LABELS[l].toLowerCase()).join(', ')}`,
              caption: FIX_RESTART_LABELS[disruption.restart],
            }
          : null
      }
      foot={
        <Link
          href={`#${SECURITY_STORY_DISRUPTION_SECTION_ID}`}
          className="text-ods-text-secondary underline underline-offset-4 text-h6"
        >
          {SECURITY_STORY_DISRUPTION_TITLE}
        </Link>
      }
      loading={loading}
    />
  );
}
const AT_RISK_CLASS = cn(
  SECURITY_STORY_FACT_CARD_CLASS,
  'flex flex-col gap-[var(--spacing-system-xsf)] p-[var(--spacing-system-mf)]',
);

/**
 * "What it could cost a company like yours": first what THIS story puts at risk (the story's own fact), then the figures
 * studies state for this kind of incident as context under their own caption (the figure tiles, one anatomy: label, figure, what it counts, its
 * study), the note, and the honesty line. When the story states no money figure of its
 * own and a study states it by revenue, the reader picks their revenue (the lib's filter pills, the one selected-pill style) and the money tile follows.
 */
export function StoryImpact({
  impact,
  disruption,
}: {
  impact: SecurityStory['impact'];
  /** The fix's disruption: a tile of its own after the cost figures, when the story has one. */
  disruption?: FixDisruption | null;
}) {
  const [bandKey, setBandKey] = useState<string | null>(null);
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-mf)]">
        <div className={AT_RISK_CLASS}>
          <Span size="h5" tone="secondary">
            {SECURITY_STORY_AT_RISK_LABEL}
          </Span>
          <TextLineSkeleton type="h3" className="w-3/4" />
        </div>
        <div className={cn(STORY_GRID_CLASS, STORY_COLUMNS_CLASS[SKELETON_TILES])}>
          {[IMPACT_TILE_LABELS[0], IMPACT_TILE_LABELS[1]].map(label => (
            <SecurityStoryFigureTile key={label} caption={label} loading />
          ))}
          <DisruptionTile loading />
        </div>
        <TextLineSkeleton type="h6" className="w-full" />
      </div>
    );
  }
  const money = securityStoryMoneyFigure(impact, bandKey);
  const tiles = [
    { label: IMPACT_TILE_LABELS[0], figure: money },
    { label: IMPACT_TILE_LABELS[1], figure: impact.time },
    { label: IMPACT_TILE_LABELS[2], figure: impact.law },
  ].filter(tile => !!tile.figure);
  return (
    <div className="flex flex-col gap-[var(--spacing-system-mf)]">
      {/* The story's own fact first; the industry averages below it are context, never this attack's price. */}
      {impact.data && (
        <div className={AT_RISK_CLASS}>
          <Span size="h5" tone="secondary">
            {SECURITY_STORY_AT_RISK_LABEL}
          </Span>
          <P size="h3">{impact.data.value}</P>
        </div>
      )}
      {!impact.money && impact.revenueBands.length > 1 && (
        <div
          className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]"
          role="group"
          aria-label="Your company's revenue"
        >
          <Span tone="secondary">Your company&apos;s revenue:</Span>
          {impact.revenueBands.map(b => (
            <FilterPill
              key={b.key}
              size="small"
              label={b.label}
              selected={(bandKey ?? impact.revenueBands[0]?.key) === b.key}
              onClick={() => setBandKey(b.key)}
            />
          ))}
        </div>
      )}
      {(tiles.length > 0 || disruption) && (
        <div className={cn(STORY_GRID_CLASS, STORY_COLUMNS_CLASS[tiles.length + (disruption ? 1 : 0)])}>
          {tiles.map(tile => (
            <SecurityStoryFigureTile key={tile.label} caption={tile.label} figure={tile.figure} />
          ))}
          {disruption && <DisruptionTile disruption={disruption} />}
        </div>
      )}
      {impact.note && (
        <SecurityStoryFigureTile
          size="lead"
          figure={impact.note}
          className="border-t border-ods-border pt-[var(--spacing-system-mf)]"
        />
      )}
      {(tiles.length > 0 || impact.note) && (
        <P tone="secondary" data-loading-optional>
          From the studies named here, not a quote for your company. Big-company averages are left out.
        </P>
      )}
    </div>
  );
}
