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
import type { ApprovalBlockVariant } from '../types';
import { toolPartsWaitingOnAnotherTier } from './tool-part-display';

/** Whether a message carries visible text. The top-anchor effect uses this to
 *  skip the metadata-only commit (empty assistant bubble) and wait until the
 *  body chunk has landed in the DOM. */
export function hasVisibleText(parts: readonly ChatPart[]): boolean {
  return parts.some(part => part.type === 'text' && part.text.length > 0);
}

/** No part that draws: only sources (which the body does not draw), text with nothing to show and, in the end client's
 *  chat, the assistant's reasoning. */
function drawsNoPart(message: ChatMessage, variant: ApprovalBlockVariant | undefined): boolean {
  return message.parts.every(
    part =>
      isSourcePart(part) ||
      (part.type === 'text' && part.text.trim() === '') ||
      (part.type === 'reasoning' && variant === 'client'),
  );
}

/** A turn that has drawn nothing of its own yet: no stage and no part. */
export function hasDrawnNothing(message: ChatMessage, variant: ApprovalBlockVariant | undefined): boolean {
  return (message.metadata?.progress?.length ?? 0) === 0 && drawsNoPart(message, variant);
}

/** A turn whose only cards wait on another tier: this side draws none of them, so a row would be a name with no body. */
export function holdsOnlyCardsOfAnotherTier(
  message: ChatMessage,
  displayApprovalTypes: readonly string[] | undefined,
): boolean {
  if ((message.metadata?.progress?.length ?? 0) > 0 || message.metadata?.finishReason === 'interrupted') return false;
  const waiting = toolPartsWaitingOnAnotherTier(message.parts, displayApprovalTypes);
  if (waiting.size === 0) return false;
  return message.parts.every(
    part =>
      isSourcePart(part) || (part.type === 'text' && part.text.length === 0) || (isToolPart(part) && waiting.has(part)),
  );
}

/**
 * The last part of a turn still working, when it does not say so. A single card that was approved and whose tool has not
 * answered: unlike a batch's row it has no icon of its own, and the turn's stage rows sit at the top of the message, above
 * the card. A tool that has answered: its row is done, and what follows it has not come yet.
 */
function leavesTurnUnsaid(part: ChatPart | undefined): boolean {
  if (!part || !isToolPart(part)) return false;
  if (part.state === 'output-available' || part.state === 'output-error' || part.state === 'output-denied') return true;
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

/** The turn's stages ended and nothing it writes has come: the model is thinking, and no row says so. */
function restsAfterItsStages(message: ChatMessage, variant: ApprovalBlockVariant | undefined): boolean {
  const stages = message.metadata?.progress ?? [];
  if (stages.length === 0 || stages.some(({ state }) => state === 'running')) return false;
  return drawsNoPart(message, variant);
}

/**
 * Whether a turn at work needs the thread to say so. Only while nothing it has drawn does: once a row at work lands (a
 * running stage or tool, thinking, text), that row says what the turn is doing, and a second indicator under it only
 * repeats it. A stage or a tool that has ended says nothing of the kind, and neither does the reasoning an end client is
 * not shown.
 */
export function turnNeedsLoader(
  messages: readonly ChatMessage[],
  writingIndex: number,
  variant: ApprovalBlockVariant | undefined,
): boolean {
  const writing: ChatMessage | undefined = messages[writingIndex];
  const last = writing?.parts[writing.parts.length - 1];
  if (isPausedOnApproval(last) || holdsAnswerInFlight(messages)) return false;
  if (writing?.role !== 'assistant' || hasDrawnNothing(writing, variant)) return true;
  if (restsAfterItsStages(writing, variant)) return true;
  return leavesTurnUnsaid(last) || (variant === 'client' && last?.type === 'reasoning');
}
