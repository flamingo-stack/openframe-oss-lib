'use client';

import { Gauge, OctagonAlert, PauseCircle } from 'lucide-react';
import type { ReactNode } from 'react';

import {
  SECURITY_STORY_DISRUPTION_BADGE,
  SECURITY_STORY_DISRUPTION_LABEL,
  SECURITY_STORY_DISRUPTION_LEVEL_LABELS,
  SECURITY_STORY_DISRUPTION_LEVEL_MEANINGS,
  securityStoryDisruptionFacts,
  type SecurityStoryDisruptionLevel,
  type SecurityStoryFixDisruption,
} from '../../../types/security-story';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { StatusBadge } from '../../ui/status-badge';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';

/** Each level's sign beside its word, so the badge never relies on colour alone. */
const LEVEL_ICON: Record<SecurityStoryDisruptionLevel, ReactNode> = {
  low: <Gauge />,
  medium: <PauseCircle />,
  high: <OctagonAlert />,
};

/** The rows every story lists, in order (`securityStoryDisruptionFacts`): the loading rows are the same five. */
const FACT_LABELS = ['Restart', 'Downtime', 'May stop working', 'Undo', 'Best time'] as const;

/**
 * "What fixing it may disrupt": the level as a badge with what it means, then the five facts (restart, downtime, what
 * may stop working, undo, best time) as labelled rows, the IT details' rows. Loading and loaded are the same rows.
 */
export function StoryFixDisruption({
  disruption,
  loading: loadingProp,
}: {
  disruption: SecurityStoryFixDisruption | null;
  loading?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp || !disruption;
  const facts = disruption ? securityStoryDisruptionFacts(disruption) : [];
  const level = disruption?.level ?? 'low';
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <div className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]">
        <StatusBadge
          variant="card"
          colorScheme={SECURITY_STORY_DISRUPTION_BADGE[level]}
          text={`${SECURITY_STORY_DISRUPTION_LABEL}: ${SECURITY_STORY_DISRUPTION_LEVEL_LABELS[level]}`}
          icon={LEVEL_ICON[level]}
          loading={loading}
        />
        {loading ? (
          <TextLineSkeleton type="h6" className="w-56" />
        ) : (
          <span className={SECURITY_STORY_SECONDARY_CLASS}>{SECURITY_STORY_DISRUPTION_LEVEL_MEANINGS[level]}</span>
        )}
      </div>
      <dl className="flex flex-col">
        {FACT_LABELS.map((label, i) => (
          <div
            key={label}
            className="grid grid-cols-1 gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0 content-md:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] content-md:gap-[var(--spacing-system-sf)]"
          >
            <dt className="font-bold text-ods-text-primary text-h6">{label}</dt>
            <dd className={SECURITY_STORY_SECONDARY_CLASS}>
              {loading ? <TextLineSkeleton type="h6" className="w-40" /> : facts[i]?.value}
            </dd>
          </div>
        ))}
      </dl>
    </div>
  );
}
