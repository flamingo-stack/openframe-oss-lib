'use client';

/**
 * What a person can start with on this page, under the greeting of a new chat: a few of its quick actions as rows, each
 * saying in one line what it does. The same actions as the row over the composer, told instead of only named, because a
 * first-time visitor does not know what a name stands for.
 */

import { useId } from 'react';
import { PLAYBOOK_TOLD_CHIPS_LIMIT } from '../../chat-protocol/playbook';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import { LoadingItems, useLoadingScope } from '../ui/loading-scope';
import { MarqueeWall } from '../ui/marquee-wall';
import type { MingoQuickAction } from './mingo-welcome';

/** The rows the commands' box holds (the rest scroll past them): what it draws while they are read. */
export const MINGO_MARQUEE_SKELETON_ROWS = 3;

const MARQUEE_GAP = 'var(--spacing-system-xxs)';
// The box of the scrolling commands: exactly `MINGO_MARQUEE_SKELETON_ROWS` plain rows (two lines each, `py-s` around
// them) and the gaps between them, the same height loading and loaded, so nothing under it moves.
// CSS needs spaces around `+` and `-` in `calc()`: without them the whole height is dropped.
const MARQUEE_ROW =
  '(2 * var(--spacing-system-s) + var(--font-line-space-h4-body) + var(--font-line-space-h6-caption))';
const MARQUEE_HEIGHT = `calc(${MINGO_MARQUEE_SKELETON_ROWS} * ${MARQUEE_ROW} + ${MINGO_MARQUEE_SKELETON_ROWS - 1} * ${MARQUEE_GAP})`;

export interface MingoSuggestionsProps {
  actions: ReadonlyArray<MingoQuickAction>;
  /** Still read: the same rows as bars, so nothing moves when they land. */
  loading?: boolean;
  /** Every action in one column of plain rows, three in view and the rest scrolling past them (the lib's vertical
   *  marquee: it stops under the pointer, scrolls by drag or wheel, and fades at its top and bottom). */
  marquee?: boolean;
}

export function MingoSuggestions({ actions, loading: loadingProp = false, marquee = false }: MingoSuggestionsProps) {
  const loading = useLoadingScope() || loadingProp;
  if (!loading && actions.length === 0) return null;
  if (marquee) {
    return (
      <div role="group" aria-label="Suggestions" className="w-full max-w-md" style={{ height: MARQUEE_HEIGHT }}>
        {loading ? (
          <div className="flex flex-col" style={{ gap: MARQUEE_GAP }}>
            <LoadingItems count={MINGO_MARQUEE_SKELETON_ROWS}>{() => <SuggestionRow loading plain />}</LoadingItems>
          </div>
        ) : (
          <MarqueeWall
            axis="y"
            fade={['top', 'bottom']}
            fadeSize={24}
            speed={16}
            dragScroll
            copyGap={MARQUEE_GAP}
            className="h-full"
            contentClassName="flex flex-col"
            contentStyle={{ gap: MARQUEE_GAP }}
          >
            {actions.map(action => (
              <SuggestionRow key={action.id} action={action} plain />
            ))}
          </MarqueeWall>
        )}
      </div>
    );
  }
  return (
    <div
      role="group"
      aria-label="Suggestions"
      // Two columns where each has room for a sentence, one in a narrow panel.
      className="grid w-full max-w-2xl grid-cols-[repeat(auto-fit,minmax(min(100%,17rem),1fr))] gap-[var(--spacing-system-xsf)]"
    >
      {loading ? (
        <LoadingItems count={PLAYBOOK_TOLD_CHIPS_LIMIT}>{() => <SuggestionRow loading />}</LoadingItems>
      ) : (
        actions.map(action => <SuggestionRow key={action.id} action={action} />)
      )}
    </div>
  );
}

function SuggestionRow({
  action,
  loading: loadingProp = false,
  plain = false,
}: {
  action?: MingoQuickAction;
  loading?: boolean;
  /** A row of the scrolling list: no frame of its own. */
  plain?: boolean;
}) {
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
