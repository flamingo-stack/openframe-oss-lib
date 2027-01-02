/** What a turn has drawn so far, which says whether the thread still has to say that it is working. */
import {
  type ChatMessage,
  type ChatPart,
  approvalAnswerInFlight,
  approvalBatchIdOf,
  approvalStatusOf,
  isSourcePart,
  isToolPart,
} from '../../../chat-protocol/chat-message';
import { currentPlanOf, isActiveStep, isPlaybookPlan, planAsDrawn } from '../../../chat-protocol/playbook-run';
import { chatProgressLabel } from '../../../chat-protocol/progress';
import type { ApprovalBlockVariant } from '../types';
import { toolPartsWaitingOnAnotherTier } from './tool-part-display';

/** Whether a message carries visible text. The top-anchor effect uses this to
 *  skip the metadata-only commit (empty assistant bubble) and wait until the
 *  body chunk has landed in the DOM. */
export function hasVisibleText(parts: readonly ChatPart[]): boolean {
  return parts.some(part => part.type === 'text' && part.text.length > 0);
}

/** A part the body never draws: a source, and text with nothing to show. */
const isUndrawn = (part: ChatPart): boolean => isSourcePart(part) || (part.type === 'text' && part.text.trim() === '');

/** The last part of a turn that is on the page: what the reader sees it doing. */
export const lastDrawnPart = (parts: readonly ChatPart[]): ChatPart | undefined =>
  parts.filter(part => !isUndrawn(part)).slice(-1)[0];

/** A turn that has drawn nothing of its own yet: only parts that are never drawn and, in the end client's chat, the
 *  assistant's reasoning. Its stages are the thread's working line, never a row. */
export function hasDrawnNothing(message: ChatMessage, variant: ApprovalBlockVariant | undefined): boolean {
  return message.parts.every(part => isUndrawn(part) || (part.type === 'reasoning' && variant === 'client'));
}

/** An answer that went on with a playbook run and wrote nothing of its own: its work is drawn under the plan, in an
 *  earlier message. A cut one keeps its row, where the reader learns the answer never came. */
export function isDrawnUnderEarlierPlan(messages: readonly ChatMessage[], index: number): boolean {
  const { role, parts, metadata } = messages[index];
  const blank = role === 'assistant' && parts.length === 0 && metadata?.finishReason !== 'interrupted';
  return blank && currentPlanOf(messages.slice(0, index + 1)) !== undefined;
}

/** A turn whose only cards wait on another tier: this side draws none of them, so a row would be a name with no body. */
export function holdsOnlyCardsOfAnotherTier(
  message: ChatMessage,
  displayApprovalTypes: readonly string[] | undefined,
): boolean {
  if (message.metadata?.finishReason === 'interrupted') return false;
  const waiting = toolPartsWaitingOnAnotherTier(message.parts, displayApprovalTypes);
  if (waiting.size === 0) return false;
  return message.parts.every(
    part =>
      isSourcePart(part) || (part.type === 'text' && part.text.length === 0) || (isToolPart(part) && waiting.has(part)),
  );
}

/**
 * The last part of a turn still working, when it does not say so. A single card that was approved and whose tool has not
 * answered: unlike a batch's row it has no icon of its own. A plan that draws no step at work: the last is done, or one has
 * failed. A tool that has answered: its row is done, and what follows it has not come yet. Record cards: they are finished
 * the moment they are drawn.
 */
function leavesTurnUnsaid(parts: readonly ChatPart[]): boolean {
  const part = lastDrawnPart(parts);
  if (!part) return false;
  if (part.type === 'data-record-cards') return true;
  if (isPlaybookPlan(part)) return !planAsDrawn(part, parts, true).data.steps.some(isActiveStep);
  if (!isToolPart(part)) return false;
  const callEnded =
    part.state === 'output-available' || part.state === 'output-error' || part.state === 'output-denied';
  if (callEnded) return true;
  return part.state === 'approval-responded' && part.approval.approved && approvalBatchIdOf(part) === undefined;
}

/** A card somewhere in the thread says Approving: it speaks for the turn, and a loader appearing would move it. */
function holdsAnswerInFlight(messages: readonly ChatMessage[]): boolean {
  return messages.some(message => message.parts.some(part => isToolPart(part) && approvalAnswerInFlight(part)));
}

/** The turn is PAUSED on its reader: its last part is a card that waits for an answer. */
function isPausedOnApproval(part: ChatPart | undefined): boolean {
  if (part?.type === 'data-escalation-offer') return part.data.status === 'pending';
  return !!part && isToolPart(part) && approvalStatusOf(part) === 'pending';
}

/** Whether the thread's last message ends on a card that waits for its reader. */
export const pausedOnReader = (messages: readonly ChatMessage[]): boolean =>
  isPausedOnApproval(messages[messages.length - 1]?.parts.slice(-1)[0]);

/** A plan nothing has moved yet: it says what will be done, so what the turn is doing now is still the stage's to say. */
const isUntouchedPlan = (part: ChatPart): boolean =>
  isPlaybookPlan(part) && part.data.steps.every(({ state }) => state === 'todo' || state === 'explained');

/**
 * What the thread's working line says about a turn that has drawn nothing yet, or only the plan it is about to follow: its
 * newest stage, which stays until the first words or the plan's first step take its place. Undefined before the first
 * stage, once the turn draws and after a stage failed.
 */
export function workingLineOf(
  message: ChatMessage | undefined,
  variant: ApprovalBlockVariant | undefined,
): string | undefined {
  if (message?.role !== 'assistant') return undefined;
  const drawn = { ...message, parts: message.parts.filter(part => !isUntouchedPlan(part)) };
  if (!hasDrawnNothing(drawn, variant)) return undefined;
  const stage = message.metadata?.progress?.slice(-1)[0];
  return stage && stage.state !== 'failed' ? chatProgressLabel(stage) : undefined;
}

/**
 * Whether a turn at work needs the thread to say so. Only while nothing it has drawn does: once a row at work lands (a
 * running tool, thinking, text), that row says what the turn is doing, and a second indicator under it only repeats it. A
 * tool that has ended says nothing of the kind, and neither does the reasoning an end client is not shown, nor text that
 * has stopped growing (`textStands`).
 */
export function turnNeedsLoader(
  messages: readonly ChatMessage[],
  writingIndex: number,
  variant: ApprovalBlockVariant | undefined,
  textStands = false,
): boolean {
  const writing: ChatMessage | undefined = messages[writingIndex];
  const last = lastDrawnPart(writing?.parts ?? []);
  const waitingOnApproval = isPausedOnApproval(last) || holdsAnswerInFlight(messages);
  if (waitingOnApproval) return false;
  const noVisibleAnswer = writing?.role !== 'assistant' || hasDrawnNothing(writing, variant);
  if (noVisibleAnswer || workingLineOf(writing, variant) !== undefined) return true;
  if (last?.type === 'text') return textStands;
  return leavesTurnUnsaid(writing.parts) || (variant === 'client' && last?.type === 'reasoning');
}
