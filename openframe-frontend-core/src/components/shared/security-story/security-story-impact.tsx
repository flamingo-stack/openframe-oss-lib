'use client';

import { useState } from 'react';

import {
  SECURITY_STORY_AT_RISK_LABEL,
  SECURITY_STORY_IMPACT_LABELS,
  securityStoryMoneyFigure,
  type SecurityStory,
} from '../../../types/security-story';
import { ContentCardFrame } from '../../chat/entity-cards/content-card-frame';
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
const IMPACT_GRID_CLASS = 'grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-3';
const AT_RISK_FRAME_CLASS = 'flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-mf)]';

/**
 * "What it could cost a company like yours": first what THIS story puts at risk (the story's own fact), then the industry
 * averages as context under their own caption (the figure tiles, one anatomy: label, figure, what it counts, its
 * study), the note, and the honesty line. When the story states no money figure of its
 * own, the reader picks their revenue (the lib's filter pills, the one selected-pill style) and the money tile follows.
 */
export function StoryImpact({ impact }: { impact: SecurityStory['impact'] }) {
  const [bandKey, setBandKey] = useState<string | null>(null);
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-mf)]">
        <ContentCardFrame as="div" className={AT_RISK_FRAME_CLASS}>
          <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_AT_RISK_LABEL}</span>
          <TextLineSkeleton type="h3" className="w-3/4" />
        </ContentCardFrame>
        <div className={IMPACT_GRID_CLASS}>
          {IMPACT_TILE_LABELS.map(label => (
            <SecurityStoryFigureTile key={label} caption={label} loading />
          ))}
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
      {tiles.length > 0 && (
        <div className={IMPACT_GRID_CLASS}>
          {tiles.map(tile => (
            <SecurityStoryFigureTile key={tile.label} caption={tile.label} figure={tile.figure} />
          ))}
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
