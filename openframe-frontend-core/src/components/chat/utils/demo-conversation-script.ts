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
/** Time to read an answer before the next question. */
const ANSWER_READ_MS = 2000;

const workMs = (text: string): number =>
  Math.min(STEP_MAX_MS, Math.max(STEP_MIN_MS, text.split(/\s+/).length * STEP_WORD_MS));

const runIdOf = (conversationId: string): string => `${conversationId}-steps`;

/** The step card with the step at `at` in `state`, the ones before it done and the ones after it to come. */
function stepsPart({ id, run }: DemoConversationData, at: number, state: PlaybookStepState): ChatPlaybookStepsPart {
  return {
    type: 'data-playbook-steps',
    id: runIdOf(id),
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

/** The approval card, in the step that asks: it waits (`answer` null), then says who said yes, or that it was refused. */
function approvalPart(
  id: string,
  { question, approvedBy }: NonNullable<DemoConversationData['approval']>,
  step: number,
  answer: DemoAnswer | null,
): ChatToolPart {
  const base = {
    type: 'dynamic-tool',
    toolName: id,
    toolCallId: `${id}-approval`,
    title: '',
    input: {},
    toolMetadata: {
      playbookStep: { runId: runIdOf(id), step },
      ...(answer === 'approved' && approvedBy ? { resolvedByName: approvedBy } : {}),
    },
  } as const;
  const approval = { id: `${id}-approval`, requestReason: question };
  if (answer === null) return { ...base, state: 'approval-requested', approval };
  if (answer === 'rejected') return { ...base, state: 'output-denied', approval: { ...approval, approved: false } };
  return { ...base, state: 'approval-responded', approval: { ...approval, approved: true } };
}

const say = (text: string): ChatPart => ({ type: 'text', text });

/** The agent's turn, part by part. It asks once, before the first step that waits, for all that follow. */
function answerParts(conversation: DemoConversationData, answer: DemoAnswer): ChatPart[] {
  const { id, reply, run, findings, approval, outcome, scheduled } = conversation;
  const steps = run?.steps ?? [];
  const asksAt = approval ? steps.findIndex(step => step.waitsForOk) : -1;
  // Refused, the step stops there. Approved for later, it stays to do, and the last word says when.
  const endsAt = asksAt !== -1 && (answer === 'rejected' || scheduled) ? asksAt : steps.length;

  const parts: ChatPart[] = reply ? [say(reply)] : [];
  for (let at = 0; at <= Math.min(endsAt, steps.length - 1); at++) {
    if (at === asksAt && approval) {
      parts.push(stepsPart(conversation, at, 'waiting'));
      if (findings) parts.push(say(findings));
      parts.push(approvalPart(id, approval, at, null), approvalPart(id, approval, at, answer));
      // The step moves with the yes, then the agent says so.
      if (approval.approved && answer === 'approved')
        parts.push(stepsPart(conversation, at, at < endsAt ? 'doing' : 'todo'), say(approval.approved));
    }
    if (at < endsAt) parts.push(stepsPart(conversation, at, 'doing'));
  }
  if (steps.length > 0) parts.push(stepsPart(conversation, endsAt, answer === 'rejected' ? 'stopped' : 'todo'));
  if (findings && asksAt === -1) parts.push(say(findings));
  const lastWord = answer === 'rejected' ? REJECTED_TEXT : outcome;
  if (lastWord) parts.push(say(lastWord));
  return parts;
}

export interface DemoThreadOptions {
  asker?: DemoConversationPerson | null;
  /** What a visitor answered; the demo's own answer is yes. */
  answer?: DemoAnswer | null;
  /** When the conversation takes place, which every message says (ISO). */
  at?: string;
}

/** The whole thread, as a script. A refused run ends with its last word: what follows is about the change that was made. */
export function demoConversationThread(
  conversation: DemoConversationData,
  { asker, answer, at }: DemoThreadOptions = {},
): ChatMessage[] {
  const { id, greeting, request, followUps = [] } = conversation;
  const asked = (key: string, text: string): ChatMessage => ({
    id: `${id}-${key}`,
    role: 'user',
    metadata: { createdAt: at, author: { name: asker?.name, avatar: asker?.avatarUrl } },
    parts: [say(text)],
  });
  const answered = (key: string, parts: ChatPart[]): ChatMessage => ({
    id: `${id}-${key}`,
    role: 'assistant',
    metadata: { createdAt: at },
    parts,
  });
  const answers = answerParts(conversation, answer ?? 'approved');
  return [
    ...(greeting ? [answered('greeting', [say(greeting)])] : []),
    ...(request ? [asked('asked', request)] : []),
    ...(answers.length > 0 ? [answered('answer', answers)] : []),
    ...(answer === 'rejected' ? [] : followUps).flatMap((followUp, i) => [
      asked(`asked-${i}`, followUp.request),
      answered(`answer-${i}`, [say(followUp.reply)]),
    ]),
  ];
}

/** How long each card holds: a step while it works, a question until it is answered (`answered`: a visitor just did).
 *  It speaks while it works: a card with words right after it (`next`) holds nothing up. */
function holdOf(part: ChatPart, next: ChatPart | undefined, answered: boolean): number | undefined {
  if (part.type === 'data-playbook-steps') {
    const active = part.data.steps.find(step => step.state === 'doing' || step.state === 'waiting');
    if (!active) return SETTLED_MS;
    if (active.state === 'waiting') return WAITING_MS;
    return next?.type === 'text' ? 0 : workMs(active.text);
  }
  if (part.type !== 'dynamic-tool') return undefined;
  // The card says how it was answered and the step moves with it, at once.
  return part.state === 'approval-requested' && !answered ? ASKED_MS : 0;
}

/** The conversation, ready to play. An `answer` the visitor gave stops the question from waiting. */
export function demoConversationFrames(
  conversation: DemoConversationData,
  options: DemoThreadOptions = {},
): StreamFrame[] {
  const thread = demoConversationThread(conversation, options);
  const parts = thread.flatMap(message => message.parts);
  return buildStreamFrames(thread, {
    partHoldMs: part => holdOf(part, parts[parts.indexOf(part) + 1], !!options.answer),
    answerHoldMs: ANSWER_READ_MS,
  });
}
