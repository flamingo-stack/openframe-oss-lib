import type { ChatMessage } from '../../../chat-protocol/chat-message';
import type { ChatPlaybookStepsPart } from '../../../chat-protocol/playbook';
import { type ThreadPlan, plansOf, standingOf, withBegunStep } from '../../../chat-protocol/playbook-run';
import type { PlaybookRunLiveness } from '../types/message.types';
import { awaitsApprovalIn, callsOfRun } from '../utils/activity-layout';
import { useStableShallow } from './use-stable-shallow';

export type PlaybookRuns = Readonly<Record<string, PlaybookRunLiveness>>;

export interface ThreadPlaybooks {
  /** How each run stands, by its plan's id. The same object until one of them changes. */
  runs: PlaybookRuns;
  /** The run to say under the thread: the one at work, else the newest when it waits for the reader. */
  pinned: { plan: ChatPlaybookStepsPart; awaitsApproval: boolean } | null;
}

/** Only the run the latest turn works on can be running, and only while the assistant is: a step an assistant left on
 *  "doing" is not being done. */
function livenessOf(messages: readonly ChatMessage[], found: ThreadPlan, busy: boolean): PlaybookRunLiveness {
  const { current, stopped } = standingOf(messages, found);
  const running = busy && current;
  if (running) return 'running';
  return stopped ? 'stopped' : 'ended';
}

/** The playbook runs of a thread. `busy`: the assistant is at work. */
export function useThreadPlaybooks(messages: readonly ChatMessage[], busy: boolean): ThreadPlaybooks {
  const plans = plansOf(messages);
  // Oldest first, so the newest of two plans with one id is the one that stands.
  const runs = useStableShallow<PlaybookRuns>(
    Object.fromEntries(plans.map(found => [found.plan.id, livenessOf(messages, found, busy)] as const).reverse()),
  );
  const atWork = plans.find(({ plan }) => runs[plan.id] === 'running');
  const shown = atWork ?? plans[0];
  if (!shown) return { runs, pinned: null };
  const { parts } = messages[shown.index];
  const awaitsApproval = awaitsApprovalIn(parts, callsOfRun(parts, shown.plan.id));
  const plan = withBegunStep(shown.plan, parts);
  const waits = awaitsApproval || plan.data.steps.some(step => step.state === 'waiting');
  return { runs, pinned: atWork || waits ? { plan, awaitsApproval } : null };
}
