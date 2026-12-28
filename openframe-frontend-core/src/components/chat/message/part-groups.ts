import {
  type ChatAskPart,
  type ChatPart,
  type ChatToolPart,
  approvalBatchIdOf,
  isToolPart,
} from '../../../chat-protocol/chat-message';

/**
 * A RUN of consecutive `data-ask` parts is one paged card, not a stack of near-identical ones. Returns the run keyed by
 * the index of its FIRST part; the render draws the card there and skips every later index of the same run (an ask index
 * missing from this map is a tail member).
 */
export function groupAskRuns(parts: readonly ChatPart[]): Map<number, ChatAskPart['data'][]> {
  const runs = new Map<number, ChatAskPart['data'][]>();
  let headIndex = -1;
  function addQuestion(part: ChatPart, index: number): void {
    if (part.type !== 'data-ask') {
      headIndex = -1;
      return;
    }
    if (headIndex === -1) {
      headIndex = index;
      runs.set(index, [part.data]);
      return;
    }
    runs.get(headIndex)?.push(part.data);
  }
  parts.forEach(addQuestion);
  return runs;
}

/**
 * The tool parts of each batch, keyed by the index of the batch's FIRST part: the renderer draws a run with one
 * `batchId` as one card, wherever its rows sit, and skips every later index of the batch.
 */
export function groupBatches(parts: readonly ChatPart[]): Map<number, ChatToolPart[]> {
  const heads = new Map<string, number>();
  const batches = new Map<number, ChatToolPart[]>();
  function addBatchMember(part: ChatPart, index: number): void {
    if (!isToolPart(part)) return;
    const batchId = approvalBatchIdOf(part);
    if (batchId === undefined) return;
    const head = heads.get(batchId);
    if (head === undefined) {
      heads.set(batchId, index);
      batches.set(index, [part]);
    } else {
      batches.get(head)?.push(part);
    }
  }
  parts.forEach(addBatchMember);
  return batches;
}
