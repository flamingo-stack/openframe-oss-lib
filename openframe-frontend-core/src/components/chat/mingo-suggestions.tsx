'use client';

/**
 * What a person can start with on this page, under the greeting of a new chat: a few of its quick actions as rows, each
 * saying in one line what it does. The same actions as the row over the composer, told instead of only named, because a
 * first-time visitor does not know what a name stands for.
 */

import { PLAYBOOK_TOLD_CHIPS_LIMIT } from '../../chat-protocol/playbook';
import { LoadingItems, useLoadingScope } from '../ui/loading-scope';
import { MarqueeWall } from '../ui/marquee-wall';
import { MingoSuggestionRow } from './mingo-suggestion-row';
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
            <LoadingItems count={MINGO_MARQUEE_SKELETON_ROWS}>
              {() => <MingoSuggestionRow loading plain />}
            </LoadingItems>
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
              <MingoSuggestionRow key={action.id} action={action} plain />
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
        <LoadingItems count={PLAYBOOK_TOLD_CHIPS_LIMIT}>{() => <MingoSuggestionRow loading />}</LoadingItems>
      ) : (
        actions.map(action => <MingoSuggestionRow key={action.id} action={action} />)
      )}
    </div>
  );
}
