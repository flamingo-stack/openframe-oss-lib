/**
 * Which playbook run a thread is working on. One run is one plan, in the message it began in, and everything it runs is
 * filed there: after an answer it goes on in a later message and its plan moves where it stands. So a run is told from a
 * run the person walked away from by one thing, the question the assistant is answering: the one the plan came after, or
 * a later one whose answer moved the plan (`metadata.playbookRun`).
 *
 * Server-safe: no React, no browser APIs.
 */
import type { ChatMessage, ChatPart } from './chat-message';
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
      if (role === 'user') return { ...standing, current: metadata?.playbookRun === plan.id };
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
