'use client';

/**
 * `<DemoConversation>`: one demo conversation, drawn with the product's own chat (`ChatMessageEnhanced`): the person's
 * request, the agent's answer, the run's steps (`PlaybookStepsCard`), ONE approval card on the step that waits, and the
 * agent's last word. A surface that plays it hands over the phase it is at; one that shows it finished hands over none.
 *
 * Its data is a playbook's story (`DemoConversationData`), so every site that tells one shows the same run.
 */

import { type ReactNode, useMemo } from 'react';

import type { ChatPart, ChatToolPart } from '../../chat-protocol/chat-message';
import type { ChatPlaybookStep, PlaybookStepState } from '../../chat-protocol/playbook';
import {
  DEMO_CONVERSATION_PHASES,
  type DemoConversationData,
  type DemoConversationPerson,
  type DemoConversationPhase,
} from '../../types/demo-conversation';
import { cn } from '../../utils/cn';
import { AgentAvatar } from '../agent-mark';
import { useLoadingScope } from '../ui/loading-scope';
import { ChatMessageEnhanced } from './chat-message-enhanced';
import { ChatMessageSkeleton } from './chat-message-skeleton';

/** The agents the chat draws by name; any other draws its own identity's picture. */
const CHAT_ASSISTANTS = ['fae', 'mingo'] as const;
type ChatAssistant = (typeof CHAT_ASSISTANTS)[number];
const assistantTypeOf = (slug: string): ChatAssistant | undefined => CHAT_ASSISTANTS.find(name => name === slug);

/** The lines an answer with its steps, and a last word, usually take. */
const ANSWER_SKELETON_LINES = 12;
const OUTCOME_SKELETON_LINES = 3;

/** The face beside an answer, as the chat draws it. */
const FACE_PX = 24;

const reached = (phase: DemoConversationPhase, at: DemoConversationPhase): boolean =>
  DEMO_CONVERSATION_PHASES.indexOf(phase) >= DEMO_CONVERSATION_PHASES.indexOf(at);

/** How a run of steps with nothing to ask reads: all done but the last, which still works until the run moves on. */
const runningSteps = (count: number, over: boolean): PlaybookStepState[] =>
  Array.from({ length: count }, (_, i) => (over || i < count - 1 ? 'done' : 'doing'));

/** The step that asks, by phase: asked for, then done, or still to do when the change is for later. */
function askingStepState(phase: DemoConversationPhase, scheduled: boolean): PlaybookStepState {
  if (reached(phase, 'settled')) return scheduled ? 'todo' : 'done';
  return phase === 'asking' ? 'waiting' : 'todo';
}

/**
 * The run's steps at this phase, in the order they happen: those before the question run after the answer, the one that
 * waits is asked about, and those after it run only once somebody said yes (never, while the change is for later).
 */
export function demoConversationSteps(
  conversation: Pick<DemoConversationData, 'run' | 'scheduled'>,
  phase: DemoConversationPhase,
): ChatPlaybookStep[] {
  const steps = conversation.run?.steps ?? [];
  const scheduled = !!conversation.scheduled;
  const asks = steps.findIndex(step => step.waitsForOk);
  const before = asks < 0 ? steps.length : asks;
  const after = asks < 0 ? 0 : steps.length - asks - 1;
  const states: PlaybookStepState[] = [
    ...runningSteps(before, phase !== 'answered'),
    ...(asks < 0 ? [] : [askingStepState(phase, scheduled)]),
    ...(reached(phase, 'settled') && !scheduled
      ? runningSteps(after, phase === 'closed')
      : Array.from({ length: after }, (): PlaybookStepState => 'todo')),
  ];
  return steps.map(({ text }, i) => ({ text, state: states[i] }));
}

/** The approval card's part: it waits, then says who said yes. */
function approvalPart(
  id: string,
  approval: NonNullable<DemoConversationData['approval']>,
  answered: boolean,
): ChatPart {
  const base = {
    type: 'dynamic-tool',
    toolName: id,
    toolCallId: id,
    title: '',
    input: {},
    ...(approval.approvedBy ? { toolMetadata: { resolvedByName: approval.approvedBy } } : {}),
  } as const;
  const request = { id, requestReason: approval.question };
  const part: ChatToolPart = answered
    ? { ...base, state: 'approval-responded', approval: { ...request, approved: true } }
    : { ...base, state: 'approval-requested', approval: request };
  return part;
}

/** The box of something done with no steps to show: what it was, and how it reads ("Fixed on its own"). */
function donePart(id: string, done: DemoConversationDone): ChatPart {
  return {
    type: 'dynamic-tool',
    toolName: id,
    toolCallId: id,
    title: done.title,
    input: {},
    state: 'output-available',
    output: undefined,
    toolMetadata: { integratedToolType: '', toolExplanation: done.title, statusLabel: done.label },
  };
}

export interface DemoConversationDone {
  title: string;
  label: string;
}

export interface DemoConversationProps {
  conversation: DemoConversationData;
  /** The agent that answers: its slug and name, as its identity states them. */
  agent: { slug: string; name: string };
  /** Who asks. Null: nobody did. */
  asker: DemoConversationPerson | null;
  /** How far it has come. Default `closed`: the whole conversation. */
  phase?: DemoConversationPhase;
  /** What was done, as the chat's own box, once it is settled: for a run that shows no steps. */
  done?: DemoConversationDone | null;
  /** The approval card's yes. Left out, the card is a picture of one and answers nothing. */
  onApprove?: () => void;
  /** Each person's name beside their face (a conversation read on its own). */
  names?: boolean;
  /** A window with no room for the whole run: its steps make way for the question, or for what was done, once there is one. */
  compact?: boolean;
  /** Said first, above the request ("How can I help?"). */
  greeting?: string | null;
  /** The class each message arrives with (a fade, on a surface that plays). */
  messageClassName?: string;
  className?: string;
}

export function DemoConversation({
  conversation,
  agent,
  asker,
  phase = 'closed',
  done,
  onApprove,
  names = false,
  compact = false,
  greeting,
  messageClassName,
  className,
}: DemoConversationProps) {
  // A part holds no callback: what a card's button does is the thread's. Nothing answers a "no" in a demo.
  const actions = useMemo(() => (onApprove ? { approve: onApprove } : undefined), [onApprove]);
  const assistantType = assistantTypeOf(agent.slug);
  const { id, request, reply, run, approval, outcome } = conversation;
  const loading = useLoadingScope();
  if (loading)
    return (
      <div className={cn('flex min-w-0 flex-col', className)}>
        <ChatMessageSkeleton isUser showTime={false} bodyLines={1} />
        <ChatMessageSkeleton showTime={false} bodyLines={ANSWER_SKELETON_LINES} />
        <ChatMessageSkeleton showTime={false} bodyLines={OUTCOME_SKELETON_LINES} />
      </div>
    );

  const asked = !!approval && reached(phase, 'asking');
  const finished = !!done && reached(phase, 'settled');
  const answer: ChatPart[] = [];
  if (reply) answer.push({ type: 'text', text: reply });
  if (run && run.steps.length > 0 && !(compact && (asked || finished)))
    answer.push({
      type: 'data-playbook-steps',
      id: `${id}-steps`,
      data: {
        ref: '',
        title: run.title,
        playbookId: id,
        version: 1,
        steps: demoConversationSteps(conversation, phase),
      },
    });
  if (asked) answer.push(approvalPart(id, approval, reached(phase, 'settled')));
  if (finished) answer.push(donePart(id, done));

  // A turn that follows the agent's own is the same speaker carrying on: no second face.
  const agentTurn = (key: string, parts: ChatPart[], continues = false): ReactNode => (
    <ChatMessageEnhanced
      key={key}
      role="assistant"
      showAvatar={!continues}
      nameEveryTurn={names && !continues}
      assistantType={assistantType}
      assistantIcon={assistantType ? undefined : <AgentAvatar agent={agent.slug} size={FACE_PX} />}
      name={agent.name}
      parts={parts}
      actions={actions}
      approvalVariant="client"
      className={messageClassName}
    />
  );

  return (
    <div className={cn('flex min-w-0 flex-col', className)}>
      {greeting && agentTurn('greeting', [{ type: 'text', text: greeting }])}
      {request && asker && (
        <ChatMessageEnhanced
          role="user"
          name={asker.name}
          nameEveryTurn={names}
          avatar={asker.avatarUrl}
          parts={[{ type: 'text', text: request }]}
          className={messageClassName}
        />
      )}
      {reached(phase, 'answered') && answer.length > 0 && agentTurn('answer', answer)}
      {reached(phase, 'closed') &&
        outcome &&
        agentTurn('outcome', [{ type: 'text', text: outcome }], answer.length > 0)}
    </div>
  );
}
