/**
 * A demo conversation as the thread the product would hold, in the order the live stream sends it: the request, the
 * agent's answer, its step card moving step by step, the approval waiting and then given, and the last word.
 * `buildStreamFrames` plays it; a card named again changes in place.
 */

import type { ChatMessage, ChatPart, ChatToolPart } from '../../../chat-protocol/chat-message';
import type { ChatPlaybookStepsPart, PlaybookStepState } from '../../../chat-protocol/playbook';
import type { DemoConversationData, DemoConversationPerson } from '../../../types/demo-conversation';
import { buildStreamFrames, type StreamFrame } from './scripted-stream';

/** A step works for about as long as its line takes to read. */
const STEP_WORD_MS = 110;
const STEP_MIN_MS = 1400;
const STEP_MAX_MS = 3200;
/** The step says it waits, then the question comes. */
const WAITING_MS = 500;
/** How long the question stands before somebody says yes. */
const ASKED_MS = 3000;
const SETTLED_MS = 700;

const workMs = (text: string): number =>
  Math.min(STEP_MAX_MS, Math.max(STEP_MIN_MS, text.split(/\s+/).length * STEP_WORD_MS));

/** The step card with the step at `at` in `state`, the ones before it done and the ones after it to come. */
function stepsPart({ id, run }: DemoConversationData, at: number, state: PlaybookStepState): ChatPlaybookStepsPart {
  return {
    type: 'data-playbook-steps',
    id: `${id}-steps`,
    data: {
      ref: '',
      title: run?.title ?? '',
      playbookId: id,
      version: 1,
      steps: (run?.steps ?? []).map(({ text }, i) => ({ text, state: i < at ? 'done' : i === at ? state : 'todo' })),
    },
  };
}

/** What a visitor answered, when they did before the demo's own yes. */
export type DemoAnswer = 'approved' | 'rejected';

/** The last word when a visitor says no. */
const REJECTED_TEXT = 'OK, I did not change anything.';

/** The approval card: it waits (`answer` null), then says who said yes, or that it was refused. */
function approvalPart(
  id: string,
  { question, approvedBy }: NonNullable<DemoConversationData['approval']>,
  answer: DemoAnswer | null,
): ChatToolPart {
  const base = { type: 'dynamic-tool', toolName: id, toolCallId: `${id}-approval`, title: '', input: {} } as const;
  const approval = { id: `${id}-approval`, requestReason: question };
  if (answer === null) return { ...base, state: 'approval-requested', approval };
  if (answer === 'rejected') return { ...base, state: 'output-denied', approval: { ...approval, approved: false } };
  return {
    ...base,
    ...(approvedBy ? { toolMetadata: { resolvedByName: approvedBy } } : {}),
    state: 'approval-responded',
    approval: { ...approval, approved: true },
  };
}

/** The agent's turn, part by part. It asks once, before the first step that waits, for all that follow. */
function answerParts(conversation: DemoConversationData, answer: DemoAnswer): ChatPart[] {
  const { id, reply, run, approval, outcome, scheduled } = conversation;
  const steps = run?.steps ?? [];
  const asksAt = approval ? steps.findIndex(step => step.waitsForOk) : -1;
  // Refused, the step stops there. Approved for later, it stays to do, and the last word says when.
  const endsAt = asksAt !== -1 && (answer === 'rejected' || scheduled) ? asksAt : steps.length;

  const parts: ChatPart[] = reply ? [{ type: 'text', text: reply }] : [];
  for (let at = 0; at <= Math.min(endsAt, steps.length - 1); at++) {
    if (at === asksAt && approval)
      parts.push(
        stepsPart(conversation, at, 'waiting'),
        approvalPart(id, approval, null),
        approvalPart(id, approval, answer),
      );
    if (at < endsAt) parts.push(stepsPart(conversation, at, 'doing'));
  }
  if (steps.length > 0) parts.push(stepsPart(conversation, endsAt, answer === 'rejected' ? 'stopped' : 'todo'));
  const lastWord = answer === 'rejected' ? REJECTED_TEXT : outcome;
  if (lastWord) parts.push({ type: 'text', text: lastWord });
  return parts;
}

/** The whole thread, as a script. */
export function demoConversationThread(
  conversation: DemoConversationData,
  asker: DemoConversationPerson | null,
  answered: DemoAnswer = 'approved',
): ChatMessage[] {
  const answer = answerParts(conversation, answered);
  return [
    ...(conversation.request
      ? [
          {
            id: `${conversation.id}-asked`,
            role: 'user' as const,
            metadata: { author: { name: asker?.name, avatar: asker?.avatarUrl } },
            parts: [{ type: 'text' as const, text: conversation.request }],
          },
        ]
      : []),
    ...(answer.length > 0 ? [{ id: `${conversation.id}-answer`, role: 'assistant' as const, parts: answer }] : []),
  ];
}

/** How long each card holds: a step while it works, a question until it is answered (`answered`: a visitor just did). */
function holdOf(part: ChatPart, answered: boolean): number | undefined {
  if (part.type === 'data-playbook-steps') {
    const active = part.data.steps.find(step => step.state === 'doing' || step.state === 'waiting');
    if (!active) return SETTLED_MS;
    return active.state === 'waiting' ? WAITING_MS : workMs(active.text);
  }
  if (part.type !== 'dynamic-tool') return undefined;
  // The card says how it was answered and the step moves with it, at once.
  return part.state === 'approval-requested' && !answered ? ASKED_MS : 0;
}

/** The conversation, ready to play. `answer`: the visitor pressed Approve or Reject, so the question stops waiting. */
export function demoConversationFrames(
  conversation: DemoConversationData,
  asker: DemoConversationPerson | null,
  answer: DemoAnswer | null = null,
): StreamFrame[] {
  return buildStreamFrames(demoConversationThread(conversation, asker, answer ?? undefined), {
    partHoldMs: part => holdOf(part, answer !== null),
  });
}
