/**
 * Where the lines of work of one message are drawn: under the playbook step they ran in, in one fold, or where they are.
 * Pure: reads the parts, draws nothing.
 */
import { type ChatPart, type ChatToolPart, approvalStatusOf, isToolPart } from '../../../chat-protocol/chat-message';
import { isCallOfRun } from '../../../chat-protocol/playbook-run';
import { toolCallLineOf } from './tool-call-helpers';
import { argsOf, failedBeforeRunning } from './tool-part-display';

export interface ActivityFold {
  /** The parts in the fold, by place in the message. */
  indexes: number[];
  calls: number;
  failed: number;
  /** What its first call was, in the words of its row (`toolCallLineOf`). */
  first: string;
}

export interface ActivityLayout {
  /** By the plan's place: the parts of each of its steps, in order. */
  steps: Map<number, Map<number, number[]>>;
  /** By the place of a fold's first part. */
  folds: Map<number, ActivityFold>;
  /** The places drawn elsewhere: in a step, or in the fold of an earlier part. */
  placed: Set<number>;
}

/** The fewest finished lines worth folding: two lines and a fold of them take the same room. */
const FOLD_MIN = 3;

const isFailedCall = (part: ChatPart) => isToolPart(part) && part.state === 'output-error';

/** A finished line nobody was asked about. An approval, whatever came of it, is never folded away. */
function foldsAway(part: ChatPart): boolean {
  if (part.type === 'reasoning') return true;
  if (!isToolPart(part)) return false;
  const requiresOwnRow = part.toolMetadata?.batchId !== undefined || approvalStatusOf(part) !== null;
  if (requiresOwnRow) return false;
  return (part.state === 'output-available' || part.state === 'output-error') && !failedBeforeRunning(part);
}

const nameOf = (part: ChatToolPart): string =>
  toolCallLineOf({
    title: part.title,
    explanation: part.toolMetadata?.toolExplanation,
    args: argsOf(part.input),
    name: part.toolName,
  });

function foldOf(parts: readonly ChatPart[], indexes: number[]): ActivityFold {
  const calls = indexes.map(index => parts[index]).filter(isToolPart);
  return {
    indexes,
    calls: calls.length,
    failed: calls.filter(isFailedCall).length,
    first: nameOf(calls[0]),
  };
}

/**
 * A fold's one line. It names what ran: a bare count ("Ran 4 commands") is what readers of other assistants asked, by the
 * hundred, to have back.
 */
export const foldLabelOf = ({ calls, first }: ActivityFold): string =>
  calls === 1 ? first : `${first} and ${calls - 1} more`;

/** How many calls of a step failed: said on the step, whether it is open or not. */
export const failedCallsOf = (parts: readonly ChatPart[], indexes: readonly number[]): number =>
  indexes.filter(index => isFailedCall(parts[index])).length;

/** Whether a call of these waits for someone's OK. */
export const awaitsApprovalIn = (parts: readonly ChatPart[], indexes: readonly number[]): boolean =>
  indexes.some(index => {
    const part = parts[index];
    return isToolPart(part) && approvalStatusOf(part) === 'pending';
  });

/** The places of everything a run ran: its calls are in the message of its plan, whatever message it went on in. */
export const callsOfRun = (parts: readonly ChatPart[], runId: string): number[] =>
  parts.flatMap((part, index) => (isCallOfRun(part, runId) ? [index] : []));

/**
 * The layout of a message's parts. A call goes under the step it carries; a thought goes with the call it led to. Text is
 * always the reader's, so it stays where it is and ends a fold. A message still being written folds nothing: a fold that
 * closes on work the reader is watching reads as the work having stopped.
 */
export function activityLayoutOf(parts: readonly ChatPart[], skipFolds: boolean): ActivityLayout {
  const layout: ActivityLayout = { steps: new Map(), folds: new Map(), placed: new Set() };
  const plans = new Map<string, number>();
  let thoughts: number[] = [];
  function placeStepActivity(part: ChatPart, index: number): void {
    if (part.type === 'data-playbook-steps') plans.set(part.id, index);
    if (part.type === 'reasoning') {
      thoughts.push(index);
      return;
    }
    const filed = isToolPart(part) ? part.toolMetadata?.playbookStep : undefined;
    const plan = filed && plans.get(filed.runId);
    const hasStep = !!filed && plan !== undefined;
    if (hasStep) {
      const steps = layout.steps.get(plan) ?? new Map<number, number[]>();
      const held = [...thoughts.filter(thought => thought > plan), index];
      steps.set(filed.step, [...(steps.get(filed.step) ?? []), ...held]);
      layout.steps.set(plan, steps);
      for (const place of held) layout.placed.add(place);
    }
    thoughts = [];
  }
  parts.forEach(placeStepActivity);
  if (skipFolds) return layout;

  let run: number[] = [];
  const close = (): void => {
    const canFold = run.length >= FOLD_MIN && run.some(index => isToolPart(parts[index]));
    if (canFold) {
      layout.folds.set(run[0], foldOf(parts, run));
      for (const index of run.slice(1)) layout.placed.add(index);
    }
    run = [];
  };
  function groupActivity(part: ChatPart, index: number): void {
    if (layout.placed.has(index)) return;
    if (foldsAway(part)) run.push(index);
    else close();
  }
  parts.forEach(groupActivity);
  close();
  return layout;
}
