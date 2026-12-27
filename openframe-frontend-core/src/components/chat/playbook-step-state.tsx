import { Loader2 } from 'lucide-react';
import type { ReactNode } from 'react';

import { type ChatPlaybookStep, PLAYBOOK_SETTLED_STATES, type PlaybookStepState } from '../../chat-protocol/playbook';
import { CheckIcon, ClockIcon, MinusCircleIcon, StopCircleIcon, XmarkCircleIcon } from '../icons-v2-generated';
import type { PlaybookRunLiveness } from './types/message.types';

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

export const STEP_MARK: Record<DrawnState, ReactNode> = {
  todo: <span role="img" aria-label="To do" className="h-3 w-3 rounded-full border border-ods-text-secondary" />,
  doing: (
    <Loader2
      role="img"
      aria-label="Working on it"
      size={16}
      className="animate-spin text-ods-flamingo-cyan motion-reduce:animate-none"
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

/** A step the run is past: it ended, one way or another. */
export const isBehind = (step: ChatPlaybookStep) => PLAYBOOK_SETTLED_STATES.includes(step.state);

export function drawnStateOf(
  step: ChatPlaybookStep,
  liveness: PlaybookRunLiveness,
  awaitsApproval: boolean,
): DrawnState {
  if (awaitsApproval && !isBehind(step)) return 'approval';
  if (step.state !== 'doing' || liveness === 'running') return step.state;
  return liveness === 'stopped' ? 'stopped' : 'unfinished';
}
