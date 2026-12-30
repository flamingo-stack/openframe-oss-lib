import { type ReactNode, useState } from 'react';

import { cn } from '../../utils/cn';
import { ActivityDisclosure } from './activity-disclosure';
import { type DrawnState, STEP_WORDS, StepMark } from './playbook-step-state';

/** The states a step stands open in: at work, or ended in a way the reader has to look at. */
const OPEN_STATES: ReadonlySet<DrawnState> = new Set([
  'doing',
  'waiting',
  'approval',
  'stopped',
  'failed',
  'unfinished',
]);

interface PlaybookStepRowProps {
  number: number;
  text: string;
  state: DrawnState;
  failed: number;
  children?: ReactNode;
}

/** One step of a plan: a line that opens onto what it ran, when it ran something. */
export function PlaybookStepRow({ number, text, state, failed, children }: PlaybookStepRowProps) {
  // Null until the reader opens or closes it: then it is theirs.
  const [chosen, setChosen] = useState<boolean | null>(null);
  const expanded = chosen ?? OPEN_STATES.has(state);
  const active = state === 'doing' || state === 'waiting' || state === 'approval';
  const words = STEP_WORDS[state];
  const line = (
    <>
      <span className="flex h-[1lh] w-4 shrink-0 items-center justify-center">
        <StepMark state={state} />
      </span>
      <span className="min-w-0 break-words">
        <span aria-hidden="true" className="tabular-nums">
          {number}.{' '}
        </span>
        <span className={cn(active && 'font-bold text-ods-text-primary')}>{text}</span>
        {words && (
          <>
            <span aria-hidden="true"> · </span>
            <span className={words.className}>{words.label}</span>
          </>
        )}
        {failed > 0 && state !== 'failed' && (
          <>
            <span aria-hidden="true"> · </span>
            <span className="text-ods-error">{failed} failed</span>
          </>
        )}
      </span>
    </>
  );
  return (
    <li aria-current={active ? 'step' : undefined} data-step-state={state} className="min-w-0">
      <ActivityDisclosure line={line} expanded={expanded} onToggle={() => setChosen(!expanded)}>
        {children}
      </ActivityDisclosure>
    </li>
  );
}
