'use client';

import { SOURCES_ROW_FACES, type PicturedSource } from '../../types/data-sync';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { AvatarStack } from './avatar-stack';
import { useLoadingScope } from './loading-scope';
import { Span } from './typography';

/** The sources a row names before "and N more". */
const SOURCES_NAMED = 2;

/**
 * THE way a set of sources is shown (a story card's, a live page's): their pictures in the shared avatar stack (an
 * author's avatar, a publisher's site icon) with its "+N" circle, then the first two names and how many more there are.
 */
export function SourcesRow({
  sources,
  total,
  ringClassName,
  loading: loadingProp,
}: {
  /** The first sources, in the order they are pictured and named. */
  sources: readonly PicturedSource[];
  /** Every source there is; `sources` may be only the first of them. */
  total: number;
  /** The ring between the faces, when the row is not on a card (`AvatarStack`). */
  ringClassName?: string;
  loading?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  const named = sources.slice(0, SOURCES_NAMED).map(s => s.name);
  const more = Math.max(total - named.length, 0);
  return (
    <div className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
      <AvatarStack
        people={[...sources]}
        total={total}
        max={SOURCES_ROW_FACES}
        size="xs"
        ringClassName={ringClassName}
        label="Sources"
        loading={loading}
      />
      {loading ? (
        <TextLineSkeleton type="h6" className="w-40" />
      ) : (
        <Span tone="secondary" className="min-w-0 truncate">
          {named.join(', ')}
          {more > 0 ? ` and ${more} more` : ''}
        </Span>
      )}
    </div>
  );
}
