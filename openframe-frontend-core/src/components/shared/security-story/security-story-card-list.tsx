'use client';

/**
 * `<SecurityStoryCardList>`: THE list of story cards; every surface that lists stories mounts it. Its `digest` size is
 * the email's row (the recap).
 */
import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryCard, type SecurityStoryCardSize } from './security-story-card';

export interface SecurityStoryCardListProps {
  /** The stories. Not needed while `loading`. */
  stories?: SecurityStorySummary[];
  /** Still read: `skeletonRows` cards draw their skeleton. */
  loading?: boolean;
  /** The cards the list draws while loading: the list's page size or limit. */
  skeletonRows: number;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  /** The cards' size: `digest` for an email's list of the week's stories (the recap). Default `default`. */
  size?: SecurityStoryCardSize;
  className?: string;
}

/** THE list of story cards: one column of framed cards, the gap between them the only divider. */
export function SecurityStoryCardList({
  stories = [],
  loading: loadingProp,
  skeletonRows,
  basePath,
  size = 'default',
  className,
}: SecurityStoryCardListProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const rows: (SecurityStorySummary | undefined)[] = loading
    ? Array.from({ length: skeletonRows }, () => undefined)
    : stories;
  return (
    <ul
      className={cn(
        'flex flex-col',
        size === 'digest' ? 'gap-[var(--spacing-system-sf)]' : 'gap-[var(--spacing-system-mf)]',
        className,
      )}
    >
      {rows.map((story, i) => (
        <li key={story?.slug ?? i} data-loading-item>
          <SecurityStoryCard story={story} loading={loading} basePath={basePath} size={size} />
        </li>
      ))}
    </ul>
  );
}
