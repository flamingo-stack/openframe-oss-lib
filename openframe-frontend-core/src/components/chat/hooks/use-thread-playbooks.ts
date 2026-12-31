import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { type ChatPlaybookStepsPart, PLAYBOOK_SETTLED_STATES } from '../../../chat-protocol/playbook';
import { type ThreadPlan, isActiveStep, planAsDrawn, plansOf, standingOf } from '../../../chat-protocol/playbook-run';
import type { PlaybookRunLiveness } from '../types/message.types';
import { awaitsApprovalIn, callsOfRun } from '../utils/activity-layout';
import { pausedOnReader } from '../utils/turn-drawing';
import { useStableShallow } from './use-stable-shallow';

export type PlaybookRuns = Readonly<Record<string, PlaybookRunLiveness>>;

export interface ThreadPlaybooks {
  /** How each run stands, by its plan's id. The same object until one of them changes. */
  runs: PlaybookRuns;
  /** The run to say under the thread: the one at work, else the newest when it waits for the reader. */
  pinned: { plan: ChatPlaybookStepsPart; awaitsApproval: boolean } | null;
  /** The newest run takes only the answers its questions list, and has steps left to ask in. */
  listedOnly: boolean;
}

const waitsForReader = ({ plan }: ThreadPlan): boolean =>
  plan.data.steps.find(isActiveStep)?.state === 'waiting' && !plan.data.steps.some(({ state }) => state === 'doing');

/**
 * Only the run the latest turn works on can be running, and only while the assistant is: a step an assistant left on
 * "doing" is not being done. A reply to a run that waits is taken for its answer until the turn is over, because nothing
 * says so before the run moves. `newest`: no other run began since.
 */
function livenessOf(
  messages: readonly ChatMessage[],
  found: ThreadPlan,
  { busy, newest }: { busy: boolean; newest: boolean },
): PlaybookRunLiveness {
  const { current, stopped } = standingOf(messages, found);
  const waits = waitsForReader(found);
  const answered = newest && waits && !stopped;
  // A card that waits for the reader pauses the turn, and with it a step that waits.
  const paused = waits && pausedOnReader(messages);
  if (busy && !paused && (current || answered)) return 'running';
  return stopped ? 'stopped' : 'ended';
}

/** The playbook runs of a thread. `busy`: the assistant is at work. */
export function useThreadPlaybooks(messages: readonly ChatMessage[], busy: boolean): ThreadPlaybooks {
  const plans = plansOf(messages);
  // Oldest first, so the newest of two plans with one id is the one that stands.
  const runs = useStableShallow<PlaybookRuns>(
    Object.fromEntries(
      plans
        .map((found, index) => [found.plan.id, livenessOf(messages, found, { busy, newest: index === 0 })] as const)
        .reverse(),
    ),
  );
  const newest = plans[0]?.plan.data;
  const listedOnly =
    newest?.listedOnly === true && newest.steps.some(({ state }) => !PLAYBOOK_SETTLED_STATES.includes(state));
  const atWork = plans.find(({ plan }) => runs[plan.id] === 'running');
  const shown = atWork ?? plans[0];
  if (!shown) return { runs, pinned: null, listedOnly };
  const { parts } = messages[shown.index];
  const awaitsApproval = awaitsApprovalIn(parts, callsOfRun(parts, shown.plan.id));
  const plan = planAsDrawn(shown.plan, parts, atWork !== undefined);
  const waits = awaitsApproval || plan.data.steps.some(step => step.state === 'waiting');
  return { runs, pinned: atWork || waits ? { plan, awaitsApproval } : null, listedOnly };
}
