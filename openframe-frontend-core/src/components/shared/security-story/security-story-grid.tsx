'use client';

/** `<SecurityStoryGrid>`: THE grid of story cards (a home page's latest stories, the full list). */
import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryCard } from './security-story-card';

/** THE story grid: one large card over two rows, the rest at the default size, every row at least one card's height. */
const STORY_GRID_CLASS =
  'grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-2 content-lg:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)_minmax(0,1fr)] content-lg:auto-rows-[minmax(340px,auto)]';
/** The first story's cell: both rows on a wide screen, the whole first row on a tablet. */
const STORY_GRID_LEAD_CLASS = 'content-md:col-span-2 content-lg:col-span-1 content-lg:row-span-2';

export interface SecurityStoryGridProps {
  stories?: SecurityStorySummary[];
  loading?: boolean;
  /** The cells drawn while loading (the page size, or a section's limit). */
  skeletonCount: number;
  /**
   * Keep the height of this many cards when fewer are shown (a filtered page): the missing cells are drawn as
   * invisible card boxes, so a list is one height loading, loaded and filtered, at every width.
   */
  reserveSlots?: number;
  /** The lead card's cover is the page's largest paint (a list that opens the page): fetched first. Default off. */
  priorityCover?: boolean;
  basePath?: string;
  className?: string;
}

/**
 * THE grid of story cards (a home page's latest stories, the full list): the first story large over two rows, the
 * others beside and under it. One height loading and loaded: while loading it draws `skeletonCount` cards' own skeletons.
 */
export function SecurityStoryGrid({
  stories = [],
  loading: loadingProp,
  skeletonCount,
  reserveSlots = 0,
  priorityCover = false,
  basePath,
  className,
}: SecurityStoryGridProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const cells: (SecurityStorySummary | undefined)[] = loading
    ? Array.from({ length: skeletonCount }, () => undefined)
    : stories;
  const fillers = Math.max(0, reserveSlots - cells.length);
  return (
    <ul className={cn(STORY_GRID_CLASS, className)}>
      {cells.map((story, i) => (
        <li
          key={story?.slug ?? `story-${i}`}
          data-loading-item
          className={cn('flex', i === 0 && STORY_GRID_LEAD_CLASS)}
        >
          <SecurityStoryCard
            story={story}
            loading={loading}
            size={i === 0 ? 'large' : 'default'}
            cover
            coverPriority={priorityCover && i === 0}
            basePath={basePath}
            className="h-full w-full"
          />
        </li>
      ))}
      {/* Room kept for the cards a filtered page does not have: invisible, out of the reading order. */}
      {Array.from({ length: fillers }, (_, i) => {
        const lead = cells.length + i === 0;
        return (
          <li key={`slot-${i}`} aria-hidden="true" className={cn('invisible flex', lead && STORY_GRID_LEAD_CLASS)}>
            <SecurityStoryCard loading cover size={lead ? 'large' : 'default'} className="h-full w-full" />
          </li>
        );
      })}
    </ul>
  );
}
