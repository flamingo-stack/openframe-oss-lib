'use client';

import { useId } from 'react';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import { useLoadingScope } from '../ui/loading-scope';
import type { MingoQuickAction } from './mingo-welcome';

export interface MingoSuggestionRowProps {
  action?: MingoQuickAction;
  loading?: boolean;
  /** A row of the scrolling list: no frame of its own. */
  plain?: boolean;
}

// CSS needs spaces around `+` and `-` in `calc()`: without them the whole height is dropped.
/** Its two lines (the name and what it does), drawn as tall loading as loaded. */
const SUGGESTION_TEXT_HEIGHT = 'var(--font-line-space-h4-body) + var(--font-line-space-h6-caption)';
/** A plain row's height: its two lines and the `row` button's padding (`py-[var(--spacing-system-s)]`) around them.
 *  A box that holds a number of rows (the marquee) is sized from it. */
export const MINGO_SUGGESTION_ROW_HEIGHT = `(2 * var(--spacing-system-s) + ${SUGGESTION_TEXT_HEIGHT})`;

/** One suggestion under a new chat's greeting: the action's name and, under it, what it does. */
export function MingoSuggestionRow({ action, loading: loadingProp = false, plain = false }: MingoSuggestionRowProps) {
  const loading = useLoadingScope() || loadingProp;
  const id = useId();
  const told = action?.description ?? action?.prompt;
  const tells = told !== undefined && told !== action?.label;
  return (
    <Button
      variant="row"
      data-tone={plain ? undefined : 'framed'}
      data-loading-item
      type="button"
      disabled={loading}
      aria-label={loading ? 'Loading suggestion' : undefined}
      aria-busy={loading || undefined}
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
      <span
        className="flex min-w-0 flex-1 flex-col justify-center"
        style={{ minHeight: `calc(${SUGGESTION_TEXT_HEIGHT})` }}
      >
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
