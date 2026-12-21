'use client';

import type { SecurityStoryEditor } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { AvatarStack } from '../../ui/avatar-stack';
import { useLoadingScope } from '../../ui/loading-scope';

/** Faces shown before the "+N" circle: a story is checked by one to a few editors. */
const CHECKER_FACES = 3;

/**
 * Who checked a story: the editors' pictures on the shared avatar stack, the one who approved it first, their names in
 * its accessible name and each picture's tooltip. Drawn wherever a story is (every card size, the story's page), at
 * the end of its first line (`SecurityStoryMetaRow`). Nothing when the host names nobody; while loading, the stack's
 * own skeleton.
 */
export function SecurityStoryCheckers({
  checkers,
  loading: loadingProp,
  className,
}: {
  checkers?: readonly SecurityStoryEditor[];
  loading?: boolean;
  className?: string;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  if (!loading && !checkers?.length) return null;
  return (
    <AvatarStack
      people={(checkers ?? []).map(c => ({ name: c.name, avatarUrl: c.avatarUrl }))}
      max={CHECKER_FACES}
      size="xs"
      label="Checked by"
      loading={loading}
      className={cn('shrink-0', className)}
    />
  );
}
