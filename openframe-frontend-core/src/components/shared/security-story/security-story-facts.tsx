'use client';

import type { ReactNode } from 'react';
import { cn } from '../../../utils/cn';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';

/** One fact: its label, and its value as text or with its links. */
export interface SecurityStoryFact {
  label: string;
  value: ReactNode;
  /** An identifier (a CVE id, a version) set in the code face. */
  code?: boolean;
}

const ROW_CLASS =
  'grid grid-cols-1 gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0 content-md:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] content-md:gap-[var(--spacing-system-sf)]';

/**
 * THE list of technical facts on a story's pages: a label beside its value, one row each, divided by hairlines. A
 * story's "Details for your IT person" and a CVE's page both draw it. While loading it draws `skeletonRows` rows.
 */
export function SecurityStoryFacts({
  facts = [],
  loading: loadingProp,
  skeletonRows = 0,
}: {
  /** The facts. Not needed while `loading`. */
  facts?: SecurityStoryFact[];
  /** Still read: `skeletonRows` rows draw their skeleton. */
  loading?: boolean;
  /** The rows the list draws while loading: the facts the page reads. */
  skeletonRows?: number;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading)
    return (
      <dl className="flex flex-col">
        {Array.from({ length: skeletonRows }, (_, i) => (
          <div key={i} className={ROW_CLASS} data-loading-item>
            <TextLineSkeleton as="div" type="h6" className="w-1/2" />
            <TextLineSkeleton as="div" type="h6" className="w-full" />
          </div>
        ))}
      </dl>
    );
  return (
    <dl className="flex flex-col">
      {/* A label can repeat (two CVEs, each its own row), so a row is keyed by its place too. */}
      {facts.map((f, i) => (
        <div key={`${i}-${f.label}`} className={ROW_CLASS} data-loading-item>
          <dt className="font-bold text-ods-text-primary text-h6">{f.label}</dt>
          <dd
            className={cn(
              'min-w-0 text-ods-text-secondary',
              f.code ? 'text-code [overflow-wrap:anywhere]' : 'break-words text-h6',
            )}
          >
            {f.value}
          </dd>
        </div>
      ))}
    </dl>
  );
}
