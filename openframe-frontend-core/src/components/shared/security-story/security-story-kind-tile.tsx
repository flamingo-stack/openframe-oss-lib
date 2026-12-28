'use client';

import { ICON_SIZE, TILE_SIZE } from '../../../styles/component-sizes';
import type { SecurityStoryKind } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_KIND_LABELS } from '../../../utils/security-story-copy';
import { UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SECURITY_STORY_KIND_ICON } from './security-story-icon';

/**
 * The kind's icon in the small bordered tile at the head of a story card and of a story's tab: no ground of its own, in
 * the colour of the text around it.
 */
export function SecurityStoryKindTile({ kind, loading = false }: { kind: SecurityStoryKind; loading?: boolean }) {
  const inScope = useLoadingScope();
  const Icon = SECURITY_STORY_KIND_ICON[kind];
  if (inScope || loading)
    return <UnifiedSkeleton variant="rectangular" className={cn('shrink-0 rounded-md', TILE_SIZE.xs)} />;
  return (
    <span
      role="img"
      aria-label={SECURITY_STORY_KIND_LABELS[kind]}
      className={cn('flex shrink-0 items-center justify-center rounded-md border border-ods-border', TILE_SIZE.xs)}
    >
      <Icon className={ICON_SIZE.sm} />
    </span>
  );
}
