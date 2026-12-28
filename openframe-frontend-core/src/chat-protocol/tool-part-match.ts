import { type ChatPart, type ChatToolPart, approvalBatchIdOf, isToolPart } from './chat-message';

/**
 * Does this chunk's id name this part: by its call, its approval, or the batch it is in? A row of a batch that needs no
 * approval of its own carries the batch on its metadata, so a denied batch takes that row with it: it will never run.
 */
export function toolPartMatches(part: ChatToolPart, id: string): boolean {
  if (part.toolCallId === id) return true;
  const approval = 'approval' in part ? part.approval : undefined;
  return approval?.id === id || approvalBatchIdOf(part) === id;
}

export function holdsToolPart(parts: readonly ChatPart[], id: string): boolean {
  return parts.some(part => isToolPart(part) && toolPartMatches(part, id));
}
