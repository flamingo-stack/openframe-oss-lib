'use client';

import type { DisruptionLevel, FixDisruption } from '../../../types/fix-disruption';
import {
  DISRUPTION_BADGE,
  DISRUPTION_LABEL,
  DISRUPTION_LEVEL_LABELS,
  DISRUPTION_LEVEL_MEANINGS,
  FIX_DISRUPTION_FACT_LABELS,
  fixDisruptionFacts,
} from '../../../utils/fix-disruption-copy';
import { NamedIcon, type IconRef } from '../../chat/utils/icon-loading';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { StatusBadge } from '../../ui/status-badge';
import { Span, typographyClass } from '../../ui/typography';

/** Each level's sign beside its word, so the badge never relies on colour alone. */
const LEVEL_ICON: Record<DisruptionLevel, IconRef> = {
  low: { lucide: 'gauge' },
  medium: { lucide: 'circle-pause' },
  high: { lucide: 'octagon-alert' },
};

/**
 * THE disruption level of a fix, as a badge: its word ("Disruption: Medium"), its sign and its colour. A security story,
 * a chat card and an OpenFrame patch or script all draw this one.
 */
export function DisruptionBadge({ level, loading }: { level: DisruptionLevel; loading?: boolean }) {
  return (
    <StatusBadge
      variant="card"
      colorScheme={DISRUPTION_BADGE[level]}
      text={`${DISRUPTION_LABEL}: ${DISRUPTION_LEVEL_LABELS[level]}`}
      icon={<NamedIcon icon={LEVEL_ICON[level]} />}
      loading={loading}
    />
  );
}

/**
 * THE panel of what fixing something may disrupt: the level's badge with what it means, then the five facts (restart,
 * downtime, what may stop working, undo, best time) as labelled rows. Loading and loaded are the same rows. It knows
 * nothing of where the fix comes from, so any product that applies a fix states it with this panel.
 */
export function FixDisruptionPanel({
  disruption,
  loading: loadingProp,
}: {
  disruption: FixDisruption | null;
  loading?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp || !disruption;
  const facts = disruption ? fixDisruptionFacts(disruption) : [];
  const level = disruption?.level ?? 'low';
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <div className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]">
        <DisruptionBadge level={level} loading={loading} />
        {loading ? (
          <TextLineSkeleton type="h6" className="w-56" />
        ) : (
          <Span tone="secondary">{DISRUPTION_LEVEL_MEANINGS[level]}</Span>
        )}
      </div>
      <dl className="flex flex-col">
        {FIX_DISRUPTION_FACT_LABELS.map((label, i) => (
          <div
            key={label}
            className="grid grid-cols-1 gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0 content-md:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] content-md:gap-[var(--spacing-system-sf)]"
          >
            <dt className={typographyClass('h6', 'primary')}>{label}</dt>
            <dd className={typographyClass('h6', 'secondary')}>
              {loading ? <TextLineSkeleton type="h6" className="w-40" /> : facts[i]?.value}
            </dd>
          </div>
        ))}
      </dl>
    </div>
  );
}
