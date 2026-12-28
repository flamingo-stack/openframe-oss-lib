import { Loader2 } from 'lucide-react';

import { type ChatPlaybookStep, PLAYBOOK_SETTLED_STATES, type PlaybookStepState } from '../../chat-protocol/playbook';
import type { PlaybookRunLiveness } from './types/message.types';
import { type IconRef, NamedIcon } from './utils/icon-loading';

/** A step as it is drawn: its own state, `approval` while an action in it waits for an OK, or `unfinished` for one the run
 *  left without a word. */
export type DrawnState = PlaybookStepState | 'approval' | 'unfinished';

/** What a state says in words (never colour alone). A step to do and one done are said by their mark's name alone. */
export const STEP_WORDS: Partial<Record<DrawnState, { label: string; className: string }>> = {
  waiting: { label: 'Waits for an answer', className: 'text-ods-warning' },
  approval: { label: 'Waits for approval', className: 'text-ods-warning' },
  explained: { label: 'Explained, not done here', className: '' },
  stopped: { label: 'Stopped', className: '' },
  failed: { label: 'Failed', className: 'text-ods-error' },
  unfinished: { label: 'Not finished', className: '' },
};

/** A state's mark: its icon by name, and its own words where `STEP_WORDS` has none for it. */
const STEP_MARK: Record<DrawnState, { icon?: IconRef; className?: string; label?: string }> = {
  todo: { label: 'To do' },
  doing: { label: 'Working on it' },
  waiting: { icon: { set: 'ClockIcon' }, className: 'text-ods-warning' },
  approval: { icon: { set: 'ClockIcon' }, className: 'text-ods-warning' },
  done: { icon: { set: 'CheckIcon' }, className: 'text-ods-success', label: 'Done' },
  explained: { icon: { set: 'MinusCircleIcon' } },
  stopped: { icon: { set: 'StopCircleIcon' } },
  failed: { icon: { set: 'XmarkCircleIcon' }, className: 'text-ods-error' },
  unfinished: { icon: { set: 'MinusCircleIcon' } },
};

/** The mark a step stands under, in the first column of its row: an empty ring to do, the progress icon at work. */
export function StepMark({ state }: { state: DrawnState }) {
  const { icon, className, label } = STEP_MARK[state];
  return (
    <span {...(label ? { role: 'img', 'aria-label': label } : { 'aria-hidden': true })} className="flex">
      {icon && <NamedIcon icon={icon} size={16} className={className} />}
      {state === 'doing' && (
        <Loader2 size={16} className="animate-spin text-ods-flamingo-cyan motion-reduce:animate-none" />
      )}
      {state === 'todo' && <span className="h-3 w-3 rounded-full border border-ods-text-secondary" />}
    </span>
  );
}

/** A step the run is past: it ended, one way or another. */
export const isBehind = (step: ChatPlaybookStep) => PLAYBOOK_SETTLED_STATES.includes(step.state);

export function drawnStateOf(
  step: ChatPlaybookStep,
  liveness: PlaybookRunLiveness,
  awaitsApproval: boolean,
): DrawnState {
  const pendingApproval = awaitsApproval && !isBehind(step);
  if (pendingApproval) return 'approval';
  const keepReportedState = step.state !== 'doing' || liveness === 'running';
  if (keepReportedState) return step.state;
  return liveness === 'stopped' ? 'stopped' : 'unfinished';
}
