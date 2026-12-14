'use client';

/**
 * A playbook run's progress (`data-playbook-steps`): its steps in order, each with where it is, and "2 of 5" for the
 * whole. The model reports a step and the server replaces this one part, so the card moves in place.
 *
 * A step that waits for an OK stops the run: the person answers with one of two buttons, which send plain words like any
 * message. The answer is offered only until the person says something (`ChatMessageList` withholds `onAnswer`). A step
 * this chat has no tool for is EXPLAINED, never shown as done, and the card offers the same command in OpenFrame.
 */

import type { ChatPlaybookStep, ChatPlaybookStepsPart, PlaybookStepState } from '../../chat-protocol/playbook';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { StatusLine, type StatusLineTone } from '../ui/status-line';
import { CHAT_BLOCK_CLASS } from './chat-block-frame';

/** What each state says, in words (never colour alone), and its tone. */
const STEP_STATUS: Record<Exclude<PlaybookStepState, 'todo' | 'waiting'>, { tone: StatusLineTone; label: string }> = {
  doing: { tone: 'working', label: 'Working on it' },
  done: { tone: 'success', label: 'Done' },
  explained: { tone: 'muted', label: 'Explained, not done here' },
  stopped: { tone: 'muted', label: 'Stopped' },
  failed: { tone: 'error', label: 'Failed' },
};

/** Who a waiting step waits for, and who a later one will. */
const APPROVER: Record<NonNullable<ChatPlaybookStep['approval']>, { waiting: string; later: string }> = {
  admin: { waiting: "Waits for the IT admin's OK", later: "Needs the IT admin's OK" },
  user: { waiting: 'Waits for your OK', later: 'Needs your OK' },
};

const PLAYBOOK_GO_ON = 'Yes, go on';
const PLAYBOOK_STOP_HERE = 'Stop here';

const STILL_AHEAD: readonly PlaybookStepState[] = ['todo', 'doing', 'waiting'];
const isBehind = (step: ChatPlaybookStep) => !STILL_AHEAD.includes(step.state);

/** The step the run is on: the one working or waiting, else where it was stopped, else the first still to come, else the last. */
function currentStepNumber(steps: readonly ChatPlaybookStep[]): number {
  const active = steps.findIndex(step => step.state === 'doing' || step.state === 'waiting');
  if (active !== -1) return active + 1;
  const stopped = steps.findIndex(step => step.state === 'stopped');
  if (stopped !== -1) return stopped + 1;
  const next = steps.findIndex(step => !isBehind(step));
  return next === -1 ? steps.length : next + 1;
}

export interface PlaybookStepsCardProps {
  data: ChatPlaybookStepsPart['data'];
  /** Sends the person's answer to a waiting step. Absent once something was said after the card. */
  onAnswer?: (text: string) => void;
  className?: string;
}

export function PlaybookStepsCard({ data, onAnswer, className }: PlaybookStepsCardProps) {
  const { title, steps, openUrl } = data;
  return (
    <section aria-label={title} className={cn(CHAT_BLOCK_CLASS, className)}>
      <div className="flex min-w-0 items-baseline justify-between gap-[var(--spacing-system-xsf)]">
        <p className="min-w-0 break-words text-ods-text-primary text-h4">{title}</p>
        {/* Announced as the run moves; the list below is read on demand. */}
        <p role="status" className="shrink-0 whitespace-nowrap text-ods-text-secondary text-h6">
          Step {currentStepNumber(steps)} of {steps.length}
        </p>
      </div>
      <ol className="flex flex-col gap-[var(--spacing-system-xsf)]">
        {steps.map((step, index) => (
          <PlaybookStepRow key={`${index}-${step.text}`} number={index + 1} step={step} onAnswer={onAnswer} />
        ))}
      </ol>
      {openUrl && (
        <div>
          <Button variant="outline" size="small" href={openUrl}>
            Open it in OpenFrame
          </Button>
        </div>
      )}
    </section>
  );
}

function PlaybookStepRow({
  number,
  step,
  onAnswer,
}: {
  number: number;
  step: ChatPlaybookStep;
  onAnswer?: (text: string) => void;
}) {
  const approver = APPROVER[step.approval ?? 'user'];
  const waits = step.state === 'waiting';
  // The admin answers where they are asked; here the person is told who it waits for.
  const asksHere = waits && step.approval !== 'admin' && onAnswer;
  return (
    <li
      aria-current={step.state === 'doing' || waits ? 'step' : undefined}
      className="flex min-w-0 items-start gap-[var(--spacing-system-xsf)]"
    >
      <span aria-hidden="true" className="shrink-0 tabular-nums text-ods-text-secondary text-h6">
        {number}.
      </span>
      <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
        <span
          className={cn(
            'min-w-0 break-words text-h6',
            step.state === 'todo' ? 'text-ods-text-secondary' : 'text-ods-text-primary',
          )}
        >
          {step.text}
        </span>
        {step.state === 'todo' ? (
          step.approval && <span className="text-ods-text-secondary text-h6">{approver.later}</span>
        ) : step.state === 'waiting' ? (
          <StatusLine tone="waiting" label={approver.waiting} />
        ) : (
          <StatusLine {...STEP_STATUS[step.state]} />
        )}
        {asksHere && (
          <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
            <Button size="small" onClick={() => onAnswer(`${PLAYBOOK_GO_ON} with step ${number}.`)}>
              {PLAYBOOK_GO_ON}
            </Button>
            <Button
              size="small"
              variant="outline"
              onClick={() => onAnswer(`${PLAYBOOK_STOP_HERE}, before step ${number}.`)}
            >
              {PLAYBOOK_STOP_HERE}
            </Button>
          </div>
        )}
      </div>
    </li>
  );
}
