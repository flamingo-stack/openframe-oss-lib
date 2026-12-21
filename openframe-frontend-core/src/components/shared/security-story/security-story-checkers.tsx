'use client';

import type { SecurityStoryEditor } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { CheckCircleIcon } from '../../icons-v2-generated/signs-and-symbols/check-circle-icon';
import { AvatarStack } from '../../ui/avatar-stack';
import { useLoadingScope } from '../../ui/loading-scope';

/** Faces shown before the "+N" circle: a story is checked by one to a few editors. */
const CHECKER_FACES = 3;

/**
 * Who checked a story: the check mark, then the editors' pictures on the shared avatar stack, the one who approved it
 * first, their names in its accessible name and each picture's tooltip. Drawn wherever a story is (every card size, the story's page), at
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
    <span className={cn('flex shrink-0 items-center gap-[var(--spacing-system-xxs)]', className)}>
      <CheckCircleIcon size={16} aria-hidden className="shrink-0 text-ods-success" />
      <AvatarStack
        people={(checkers ?? []).map(c => ({ name: c.name, avatarUrl: c.avatarUrl }))}
        max={CHECKER_FACES}
        size="xs"
        label="Checked by"
        loading={loading}
      />
    </span>
  );
}
