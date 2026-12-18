'use client';

/**
 * A playbook run's progress (`data-playbook-steps`): its steps in order, each with where it is, and "2 of 5" for the
 * whole. The model reports a step and the server replaces this one part, so the card moves in place.
 *
 * A step that waits for an answer says so; an action that needs an OK asks with its own approval card. A step this chat
 * has no tool for is EXPLAINED, never shown as done, and the card offers the same command in OpenFrame.
 */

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
import { Button } from '../ui/button';
import { StatusLine, type StatusLineTone } from '../ui/status-line';
import { CHAT_BLOCK_CLASS } from './chat-block-frame';

/** What each state says, in words (never colour alone), and its tone. */
const STEP_STATUS: Record<Exclude<PlaybookStepState, 'todo'>, { tone: StatusLineTone; label: string }> = {
  doing: { tone: 'working', label: 'Working on it' },
  waiting: { tone: 'waiting', label: 'Waits for an answer' },
  done: { tone: 'success', label: 'Done' },
  explained: { tone: 'muted', label: 'Explained, not done here' },
  stopped: { tone: 'muted', label: 'Stopped' },
  failed: { tone: 'error', label: 'Failed' },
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

/** The step the run is on: the one working or waiting, else where it was stopped, else the first still to come, else the
 *  last. */
function currentStepNumber(steps: readonly ChatPlaybookStep[]): number {
  const active = steps.findIndex(isActive);
  if (active !== -1) return active + 1;
  const stopped = steps.findIndex(step => step.state === 'stopped');
  if (stopped !== -1) return stopped + 1;
  const next = steps.findIndex(step => !isBehind(step));
  return next === -1 ? steps.length : next + 1;
}

export interface PlaybookStepsCardProps {
  data: ChatPlaybookStepsPart['data'];
  className?: string;
}

export function PlaybookStepsCard({ data, className }: PlaybookStepsCardProps) {
  const { title, summary, steps, openUrl } = data;
  return (
    <section aria-label={title} className={cn(CHAT_BLOCK_CLASS, className)}>
      <div className="flex min-w-0 items-baseline justify-between gap-[var(--spacing-system-xsf)]">
        <p className="min-w-0 break-words text-ods-text-primary text-h4">{title}</p>
        {/* Announced as the run moves; the list below is read on demand. */}
        <p role="status" className="shrink-0 whitespace-nowrap text-ods-text-secondary text-h6">
          Step {currentStepNumber(steps)} of {steps.length}
        </p>
      </div>
      {/* What the run is about, so the steps read in context. */}
      {summary && <p className="break-words text-ods-text-secondary text-h6">{summary}</p>}
      <ol className="grid gap-[var(--spacing-system-xsf)]">
        {steps.map((step, index) => (
          <PlaybookStepRow key={`${index}-${step.text}`} number={index + 1} step={step} />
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

function PlaybookStepRow({ number, step }: { number: number; step: ChatPlaybookStep }) {
  return (
    <li
      aria-current={isActive(step) ? 'step' : undefined}
      className="flex min-w-0 items-start gap-[var(--spacing-system-xsf)]"
    >
      <span aria-hidden="true" className="shrink-0 tabular-nums text-ods-text-secondary text-h6">
        {number}.
      </span>
      <div className="grid min-w-0 flex-1 gap-[var(--spacing-system-xxs)]">
        <span
          className={cn(
            'min-w-0 break-words text-h6',
            step.state === 'todo' ? 'text-ods-text-secondary' : 'text-ods-text-primary',
          )}
        >
          {step.text}
        </span>
        {step.state !== 'todo' && <StatusLine {...STEP_STATUS[step.state]} />}
      </div>
    </li>
  );
}
