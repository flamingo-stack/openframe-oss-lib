/**
 * The ONE list rule over {@link applyChunk}: a chunk that resolves something finds it across messages, newest first; what a
 * playbook run does goes to the message that holds its plan; everything else goes to the message being built.
 *
 * Copy-on-write like the part rules, and as server-safe.
 */
import { type WireState, applyChunk } from './apply-chunk';
import type { ChatMessage, ChatMessageMetadata, ChatPart, ChatProgressRow } from './chat-message';
import { mergeDeep, replaceAt, sameValue } from './copy-on-write';
import { currentPlanOf, withRunOfLastQuestion } from './playbook-run';
import { holdsToolPart } from './tool-part-match';
import type { ChatProgressChunk, UiChunk } from './ui-chunks';

/** The message that holds a part this chunk names, newest first. */
function messageHolding(messages: readonly ChatMessage[], holds: (parts: readonly ChatPart[]) => boolean): number {
  for (let i = messages.length - 1; i >= 0; i--) {
    if (holds(messages[i].parts)) return i;
  }
  return -1;
}

/**
 * The chunks that can name a part of an earlier message (what resolves a card, a tool that runs after one, an offer's
 * answer): the index of the message that holds what this chunk names, newest first, or -1.
 */
export function messageHoldingChunk(messages: readonly ChatMessage[], chunk: UiChunk): number {
  switch (chunk.type) {
    case 'tool-approval-response':
      return messageHolding(messages, parts => holdsToolPart(parts, chunk.approvalId));
    case 'tool-approval-request':
    case 'tool-input-available':
    case 'tool-input-error':
    case 'tool-output-available':
    case 'tool-output-error':
    case 'tool-output-denied':
      return messageHolding(messages, parts => holdsToolPart(parts, chunk.toolCallId));
    case 'data-applied-rules': {
      const { messageId, lastChunkStreamSeq } = chunk.data;
      const byId = messages.findIndex(
        message =>
          message.role === 'assistant' &&
          (message.id === messageId ||
            message.parts.some(part => part.type === 'data-applied-rules' && part.data.messageId === messageId)),
      );
      const skipSequenceLookup = byId >= 0 || lastChunkStreamSeq === undefined;
      if (skipSequenceLookup) return byId;
      return messages.findIndex(
        message => message.role === 'assistant' && message.metadata?.streamSeq === lastChunkStreamSeq,
      );
    }
    // One run is one plan: after an answer it goes on in a new message, and its plan moves where it stands.
    case 'data-playbook-steps':
    case 'data-escalation-offer':
    case 'data-ticket-event': {
      const { id } = chunk;
      if (id === undefined) return -1;
      return messageHolding(messages, parts =>
        parts.some(part => part.type === chunk.type && 'id' in part && part.id === id),
      );
    }
    default:
      return -1;
  }
}

/** A call that enters the thread, with the playbook step it runs under and the message of that step's plan. A call
 *  outside the run at work is unchanged, and goes to the message being built. */
function enteringCall(
  messages: readonly ChatMessage[],
  chunk: Extract<UiChunk, { type: 'tool-input-available' }>,
): { chunk: UiChunk; holder: number } {
  const found = currentPlanOf(messages);
  const step = found?.plan.data.steps.findIndex(({ state }) => state === 'doing') ?? -1;
  const outsideActiveStep = !found || step === -1;
  if (outsideActiveStep) return { chunk, holder: -1 };
  const toolMetadata = { ...chunk.toolMetadata, playbookStep: { runId: found.plan.id, step } };
  return { chunk: { ...chunk, toolMetadata }, holder: found.index };
}

/** Index of the message being built, or -1. */
function currentMessageIndex(messages: readonly ChatMessage[], wire: WireState): number {
  if (wire.messageId !== null) {
    for (let i = messages.length - 1; i >= 0; i--) {
      if (messages[i].id === wire.messageId) return i;
    }
  }
  const last = messages[messages.length - 1];
  return last?.role === 'assistant' ? messages.length - 1 : -1;
}

function withParts(message: ChatMessage, parts: ChatPart[]): ChatMessage {
  return parts === message.parts ? message : { ...message, parts };
}

function withMetadata(message: ChatMessage, over: ChatMessageMetadata | undefined): ChatMessage {
  const noMetadata = !over || Object.keys(over).length === 0;
  if (noMetadata) return message;
  const metadata = mergeDeep((message.metadata ?? {}) as Record<string, unknown>, over as Record<string, unknown>);
  return sameValue(message.metadata, metadata) ? message : { ...message, metadata: metadata };
}

function withProgress(message: ChatMessage, chunk: ChatProgressChunk): ChatMessage {
  const row: ChatProgressRow = { id: chunk.id, ...chunk.data };
  const rows = message.metadata?.progress ?? [];
  const index = rows.findIndex(existing => existing.id === chunk.id);
  const unchanged = index !== -1 && sameValue(rows[index], row);
  if (unchanged) return message;
  const progress = index === -1 ? [...rows, row] : replaceAt(rows, index, row);
  return { ...message, metadata: { ...message.metadata, progress } };
}

/**
 * A stage still running when its turn ends will never say how it went: it finished on a turn that finished, and failed
 * on one that did not. Nothing else would stop its loader.
 */
function withSettledProgress(message: ChatMessage, state: 'done' | 'failed'): ChatMessage {
  const rows = message.metadata?.progress;
  if (!rows?.some(row => row.state === 'running')) return message;
  const progress = rows.map(row => (row.state === 'running' ? { ...row, state } : row));
  return { ...message, metadata: { ...message.metadata, progress } };
}

/** How the stages a turn left running ended, from how it ended. */
function stageStateOfEnd(chunk: Extract<UiChunk, { type: 'finish' | 'abort' }>): 'done' | 'failed' {
  if (chunk.type === 'abort') return 'failed';
  return chunk.finishReason === 'interrupted' || chunk.finishReason === 'error' ? 'failed' : 'done';
}

/** Applies `update` to the message being built. A chunk that only describes a message makes none. */
function updateCurrent(
  messages: ChatMessage[],
  wire: WireState,
  update: (message: ChatMessage) => ChatMessage,
): ChatMessage[] {
  const index = currentMessageIndex(messages, wire);
  if (index === -1) return messages;
  const message = messages[index];
  const updated = update(message);
  return updated === message ? messages : replaceAt(messages, index, updated);
}

/** One chunk into the message being built, creating it when the chunk gave it something to hold. */
function applyToCurrent(messages: ChatMessage[], chunk: UiChunk, wire: WireState): ChatMessage[] {
  const index = currentMessageIndex(messages, wire);
  if (index !== -1) {
    return updateCurrent(messages, wire, message => withParts(message, applyChunk(message.parts, chunk, wire)));
  }
  const parts = applyChunk([], chunk, wire);
  if (parts.length === 0) return messages;
  const id = wire.newMessageId();
  wire.setMessageId(id);
  return [...messages, { id, role: 'assistant', parts }];
}

/** One chunk into the message that holds what it is about, often one above the message being built. */
function applyToHolder(messages: ChatMessage[], holder: number, chunk: UiChunk, wire: WireState): ChatMessage[] {
  const message = messages[holder];
  const parts = applyChunk(message.parts, chunk, wire);
  const applied = parts === message.parts ? messages : replaceAt(messages, holder, { ...message, parts });
  const isPlan = chunk.type === 'data-playbook-steps';
  // A run's news lands with its plan, but it cut the text being written: what follows is a new paragraph.
  const breaksParagraph =
    isPlan ||
    chunk.type === 'tool-input-available' ||
    chunk.type === 'tool-output-available' ||
    chunk.type === 'tool-output-error';
  if (breaksParagraph) {
    const current = messages[currentMessageIndex(messages, wire)];
    const interruptedText = current !== message && current?.parts[current.parts.length - 1]?.type === 'text';
    if (interruptedText) wire.setStartsParagraph(true);
  }
  // A server may repeat an open run's plan on an answer about something else: only a plan that moved says it went on.
  return isPlan && chunk.id !== undefined && applied !== messages
    ? withRunOfLastQuestion(applied, holder, chunk.id)
    : applied;
}

function applyStart(
  messages: ChatMessage[],
  chunk: Extract<UiChunk, { type: 'start' }>,
  wire: WireState,
): ChatMessage[] {
  const { messageId, messageMetadata } = chunk;
  if (messageId === undefined) {
    // No id: the answer continues the message being built (the card's, on an approval), like a standard reader.
    const index = currentMessageIndex(messages, wire);
    if (index !== -1) {
      wire.setMessageId(messages[index].id);
      return updateCurrent(messages, wire, message => withMetadata(message, messageMetadata));
    }
    const id = wire.newMessageId();
    wire.setMessageId(id);
    return [...messages, withMetadata({ id, role: 'assistant', parts: [] }, messageMetadata)];
  }
  const known = messages.findIndex(message => message.id === messageId);
  if (known !== -1) {
    wire.setMessageId(messageId);
    return updateCurrent(messages, wire, message => withMetadata(message, messageMetadata));
  }
  // The server names the message the client is already holding a placeholder for.
  const current = wire.messageId === null ? -1 : messages.findIndex(message => message.id === wire.messageId);
  wire.setMessageId(messageId);
  const replacesPlaceholder = current !== -1 && messages[current].parts.length === 0;
  if (replacesPlaceholder) {
    return replaceAt(messages, current, withMetadata({ ...messages[current], id: messageId }, messageMetadata));
  }
  return [...messages, withMetadata({ id: messageId, role: 'assistant', parts: [] }, messageMetadata)];
}

/**
 * One chunk into a message list: the ONE list rule. A chunk that resolves a tool part or an offer finds its part across
 * messages, newest first, by `toolCallId`, `approval.id` or `approval.descriptor.batchId`, because a card lives in an
 * earlier message than the answer it unlocks. Every other chunk goes to the message being built.
 */
export function applyChunkToMessages(messages: ChatMessage[], chunk: UiChunk, wire: WireState): ChatMessage[] {
  switch (chunk.type) {
    case 'start':
      return applyStart(messages, chunk, wire);
    case 'message-metadata':
      return updateCurrent(messages, wire, message => withMetadata(message, chunk.messageMetadata));
    case 'finish':
    case 'abort': {
      const over: ChatMessageMetadata =
        chunk.type === 'abort'
          ? { aborted: true }
          : {
              ...chunk.messageMetadata,
              ...(chunk.finishReason !== undefined ? { finishReason: chunk.finishReason } : {}),
            };
      const ended = updateCurrent(messages, wire, message =>
        withSettledProgress(
          withParts(withMetadata(message, over), applyChunk(message.parts, chunk, wire)),
          stageStateOfEnd(chunk),
        ),
      );
      wire.setMessageId(null);
      return ended;
    }
    case 'error': {
      const failed = updateCurrent(applyToCurrent(messages, chunk, wire), wire, message =>
        withSettledProgress(message, 'failed'),
      );
      wire.setMessageId(null);
      return failed;
    }
    case 'data-chat-progress':
      wire.onTransient?.(chunk);
      return updateCurrent(messages, wire, message => withProgress(message, chunk));
    case 'data-chat-participant':
    case 'data-token-usage':
    case 'data-dialog-closed':
      wire.onTransient?.(chunk);
      return messages;
    default: {
      const held = messageHoldingChunk(messages, chunk);
      const missingRuleTarget =
        held === -1 && chunk.type === 'data-applied-rules' && chunk.data.lastChunkStreamSeq !== undefined;
      if (missingRuleTarget) return messages;
      const entering =
        held === -1 && chunk.type === 'tool-input-available' ? enteringCall(messages, chunk) : { chunk, holder: held };
      return entering.holder === -1
        ? applyToCurrent(messages, entering.chunk, wire)
        : applyToHolder(messages, entering.holder, entering.chunk, wire);
    }
  }
}
