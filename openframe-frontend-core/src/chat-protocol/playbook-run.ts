/**
 * Which playbook run a thread is working on. One run is one plan, in the message it began in, and everything it runs is
 * filed there: after an answer it goes on in a later message and its plan moves where it stands. So a run is told from a
 * run the person walked away from by one thing, the question the assistant is answering: the one the plan came after, or
 * a later one whose answer moved the plan (`metadata.playbookRun`).
 *
 * Server-safe: no React, no browser APIs.
 */
import { type ChatMessage, type ChatPart, isToolPart } from './chat-message';
import type { ChatPlaybookStep, ChatPlaybookStepsPart } from './playbook';

/** A plan and where it is in the thread. */
export interface ThreadPlan {
  index: number;
  plan: ChatPlaybookStepsPart;
}

/** How a run stands. `stopped`: an answer that worked on it was ended by hand. */
export interface PlaybookRunStanding {
  /** The assistant's latest turn works on it. */
  current: boolean;
  stopped: boolean;
}

export const isPlaybookPlan = (part: ChatPart): part is ChatPlaybookStepsPart => part.type === 'data-playbook-steps';

/** The step a run is at: being done, or waiting for the reader. */
export const isActiveStep = ({ state }: ChatPlaybookStep): boolean => state === 'doing' || state === 'waiting';

/** Every plan of the thread, newest first. */
export function plansOf(messages: readonly ChatMessage[]): ThreadPlan[] {
  return messages.flatMap(({ parts }, index) => parts.filter(isPlaybookPlan).map(plan => ({ index, plan }))).reverse();
}

export function standingOf(messages: readonly ChatMessage[], { index, plan }: ThreadPlan): PlaybookRunStanding {
  return messages.slice(index).reduce<PlaybookRunStanding>(
    (standing, { role, metadata }) => {
      if (role === 'user') {
        const current = metadata?.playbookRun === plan.id;
        // Taken up again, it is no longer stopped.
        return { current, stopped: standing.stopped && !current };
      }
      return standing.current && metadata?.aborted ? { ...standing, stopped: true } : standing;
    },
    { current: true, stopped: false },
  );
}

/** The run the assistant's latest turn works on, or undefined. */
export const currentPlanOf = (messages: readonly ChatMessage[]): ThreadPlan | undefined =>
  plansOf(messages).find(found => standingOf(messages, found).current);

/** The thread after its last answer moved the run whose plan is in message `holder`: a question asked since the plan is
 *  marked as the one that run went on with. */
export function withRunOfLastQuestion(messages: ChatMessage[], holder: number, runId: string): ChatMessage[] {
  const asked = messages.reduce((last, { role }, index) => (role === 'user' ? index : last), -1);
  if (asked <= holder || messages[asked].metadata?.playbookRun === runId) return messages;
  return messages.map((message, index) =>
    index === asked ? { ...message, metadata: { ...message.metadata, playbookRun: runId } } : message,
  );
}

const isOfRun = (part: ChatPart, runId: string): boolean =>
  isPlaybookPlan(part) ? part.id === runId : isToolPart(part) && part.toolMetadata?.playbookStep?.runId === runId;

/** The thread with a run's news in message `from` moved to the message that holds its plan. */
function withNewsMoved(
  messages: ChatMessage[],
  holder: number,
  from: number,
  news: ChatPlaybookStepsPart,
): ChatMessage[] {
  const held = messages[holder].parts.find(
    (part): part is ChatPlaybookStepsPart => isPlaybookPlan(part) && part.id === news.id,
  );
  const calls = messages[from].parts.filter(part => !isPlaybookPlan(part) && isOfRun(part, news.id));
  const moved = messages.map((message, index) => {
    if (index === from) return { ...message, parts: message.parts.filter(part => !isOfRun(part, news.id)) };
    if (index !== holder) return message;
    return {
      ...message,
      parts: [...message.parts.map(part => (part === held ? { ...held, data: news.data } : part)), ...calls],
    };
  });
  const wentOn = JSON.stringify(held?.data.steps) !== JSON.stringify(news.data.steps);
  return wentOn ? withRunOfLastQuestion(moved, holder, news.id) : moved;
}

/**
 * A thread put together from what was stored, with one plan per run. A stored row holds the plan as its own answer left it,
 * and a page of history knows nothing of the page before it, so a run that went on is there several times: the first one
 * stands, moved on by the later ones. An answer that held nothing else goes, unless it is still being written (`writingId`).
 * The same thread is returned when no run is there twice.
 */
export function withOnePlanPerRun(messages: ChatMessage[], writingId: string | null = null): ChatMessage[] {
  const thread = messages.reduce<ChatMessage[]>((read, message) => {
    const from = read.length;
    return message.parts.filter(isPlaybookPlan).reduce(
      (list, plan) => {
        const holder = read.findIndex(({ parts }) => parts.some(part => isPlaybookPlan(part) && part.id === plan.id));
        return holder === -1 ? list : withNewsMoved(list, holder, from, plan);
      },
      [...read, message],
    );
  }, []);
  if (thread.every((message, index) => message === messages[index])) return messages;
  return thread.filter(
    ({ id, parts }, index) => parts.length > 0 || id === writingId || messages[index].parts.length === 0,
  );
}
