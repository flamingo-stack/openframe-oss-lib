'use client';

import { useState } from 'react';

import Link from '../../../embed-shims/next-link';
import {
  SECURITY_STORY_DISRUPTION_LEVELS,
  type SecurityStory,
  type SecurityStoryFixDisruption,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import {
  SECURITY_STORY_AT_RISK_LABEL,
  SECURITY_STORY_DISRUPTION_LABEL,
  SECURITY_STORY_DISRUPTION_LEVEL_LABELS,
  SECURITY_STORY_DISRUPTION_SECTION_ID,
  SECURITY_STORY_DISRUPTION_TITLE,
  SECURITY_STORY_FIX_RESTART_LABELS,
  SECURITY_STORY_IMPACT_LABELS,
  securityStoryMoneyFigure,
} from '../../../utils/security-story-copy';
import { CONTENT_CARD_FRAME_CLASS, ContentCardFrame } from '../../chat/entity-cards/content-card-frame';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { FilterPill } from '../../ui/filter-pill';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryFigureTile } from './security-story-figure-tile';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';

/** The figure tiles every story's cost grid draws, in order. */
const IMPACT_TILE_LABELS = [
  SECURITY_STORY_IMPACT_LABELS.money,
  SECURITY_STORY_IMPACT_LABELS.time,
  SECURITY_STORY_IMPACT_LABELS.law,
] as const;
/**
 * The tiles: three a row on a tablet, and on a wide screen every tile in one row (`grid-flow-col`), so the grid is one
 * row high whether the story has three tiles or four (a law tile and the disruption tile both).
 */
const IMPACT_GRID_CLASS =
  'grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-3 content-lg:grid-flow-col content-lg:auto-cols-fr content-lg:grid-cols-none';
const DISRUPTION_TILE_CLASS = cn(
  CONTENT_CARD_FRAME_CLASS,
  'flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-mf)]',
);

/** The tile's caption: the cost of FIXING, so it never reads as what the attack disrupts. */
const FIX_COST_CAPTION = 'Cost of fixing it';

/**
 * The fix's own disruption as one more tile of the cost grid, beside money and time (the full table stays in its own
 * section, which the tile's foot links to). It says plainly that it is the cost of applying the fix, never the
 * attack's: the caption, the level as the headline with "disruption while you fix it" under it, and a meter of three
 * blocks in the time tile's own colours, the restart as its words. One line each, so it is no taller than its row.
 */
function DisruptionTile({
  disruption,
  loading,
}: {
  disruption?: SecurityStoryFixDisruption | null;
  loading?: boolean;
}) {
  return (
    <div className={DISRUPTION_TILE_CLASS}>
      <span className="text-ods-text-secondary text-h5">{FIX_COST_CAPTION}</span>
      {loading || !disruption ? (
        <>
          <TextLineSkeleton type="h1" className="w-1/2" />
          <TextLineSkeleton type="h4" lines={2} className="w-full" />
        </>
      ) : (
        <>
          <b className="text-ods-text-primary text-h1">{SECURITY_STORY_DISRUPTION_LEVEL_LABELS[disruption.level]}</b>
          <span className="text-ods-text-secondary text-h4">
            {SECURITY_STORY_DISRUPTION_LABEL.toLowerCase()} while you apply the fix
          </span>
          <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
            <div
              role="img"
              aria-label={`${SECURITY_STORY_DISRUPTION_LEVEL_LABELS[disruption.level]} of ${SECURITY_STORY_DISRUPTION_LEVELS.map(l => SECURITY_STORY_DISRUPTION_LEVEL_LABELS[l].toLowerCase()).join(', ')}`}
              className="flex gap-[var(--spacing-system-xxs)]"
            >
              {SECURITY_STORY_DISRUPTION_LEVELS.map((level, i) => (
                <span
                  key={level}
                  className={cn(
                    'h-3 flex-1 rounded-sm',
                    i <= SECURITY_STORY_DISRUPTION_LEVELS.indexOf(disruption.level) ? 'bg-ods-accent' : 'bg-ods-border',
                  )}
                />
              ))}
            </div>
            <span className="text-ods-text-secondary text-h6">
              {SECURITY_STORY_FIX_RESTART_LABELS[disruption.restart]}
            </span>
          </div>
          <Link
            href={`#${SECURITY_STORY_DISRUPTION_SECTION_ID}`}
            className="mt-auto pt-[var(--spacing-system-xxs)] text-ods-text-secondary underline underline-offset-4 text-h6"
          >
            {SECURITY_STORY_DISRUPTION_TITLE}
          </Link>
        </>
      )}
    </div>
  );
}
const AT_RISK_FRAME_CLASS = 'flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-mf)]';

/**
 * "What it could cost a company like yours": first what THIS story puts at risk (the story's own fact), then the industry
 * averages as context under their own caption (the figure tiles, one anatomy: label, figure, what it counts, its
 * study), the note, and the honesty line. When the story states no money figure of its
 * own, the reader picks their revenue (the lib's filter pills, the one selected-pill style) and the money tile follows.
 */
export function StoryImpact({
  impact,
  disruption,
}: {
  impact: SecurityStory['impact'];
  /** The fix's disruption: a tile of its own after the cost figures, when the story has one. */
  disruption?: SecurityStoryFixDisruption | null;
}) {
  const [bandKey, setBandKey] = useState<string | null>(null);
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-mf)]">
        <ContentCardFrame as="div" className={AT_RISK_FRAME_CLASS}>
          <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_AT_RISK_LABEL}</span>
          <TextLineSkeleton type="h3" className="w-3/4" />
        </ContentCardFrame>
        <div className={IMPACT_GRID_CLASS}>
          {/* Money, time and disruption: what most stories carry (a law tile is the exception). */}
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
        <ContentCardFrame as="div" className={AT_RISK_FRAME_CLASS}>
          <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_AT_RISK_LABEL}</span>
          <p className="text-ods-text-primary text-h3">{impact.data.value}</p>
        </ContentCardFrame>
      )}
      {!impact.money && impact.revenueBands.length > 1 && (
        <div
          className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]"
          role="group"
          aria-label="Your company's revenue"
        >
          <span className={SECURITY_STORY_SECONDARY_CLASS}>Your company&apos;s revenue:</span>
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
        <div className={IMPACT_GRID_CLASS}>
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
      <p className={SECURITY_STORY_SECONDARY_CLASS}>
        From insurance claims and industry studies, not a quote for your company. Big-company averages are left out.
      </p>
    </div>
  );
}
