/**
 * Which playbook run a thread is working on. One run is one plan, in the message it began in, and everything it runs is
 * filed there: after an answer it goes on in a later message and its plan moves where it stands. So a run is told from a
 * run the person walked away from by one thing, the question the assistant is answering: the one the plan came after, or
 * a later one whose answer moved the plan (`metadata.playbookRun`).
 *
 * Server-safe: no React, no browser APIs.
 */
import { joinToolCall } from './apply-chunk';
import { type ChatMessage, type ChatPart, type ChatToolPart, isToolPart } from './chat-message';
import { sameValue } from './copy-on-write';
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

const lastQuestionIndex = (messages: readonly ChatMessage[]): number =>
  messages.reduce((last, { role }, index) => (role === 'user' ? index : last), -1);

/** The run the assistant's latest turn works on, or undefined. */
export function currentPlanOf(messages: readonly ChatMessage[]): ThreadPlan | undefined {
  const asked = lastQuestionIndex(messages);
  return plansOf(messages).find(
    ({ plan, index }) => index > asked || messages[asked]?.metadata?.playbookRun === plan.id,
  );
}

/**
 * The step a call made now belongs to: the one being done or waiting for the reader, else the next to do, because an
 * assistant often runs something before it reports the step, or after it said that it waits. -1 when there is none: the
 * run was stopped or is over.
 */
function stepOfNextCall(steps: readonly ChatPlaybookStep[]): number {
  const firstIn = (wanted: ChatPlaybookStep['state']) => steps.findIndex(({ state }) => state === wanted);
  const active = [firstIn('doing'), firstIn('waiting')].find(index => index !== -1);
  if (active !== undefined) return active;
  return firstIn('stopped') === -1 ? firstIn('todo') : -1;
}

/** The step at work in the run at work, as its calls are stamped with it, and the message of its plan. */
export function stepAtWorkOf(
  messages: readonly ChatMessage[],
): { index: number; playbookStep: { runId: string; step: number } } | undefined {
  const found = currentPlanOf(messages);
  const step = found ? stepOfNextCall(found.plan.data.steps) : -1;
  if (!found || step === -1) return undefined;
  return { index: found.index, playbookStep: { runId: found.plan.id, step } };
}

/** Whether a part is a call that run made: THE rule, for the thread's folding and for its layout. */
export const isCallOfRun = (part: ChatPart, runId: string): boolean =>
  isToolPart(part) && part.toolMetadata?.playbookStep?.runId === runId;

/**
 * A plan as it is drawn. The step the next call belongs to is being done from its first call, before the assistant reports
 * it, and for as long as the assistant works on the run (`atWork`): a step it has said waits is not waiting until it stops,
 * and between two steps the next one has begun. After a step that failed it may only be saying so, so the next one waits
 * for its first call. The same plan is returned when that changes nothing. `parts`: the message of the plan and its calls.
 */
export function planAsDrawn(
  plan: ChatPlaybookStepsPart,
  parts: readonly ChatPart[],
  atWork: boolean,
): ChatPlaybookStepsPart {
  const { steps } = plan.data;
  const next = stepOfNextCall(steps);
  const state = steps[next]?.state;
  if (state !== 'todo' && state !== 'waiting') return plan;
  const ran = parts.some(
    part => isToolPart(part) && isCallOfRun(part, plan.id) && part.toolMetadata?.playbookStep?.step === next,
  );
  const worksOnIt = atWork && steps[next - 1]?.state !== 'failed';
  const begun = state === 'todo' ? ran || worksOnIt : atWork;
  if (!begun) return plan;
  const drawn = steps.map((step, index): ChatPlaybookStep => (index === next ? { ...step, state: 'doing' } : step));
  return { ...plan, data: { ...plan.data, steps: drawn } };
}

function appendCalls(parts: ChatPart[], calls: Iterable<ChatToolPart>): ChatPart[] {
  const joined = parts.slice();
  const positions = new Map<string, number>();
  parts.forEach((part, index) => {
    if (isToolPart(part)) positions.set(part.toolCallId, index);
  });
  function appendOrMergeCall(call: ChatToolPart): void {
    const index = positions.get(call.toolCallId);
    if (index === undefined) {
      positions.set(call.toolCallId, joined.length);
      joined.push(call);
      return;
    }
    const earlier = joined[index];
    if (isToolPart(earlier)) joined[index] = joinToolCall(earlier, call);
  }

  for (const call of calls) appendOrMergeCall(call);
  return joined;
}

/** The thread with the calls of messages `from` to `to` (there up to part `end`) that are in no step filed under a step of
 *  the run whose plan is in message `holder`: an assistant often looks something up before it reports that it goes on. */
function withEarlyCallsFiled(
  thread: readonly ChatMessage[],
  { holder, from, to, end }: { holder: number; from: number; to: number; end: number },
  playbookStep: { runId: string; step: number },
): ChatMessage[] {
  const early: ChatToolPart[] = [];
  const isEarly = (part: ChatPart, index: number, place: number): part is ChatToolPart =>
    isToolPart(part) && !part.toolMetadata?.playbookStep && (index < to || place < end);
  const rest = thread.map((message, index) => {
    if (index < from || index > to) return message;
    const kept: ChatPart[] = [];
    message.parts.forEach((part, place) => {
      if (isEarly(part, index, place)) early.push({ ...part, toolMetadata: { ...part.toolMetadata, playbookStep } });
      else kept.push(part);
    });
    return kept.length < message.parts.length ? { ...message, parts: kept } : message;
  });
  if (early.length === 0) return rest;
  return rest.map((message, index) =>
    index === holder ? { ...message, parts: appendCalls(message.parts, early) } : message,
  );
}

/** The step that calls made before the run moved from `before` to `after` belong to, or undefined. */
function stepOfEarlyCalls(before: ChatPlaybookStepsPart, after: ChatPlaybookStepsPart) {
  const step = [before, after].map(({ data }) => stepOfNextCall(data.steps)).find(index => index !== -1);
  return step === undefined ? undefined : { runId: after.id, step };
}

const planIn = ({ parts }: ChatMessage, runId: string): ChatPlaybookStepsPart | undefined =>
  parts.find((part): part is ChatPlaybookStepsPart => isPlaybookPlan(part) && part.id === runId);

/**
 * The thread after an answer moved the run whose plan is in message `holder`: the question it answers is marked as one that
 * run went on with, and what it ran before it said so is filed with the run. A page of history can begin after that
 * question: then the plan's own message says it moved. `before`: the thread the move was applied to.
 */
export function withRunOfLastQuestion(
  before: readonly ChatMessage[],
  messages: ChatMessage[],
  holder: number,
  runId: string,
): ChatMessage[] {
  const asked = lastQuestionIndex(messages);
  const marked = asked === -1 ? holder : asked;
  if (messages[marked].metadata?.playbookRun === runId) return messages;
  const thread = messages.map((message, index) =>
    index === marked ? { ...message, metadata: { ...message.metadata, playbookRun: runId } } : message,
  );
  const [stood, stands] = [planIn(before[holder], runId), planIn(messages[holder], runId)];
  const step = stood && stands && asked > holder ? stepOfEarlyCalls(stood, stands) : undefined;
  if (!step) return thread;
  const to = thread.length - 1;
  return withEarlyCallsFiled(thread, { holder, from: asked + 1, to, end: thread[to].parts.length }, step);
}

function withoutStep(call: ChatToolPart): ChatToolPart {
  const { playbookStep: _step, ...toolMetadata } = call.toolMetadata ?? {};
  return { ...call, toolMetadata };
}

function splitPlanUpdate(source: ChatPart[], plan: ChatPlaybookStepsPart, continuesRun: boolean) {
  const calls: ChatToolPart[] = [];
  const parts: ChatPart[] = [];
  function filePart(part: ChatPart): void {
    if (part === plan) return;
    const belongsToRun = isToolPart(part) && isCallOfRun(part, plan.id);
    if (!belongsToRun) parts.push(part);
    else if (continuesRun) calls.push(part);
    else parts.push(withoutStep(part));
  }
  for (const part of source) filePart(part);
  return { calls, parts };
}

/**
 * A thread put together from what was stored, with one plan per run. A stored row holds the plan as its own answer left it,
 * and a page of history knows nothing of the page before it, so a run that went on is there several times: the first one
 * stands, moved on by the later ones. An answer that held nothing else goes, unless it is still being written (`writingId`).
 * The same thread is returned when no run is there twice.
 */
export function withOnePlanPerRun(messages: ChatMessage[], writingId: string | null = null): ChatMessage[] {
  let thread = messages.slice();
  const holders = new Map<string, number>();
  let asked = -1;
  function mergePlanUpdate(holder: number, from: number, news: ChatPlaybookStepsPart): void {
    const original = thread[holder];
    const held = original.parts.find(
      (part): part is ChatPlaybookStepsPart => isPlaybookPlan(part) && part.id === news.id,
    );
    if (!held) return;
    const changed = !sameValue(held.data.steps, news.data.steps);
    const question = thread[asked];
    const resumed = asked <= holder || question.metadata?.playbookRun === news.id;
    const continuesRun = changed || resumed || thread[from].metadata?.playbookRun === news.id;
    const early = continuesRun && !resumed ? stepOfEarlyCalls(held, news) : undefined;
    if (early) {
      const end = thread[from].parts.indexOf(news);
      thread = withEarlyCallsFiled(thread, { holder, from: asked + 1, to: from, end }, early);
    }
    const { calls, parts } = splitPlanUpdate(thread[from].parts, news, continuesRun);
    thread[from] = { ...thread[from], parts };
    if (!continuesRun) return;
    if (!resumed) thread[asked] = { ...question, metadata: { ...question.metadata, playbookRun: news.id } };
    const updated = thread[holder].parts.map(part => (part === held ? { ...held, data: news.data } : part));
    thread[holder] = { ...thread[holder], parts: appendCalls(updated, calls) };
  }

  function registerPlan(plan: ChatPlaybookStepsPart, index: number): void {
    const holder = holders.get(plan.id);
    if (holder === undefined) holders.set(plan.id, index);
    else if (holder !== index) mergePlanUpdate(holder, index, plan);
  }
  messages.forEach((message, index) => {
    if (message.role === 'user') asked = index;
    for (const plan of message.parts.filter(isPlaybookPlan)) registerPlan(plan, index);
  });
  if (thread.every((message, index) => message === messages[index])) return messages;
  return thread.filter(
    ({ id, parts }, index) => parts.length > 0 || id === writingId || messages[index].parts.length === 0,
  );
}

/**
 * Two pages of a history as one thread. The later page was read without the plan, so what a step cut by the page's edge
 * went on to run carries no step: those calls, up to the next plan or question, are filed under the step the earlier page
 * left under way, as they are live.
 */
export function withEarlierPage(earlier: ChatMessage[], later: ChatMessage[], writingId: string | null): ChatMessage[] {
  const atWork = stepAtWorkOf(earlier);
  if (!atWork) return withOnePlanPerRun([...earlier, ...later], writingId);

  const parts = later.flatMap<ChatPart | 'question'>(({ role, parts: read }) =>
    role === 'user' ? ['question'] : read,
  );
  const end = parts.findIndex(part => part === 'question' || isPlaybookPlan(part));
  const cut = new Map<ChatPart, ChatToolPart>();
  const { playbookStep } = atWork;
  const pageStart = end === -1 ? parts : parts.slice(0, end);
  const unassigned = (part: ChatPart | 'question'): part is ChatToolPart =>
    part !== 'question' && isToolPart(part) && !part.toolMetadata?.playbookStep;
  for (const part of pageStart.filter(unassigned)) {
    cut.set(part, { ...part, toolMetadata: { ...part.toolMetadata, playbookStep } });
  }
  const holder = (message: ChatMessage, index: number): ChatMessage =>
    index === atWork.index ? { ...message, parts: appendCalls(message.parts, cut.values()) } : message;
  const rest = later.flatMap(message => {
    const kept = message.parts.filter(part => !cut.has(part));
    if (kept.length === message.parts.length) return [message];
    return kept.length > 0 || message.id === writingId ? [{ ...message, parts: kept }] : [];
  });
  return withOnePlanPerRun([...(cut.size > 0 ? earlier.map(holder) : earlier), ...rest], writingId);
}
