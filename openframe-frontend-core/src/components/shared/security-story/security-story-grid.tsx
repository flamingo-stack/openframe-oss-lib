'use client';

/** `<SecurityStoryGrid>`: THE grid of story cards (a home page's latest stories, the full list). */
import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryCard } from './security-story-card';

/**
 * Equal cards, at most three in a row. A column is added only where each card is at least 360px wide: narrower, a
 * headline beside the cover and a long urgency no longer fit their lines. The third of the row (less a pixel for
 * rounding) as the other minimum is what caps the row at three on a wide screen.
 */
const STORY_GRID_CLASS =
  'grid gap-[var(--spacing-system-lf)] grid-cols-[repeat(auto-fill,minmax(max(min(100%,360px),calc((100%_-_2_*_var(--spacing-system-lf))_/_3_-_1px)),1fr))]';

export interface SecurityStoryGridProps {
  stories?: SecurityStorySummary[];
  loading?: boolean;
  /** The cells drawn while loading (the rows the page will hold, or a section's limit). */
  skeletonCount: number;
  className?: string;
}

/** The stories there are, and nothing for the ones there are not; while loading, `skeletonCount` cards' own skeletons. */
export function SecurityStoryGrid({
  stories = [],
  loading: loadingProp,
  skeletonCount,
  className,
}: SecurityStoryGridProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const cells: (SecurityStorySummary | undefined)[] = loading
    ? Array.from({ length: skeletonCount }, () => undefined)
    : stories;
  return (
    <ul className={cn(STORY_GRID_CLASS, className)}>
      {cells.map((story, i) => (
        <li key={story?.slug ?? `story-${i}`} data-loading-item className="flex min-w-0">
          <SecurityStoryCard story={story} loading={loading} className="h-full w-full" />
        </li>
      ))}
    </ul>
  );
}
