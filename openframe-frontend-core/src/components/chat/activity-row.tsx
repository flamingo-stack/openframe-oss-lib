'use client';

import { type ReactNode, useState } from 'react';

import { cn } from '../../utils/cn';
import { Chevron02RightIcon, XmarkCircleIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { LIVE_PULSE_CLASS } from '../ui/skeleton-surface';
import { ActivityRail } from './activity-rail';
import { useCollapsible } from './hooks/use-collapsible';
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
  const { innerRef, containerStyle } = useCollapsible({ expanded });
  const elapsed = useElapsed(startedAt, endedAt, state === 'running');
  const opens = children !== undefined && children !== null && children !== false;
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
      {opens && (
        <span className="flex h-[1lh] shrink-0 items-center">
          <Chevron02RightIcon
            size={16}
            className={cn('transition-transform duration-200 motion-reduce:transition-none', expanded && 'rotate-90')}
          />
        </span>
      )}
    </>
  );
  if (!opens) {
    return (
      <div
        className={cn(
          'flex w-full items-start gap-[var(--spacing-system-xs)] py-[var(--spacing-system-xxs)] text-ods-text-secondary text-h6',
          className,
        )}
      >
        {line}
      </div>
    );
  }
  return (
    <div className={cn('w-full min-w-0', className)}>
      <Button
        variant="row"
        data-tone="inline"
        type="button"
        aria-expanded={expanded}
        onClick={() => setExpanded(open => !open)}
      >
        {line}
      </Button>
      {/* Closed, its content is out of the tab order and not read out. */}
      <div style={containerStyle} inert={!expanded}>
        <div ref={innerRef}>
          <ActivityRail>{children}</ActivityRail>
        </div>
      </div>
    </div>
  );
}

/** A row's detail (arguments, output): the raised surface, with no border. */
export const ACTIVITY_DETAIL_CLASS =
  'w-full min-w-0 rounded-md bg-ods-card p-[var(--spacing-system-sf)] text-ods-text-primary text-h6';
