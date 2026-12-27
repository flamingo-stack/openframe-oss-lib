'use client';

/**
 * A playbook run in the thread (`data-playbook-steps`): its plan, every step in order with where it is, and under each
 * step the commands it ran. The assistant reports a step and the server replaces this one part, so the plan moves in place.
 *
 * It is text on the page, not a card: the one bordered thing in a thread is what waits for the reader. The step at work
 * is open and a finished one folds onto its line, which still says what failed in it. A step the reader opened or closed
 * stays as they left it.
 *
 * A step that waits for an answer says so; an action that needs an OK asks with its own approval card, inside the step. A
 * step this chat has no tool for is EXPLAINED, never shown as done, and the plan offers the same command in OpenFrame.
 */

import { type ReactNode, useState } from 'react';
import {
  type ChatPlaybookStep,
  type ChatPlaybookStepsPart,
  PLAYBOOK_SETTLED_STATES,
  type PlaybookStepState,
} from '../../chat-protocol/playbook';
import { platformOfUrl } from '../../platform-domains';
import { cn } from '../../utils/cn';
import { OPENFRAME_APP_SCHEME } from '../../utils/openframe-app-link';
import { platformDisplayNames } from '../../utils/platform-identity';
import {
  CheckIcon,
  Chevron02RightIcon,
  ClockIcon,
  MinusCircleIcon,
  StopCircleIcon,
  XmarkCircleIcon,
} from '../icons-v2-generated';
import { Button } from '../ui/button';
import { ActivityRail } from './activity-row';
import { useCollapsible } from './hooks/use-collapsible';
import type { PlaybookRunLiveness } from './types/message.types';

/** A step as it is drawn: its own state, `approval` while an action in it waits for an OK, or `unfinished` for one the run
 *  left without a word. */
type DrawnState = PlaybookStepState | 'approval' | 'unfinished';

/** What a state says in words (never colour alone). A step to do and one done are said by their mark's name alone. */
const STEP_WORDS: Partial<Record<DrawnState, { label: string; className: string }>> = {
  waiting: { label: 'Waits for an answer', className: 'text-ods-warning' },
  approval: { label: 'Waits for approval', className: 'text-ods-warning' },
  explained: { label: 'Explained, not done here', className: '' },
  stopped: { label: 'Stopped', className: '' },
  failed: { label: 'Failed', className: 'text-ods-error' },
  unfinished: { label: 'Not finished', className: '' },
};

const RING = 'h-3.5 w-3.5 rounded-full border-2';
const STEP_MARK: Record<DrawnState, ReactNode> = {
  todo: <span role="img" aria-label="To do" className="h-3 w-3 rounded-full border border-ods-text-secondary" />,
  doing: (
    <span
      role="img"
      aria-label="Working on it"
      className={cn(
        RING,
        'animate-spin border-ods-flamingo-cyan border-r-transparent motion-reduce:animate-none motion-reduce:border-r-ods-flamingo-cyan',
      )}
    />
  ),
  waiting: <ClockIcon size={16} className="text-ods-warning" aria-hidden />,
  approval: <ClockIcon size={16} className="text-ods-warning" aria-hidden />,
  done: <CheckIcon role="img" aria-label="Done" size={16} className="text-ods-success" />,
  explained: <MinusCircleIcon size={16} aria-hidden />,
  stopped: <StopCircleIcon size={16} aria-hidden />,
  failed: <XmarkCircleIcon size={16} className="text-ods-error" aria-hidden />,
  unfinished: <MinusCircleIcon size={16} aria-hidden />,
};

/** The addresses that open OpenFrame: its site and its product app (the app's own scheme is checked apart). */
const OPENFRAME_ADDRESSES: ReadonlySet<string> = new Set(['openframe', 'openframe-dashboard']);

/** The open link's words, from where it goes: OpenFrame (the app's own link, or one of its addresses) by the name the
 *  registry keeps for it; any other address names no product. */
function openLabelOf(openUrl: string): string {
  const opensOpenFrame =
    openUrl.startsWith(`${OPENFRAME_APP_SCHEME}:`) || OPENFRAME_ADDRESSES.has(platformOfUrl(openUrl) ?? '');
  return opensOpenFrame ? `Open it in ${platformDisplayNames.openframe}` : 'Open it';
}

const isBehind = (step: ChatPlaybookStep) => PLAYBOOK_SETTLED_STATES.includes(step.state);
const isActive = (step: ChatPlaybookStep) => step.state === 'doing' || step.state === 'waiting';

/** The step the run is on, from 1: the one working or waiting, else where it was stopped, else the first still to come, else the
 *  last. */
export function currentStepNumber(steps: readonly ChatPlaybookStep[]): number {
  const active = steps.findIndex(isActive);
  if (active !== -1) return active + 1;
  const stopped = steps.findIndex(step => step.state === 'stopped');
  if (stopped !== -1) return stopped + 1;
  const next = steps.findIndex(step => !isBehind(step));
  return next === -1 ? steps.length : next + 1;
}

/** Where the whole run is, in one line. */
function progressOf(steps: readonly ChatPlaybookStep[], liveness: PlaybookRunLiveness): string {
  const place = `step ${currentStepNumber(steps)} of ${steps.length}`;
  if (steps.some(step => step.state === 'stopped') || (liveness === 'stopped' && !steps.every(isBehind)))
    return `Stopped at ${place}`;
  if (!steps.every(isBehind)) return `Step${place.slice('step'.length)}`;
  const failed = steps.filter(step => step.state === 'failed').length;
  return failed === 0 ? 'Finished' : `Finished, ${failed} of ${steps.length} failed`;
}

function drawnStateOf(step: ChatPlaybookStep, liveness: PlaybookRunLiveness, awaitsApproval: boolean): DrawnState {
  if (awaitsApproval && !isBehind(step)) return 'approval';
  if (step.state !== 'doing' || liveness === 'running') return step.state;
  return liveness === 'stopped' ? 'stopped' : 'unfinished';
}

export interface PlaybookStepsCardProps {
  data: ChatPlaybookStepsPart['data'];
  /** Absent: the steps say all there is. */
  liveness?: PlaybookRunLiveness;
  /** What a step (from 0) ran, drawn under it; nothing for a step that ran nothing. */
  renderStep?: (step: number) => ReactNode;
  /** How many calls of a step failed. */
  failedCalls?: (step: number) => number;
  /** Whether an action of a step waits for someone's OK. */
  awaitsApproval?: (step: number) => boolean;
  className?: string;
}

export function PlaybookStepsCard({
  data,
  liveness = 'running',
  renderStep,
  failedCalls,
  awaitsApproval,
  className,
}: PlaybookStepsCardProps) {
  const { title, summary, steps, openUrl } = data;
  return (
    <section
      aria-label={title}
      data-playbook-run={data.runId}
      className={cn('grid w-full min-w-0 grid-cols-1 gap-[var(--spacing-system-xxs)]', className)}
    >
      <div className="flex min-w-0 items-baseline justify-between gap-[var(--spacing-system-sf)]">
        <p className="min-w-0 break-words text-ods-text-primary text-h3">{title}</p>
        {/* Announced as the run moves; the list below is read on demand. */}
        <p role="status" className="shrink-0 whitespace-nowrap tabular-nums text-ods-text-secondary text-h6">
          {progressOf(steps, liveness)}
        </p>
      </div>
      {/* What the run is about, so the steps read in context. */}
      {summary && <p className="break-words text-ods-text-secondary text-h6">{summary}</p>}
      <ol className="grid min-w-0 grid-cols-1">
        {steps.map((step, index) => (
          <PlaybookStepRow
            key={`${index}-${step.text}`}
            number={index + 1}
            text={step.text}
            state={drawnStateOf(step, liveness, awaitsApproval?.(index) ?? false)}
            failed={failedCalls?.(index) ?? 0}
          >
            {renderStep?.(index)}
          </PlaybookStepRow>
        ))}
      </ol>
      {openUrl && (
        <div>
          <Button variant="outline" size="small" href={openUrl}>
            {openLabelOf(openUrl)}
          </Button>
        </div>
      )}
    </section>
  );
}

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

function PlaybookStepRow({ number, text, state, failed, children }: PlaybookStepRowProps) {
  // Null until the reader opens or closes it: then it is theirs.
  const [chosen, setChosen] = useState<boolean | null>(null);
  const opens = children !== undefined && children !== null && children !== false;
  const expanded = opens && (chosen ?? OPEN_STATES.has(state));
  const { innerRef, containerStyle } = useCollapsible({ expanded });
  const active = state === 'doing' || state === 'waiting' || state === 'approval';
  const words = STEP_WORDS[state];
  const line = (
    <>
      <span className="flex h-[1lh] w-4 shrink-0 items-center justify-center">{STEP_MARK[state]}</span>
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
  return (
    <li aria-current={active ? 'step' : undefined} className="min-w-0">
      {opens ? (
        <Button
          variant="row"
          data-tone="inline"
          type="button"
          aria-expanded={expanded}
          onClick={() => setChosen(!expanded)}
        >
          {line}
        </Button>
      ) : (
        <div className="flex min-w-0 items-start gap-[var(--spacing-system-xs)] py-[var(--spacing-system-xxs)] text-ods-text-secondary text-h6">
          {line}
        </div>
      )}
      {opens && (
        <div style={containerStyle} inert={!expanded}>
          <div ref={innerRef}>
            <ActivityRail>{children}</ActivityRail>
          </div>
        </div>
      )}
    </li>
  );
}
