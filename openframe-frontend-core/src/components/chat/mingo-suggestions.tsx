'use client';

/**
 * What a person can start with on this page, under the greeting of a new chat: a few of its quick actions as rows, each
 * saying in one line what it does. The same actions as the row over the composer, told instead of only named, because a
 * first-time visitor does not know what a name stands for.
 */

import { useId } from 'react';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import { LoadingItems, useLoadingScope } from '../ui/loading-scope';
import type { MingoQuickAction } from './mingo-welcome';

/** Enough to show what the chat is for; the rest stay under "All". */
export const MINGO_SUGGESTION_LIMIT = 4;

export interface MingoSuggestionsProps {
  actions: ReadonlyArray<MingoQuickAction>;
  /** Still read: the same rows as bars, so nothing moves when they land. */
  loading?: boolean;
}

export function MingoSuggestions({ actions, loading: loadingProp = false }: MingoSuggestionsProps) {
  const loading = useLoadingScope() || loadingProp;
  if (!loading && actions.length === 0) return null;
  return (
    <div
      role="group"
      aria-label="Suggestions"
      // Two columns where each has room for a sentence, one in a narrow panel.
      className="grid w-full max-w-2xl grid-cols-[repeat(auto-fit,minmax(min(100%,17rem),1fr))] gap-[var(--spacing-system-xsf)]"
    >
      {loading ? (
        <LoadingItems count={MINGO_SUGGESTION_LIMIT}>{() => <SuggestionRow loading />}</LoadingItems>
      ) : (
        actions.map(action => <SuggestionRow key={action.id} action={action} />)
      )}
    </div>
  );
}

function SuggestionRow({ action, loading: loadingProp = false }: { action?: MingoQuickAction; loading?: boolean }) {
  const loading = useLoadingScope() || loadingProp;
  const id = useId();
  const told = action?.description ?? action?.prompt;
  const tells = told !== undefined && told !== action?.label;
  return (
    <Button
      variant="row"
      data-tone="framed"
      data-loading-item
      type="button"
      disabled={loading}
      aria-labelledby={loading ? undefined : `${id}-name`}
      aria-describedby={tells ? `${id}-told` : undefined}
      onClick={action?.onClick}
      className="min-w-0"
    >
      {loading ? (
        <UnifiedSkeleton className="size-5 shrink-0 rounded" />
      ) : (
        action?.icon && (
          <span aria-hidden className="flex size-5 shrink-0 items-center justify-center [&_svg]:size-5">
            {action.icon}
          </span>
        )
      )}
      {/* Two lines high whatever there is to tell, so every row, and its loading form, is the same height. */}
      <span className="flex min-h-[calc(var(--font-line-space-h4-body)+var(--font-line-space-h6-caption))] min-w-0 flex-1 flex-col justify-center">
        {loading ? (
          <TextLineSkeleton as="span" type="h4" className="w-2/5" />
        ) : (
          <span id={`${id}-name`} className="truncate text-h4">
            {action?.label}
          </span>
        )}
        {loading ? (
          <TextLineSkeleton as="span" type="h6" className="w-4/5" />
        ) : (
          tells && (
            <span id={`${id}-told`} className="truncate text-ods-text-secondary text-h6" title={told}>
              {told}
            </span>
          )
        )}
      </span>
    </Button>
  );
}
