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

import type { ReactNode } from 'react';
import type { ChatPlaybookStep, ChatPlaybookStepsPart } from '../../chat-protocol/playbook';
import { isActiveStep } from '../../chat-protocol/playbook-run';
import { useChatRuntime } from '../../contexts/chat-runtime-context';
import { platformOfUrl } from '../../platform-domains';
import { cn } from '../../utils/cn';
import { platformDisplayNames } from '../../utils/platform-identity';
import { OpenInAppLink } from '../open-in-app-link';
import { Button } from '../ui/button/button';
import { PlaybookStepRow } from './playbook-step-row';
import { drawnStateOf, isBehind } from './playbook-step-state';
import type { PlaybookRunLiveness } from './types/message.types';

/** The addresses that open OpenFrame: its site and its product app. */
const OPENFRAME_ADDRESSES: ReadonlySet<string> = new Set(['openframe', 'openframe-dashboard']);

/** The open link's words, from where it goes: OpenFrame (one of its addresses) by the name the registry keeps for it;
 *  any other address names no product. */
function openLabelOf(openUrl: string): string {
  const opensOpenFrame = OPENFRAME_ADDRESSES.has(platformOfUrl(openUrl) ?? '');
  return opensOpenFrame ? `Open it in ${platformDisplayNames.openframe}` : 'Open it';
}

/** The step the run is on, from 1: the one working or waiting, else where it was stopped, else the first still to come, else the
 *  last. */
export function currentStepNumber(steps: readonly ChatPlaybookStep[]): number {
  const active = steps.findIndex(isActiveStep);
  if (active !== -1) return active + 1;
  const stopped = steps.findIndex(step => step.state === 'stopped');
  if (stopped !== -1) return stopped + 1;
  const next = steps.findIndex(step => !isBehind(step));
  return next === -1 ? steps.length : next + 1;
}

/** Where the whole run is, in one line. A run nothing works on any more says how it ended, unless it waits for the reader. */
function progressOf(
  steps: readonly ChatPlaybookStep[],
  liveness: PlaybookRunLiveness,
  awaitsApproval: ((step: number) => boolean) | undefined,
): string {
  const place = `step ${currentStepNumber(steps)} of ${steps.length}`;
  const stoppedBeforeCompletion =
    steps.some(step => step.state === 'stopped') || (liveness === 'stopped' && !steps.every(isBehind));
  if (stoppedBeforeCompletion) return `Stopped at ${place}`;
  if (!steps.every(isBehind)) {
    const waits = steps.some((step, index) => step.state === 'waiting' || awaitsApproval?.(index));
    const showCurrentStep = liveness !== 'ended' || waits;
    if (showCurrentStep) return `Step${place.slice('step'.length)}`;
    const failedAt = steps.map(step => step.state).lastIndexOf('failed');
    return failedAt === -1 ? `Ended at ${place}` : `Failed at step ${failedAt + 1} of ${steps.length}`;
  }
  const failed = steps.filter(step => step.state === 'failed').length;
  return failed === 0 ? 'Finished' : `Finished, ${failed} of ${steps.length} failed`;
}

export interface PlaybookStepsCardProps {
  /** The plan's id: what the thread finds it by. */
  id?: string;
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
  id,
  data,
  liveness = 'running',
  renderStep,
  failedCalls,
  awaitsApproval,
  className,
}: PlaybookStepsCardProps) {
  const { title, summary, steps, openUrl } = data;
  const runtime = useChatRuntime();
  return (
    <section
      aria-label={title}
      data-playbook-run={id}
      className={cn('grid w-full min-w-0 grid-cols-1 gap-[var(--spacing-system-xxs)]', className)}
    >
      <div className="flex min-w-0 items-baseline justify-between gap-[var(--spacing-system-sf)]">
        <p className="min-w-0 break-words text-ods-text-primary text-h3">{title}</p>
        {/* Announced as the run moves; the list below is read on demand. */}
        <p role="status" className="shrink-0 whitespace-nowrap tabular-nums text-ods-text-secondary text-h6">
          {progressOf(steps, liveness, awaitsApproval)}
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
          {/* Fae's chat mounts no runtime to follow a link with: there it is an ordinary one. */}
          {runtime ? (
            <OpenInAppLink href={openUrl} look="button">
              {openLabelOf(openUrl)}
            </OpenInAppLink>
          ) : (
            <Button variant="outline" size="small" href={openUrl}>
              {openLabelOf(openUrl)}
            </Button>
          )}
        </div>
      )}
    </section>
  );
}
