'use client';

import { type ReactNode, useState } from 'react';

import { cn } from '../../utils/cn';
import { XmarkCircleIcon } from '../icons-v2-generated';
import { LIVE_PULSE_CLASS } from '../ui/skeleton-surface';
import { ActivityDisclosure } from './activity-disclosure';
import { useElapsed } from './hooks/use-elapsed';

/** Where the work a row names is. `done` says nothing: a line of finished work is what a row is. */
export type ActivityState = 'running' | 'done' | 'failed';

export interface ActivityRowProps {
  label: ReactNode;
  state?: ActivityState;
  /** The mark before the label once the work ended; a live dot stands there while it runs. */
  icon?: ReactNode;
  /** A few words after the label: "2 failed". */
  note?: ReactNode;
  startedAt?: string;
  endedAt?: string;
  /** What the row opens onto. None: a line of text, with no chevron and nothing to press. */
  children?: ReactNode;
  className?: string;
}

/**
 * THE line of work in a thread: a thought, a command, a lookup, a fold of several. Text with a chevron, never a box, so
 * the answer is what stands out; what it opens onto hangs under it on a rail. The one bordered card in a thread is what
 * waits for the reader (an approval, a form).
 */
export function ActivityRow({
  label,
  state = 'done',
  icon,
  note,
  startedAt,
  endedAt,
  children,
  className,
}: ActivityRowProps) {
  const [expanded, setExpanded] = useState(false);
  const elapsed = useElapsed(startedAt, endedAt, state === 'running');
  const line = (
    <>
      <span className="flex h-[1lh] w-4 shrink-0 items-center justify-center">
        {state === 'running' ? (
          <span
            role="img"
            aria-label="Working on it"
            className={cn('h-2 w-2 rounded-full bg-ods-flamingo-cyan', LIVE_PULSE_CLASS)}
          />
        ) : state === 'failed' ? (
          <XmarkCircleIcon role="img" aria-label="Failed" size={16} className="text-ods-error" />
        ) : (
          icon
        )}
      </span>
      <span
        className={cn(
          'min-w-0 [overflow-wrap:anywhere]',
          !expanded && 'line-clamp-2',
          state === 'running' && 'text-ods-text-primary',
        )}
      >
        {label}
        {note && <span className="text-ods-error"> · {note}</span>}
      </span>
      {/* Hidden from a screen reader: it would be read again every second. */}
      {elapsed && (
        <span aria-hidden className="shrink-0 tabular-nums">
          {elapsed}
        </span>
      )}
    </>
  );
  return (
    <div data-testid="activity-row" data-activity-state={state} className={cn('w-full min-w-0', className)}>
      <ActivityDisclosure line={line} expanded={expanded} onToggle={() => setExpanded(open => !open)}>
        {children}
      </ActivityDisclosure>
    </div>
  );
}

/** A row's detail (arguments, output): the raised surface, with no border. */
export const ACTIVITY_DETAIL_CLASS =
  'w-full min-w-0 rounded-md bg-ods-card p-[var(--spacing-system-sf)] text-ods-text-primary text-h6';
