/**
 * The ONE accumulator: a stream's chunks into a message's parts. The hub's writer stores what it builds and the lib's
 * reducer draws what it builds, so a stored row and the live message read the same.
 *
 * The rules (`./chat-message` states what they protect):
 *   - `text-start` continues the last part when it is text, and `text-end` rebases its citations by the offset that
 *     wire id started at. On the wire a block with citations closes its id, because `text-end` is the only standard
 *     chunk that carries them; in the parts the text stays one part.
 *   - A source chunk inserts at the head of the body, unique by `sourceId`, and never splits text.
 *   - A reasoning chunk sits where it arrived, extending the run it follows, so a later round's thinking reads after the
 *     text and tools already shown. Text after it starts a part of its own; `storablePartsOf` joins them again, because a
 *     stored row keeps no reasoning.
 *   - A record URI enters in its one spelling (a source, a citation's source, a card), so everything that later compares
 *     two of them compares strings.
 *   - A `data-*` chunk with an existing `id` replaces (its fields over the part's: a resolution names no text). A
 *     transient one goes to the handler.
 *   - A `tool-*` chunk whose call the parts do not hold is ignored, and a tool part never moves back from a later state
 *     to an earlier one (a redelivered chunk is a no-op).
 *
 * Above it, `applyChunkToMessages` (`./apply-chunk-to-messages`) is the ONE list rule.
 *
 * Copy-on-write: `parts`, `messages` and each part are never mutated, and a chunk that changes nothing returns the same
 * reference, so memoization over an untouched message survives redelivery. What a stream remembers between chunks is on
 * the {@link WireState}, which is mutated: call these once per chunk, outside a React state updater.
 *
 * Server-safe: no React, no browser APIs.
 */

import { withCallTime } from './call-times';
import {
  breakBetween,
  isSourcePart,
  isToolPart,
  rebaseCitation,
  sourcePartOfCitationSource,
  type ChatCitation,
  type ChatPart,
  type ChatSourcePart,
  type ChatTextPart,
  type ChatTicketEventPart,
  type ChatToolApproval,
  type ChatToolApprovalResponse,
  type ChatToolMetadata,
  type ChatToolPart,
} from './chat-message';
import { insertAt, replaceAt, sameValue } from './copy-on-write';
import { normalizeRecordUris, normalizeSourceId } from './record-link';
import { toolPartMatches } from './tool-part-match';
import type { UiChunk, UiDataPartChunk, UiTransientChunk } from './ui-chunks';
import { isRecord } from './wire-narrow';

// =============================================================================
// Wire state
// =============================================================================

/** What one stream remembers between chunks. */
export interface WireState {
  /** Where each wire text id started, in the text part it continues. */
  textOffsets: Map<string, number>;
  /** A card above the text was updated where it stands, so the text that follows is a new paragraph, not the same sentence. */
  startsParagraph: boolean;
  setStartsParagraph: (starts: boolean) => void;
  /** The message being built. Null between turns: then a chunk goes to the trailing assistant message, else a new one. */
  messageId: string | null;
  /** Names the message being built: a card's, before it resolves the card, so the answer continues there. */
  setMessageId: (id: string | null) => void;
  /** Told every transient chunk. */
  onTransient?: (chunk: UiTransientChunk) => void;
  /** The id of a message a chunk had to create. */
  newMessageId: () => string;
  /** The time of the chunk being applied (ISO), for how long a call ran. Absent: calls carry no times. */
  now?: () => string;
}

function defaultMessageId(): string {
  return `assistant-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
}

export function createWireState(
  options: Partial<Pick<WireState, 'onTransient' | 'newMessageId' | 'now'>> = {},
): WireState {
  const wire: WireState = {
    textOffsets: new Map(),
    startsParagraph: false,
    setStartsParagraph(starts) {
      wire.startsParagraph = starts;
    },
    messageId: null,
    setMessageId(id) {
      wire.messageId = id;
    },
    onTransient: options.onTransient,
    newMessageId: options.newMessageId ?? defaultMessageId,
    ...(options.now ? { now: options.now } : {}),
  };
  return wire;
}

function lastTextIndex(parts: readonly ChatPart[]): number {
  for (let i = parts.length - 1; i >= 0; i--) {
    if (parts[i].type === 'text') return i;
  }
  return -1;
}

/** Marks what is still streaming as done: the stream that fed it is over. */
function closeStreaming(parts: ChatPart[]): ChatPart[] {
  let next = parts;
  for (let i = 0; i < parts.length; i++) {
    const part = parts[i];
    if ((part.type === 'text' || part.type === 'reasoning') && part.state === 'streaming') {
      if (next === parts) next = parts.slice();
      next[i] = { ...part, state: 'done' };
    }
  }
  return next;
}

// =============================================================================
// Text
// =============================================================================

function insertSource(parts: ChatPart[], source: ChatSourcePart): ChatPart[] {
  const sourceId = normalizeSourceId(source.sourceId);
  if (parts.some(part => isSourcePart(part) && part.sourceId === sourceId)) return parts;
  const firstBody = parts.findIndex(part => !isSourcePart(part));
  return insertAt(parts, firstBody === -1 ? parts.length : firstBody, { ...source, sourceId });
}

function withNormalizedSource(citation: ChatCitation): ChatCitation {
  const id = normalizeSourceId(citation.source.id);
  return id === citation.source.id ? citation : { ...citation, source: { ...citation.source, id } };
}

/**
 * Citations on a wire part, as offsets into the stored part. One outside the part is dropped: its range is a lie. That
 * covers a citation of the text a wire id wrote before reasoning came between; the hub never sends one, because a cited
 * block closes its id before anything can follow it.
 */
function rebasedCitations(citations: readonly ChatCitation[], offset: number, length: number): ChatCitation[] {
  return citations
    .map(citation => rebaseCitation(withNormalizedSource(citation), offset))
    .filter(
      ({ startIndex = 0, endIndex = 0 }) =>
        startIndex >= 0 && endIndex >= 0 && startIndex <= length && endIndex <= length,
    );
}

function applyTextDelta(parts: ChatPart[], id: string, delta: string, wire: WireState): ChatPart[] {
  if (delta === '') return parts;
  const last = parts[parts.length - 1];
  const paragraph = wire.startsParagraph;
  wire.setStartsParagraph(false);
  if (last?.type === 'text') {
    const begins = !wire.textOffsets.has(id);
    const before = paragraph && begins ? last.text + breakBetween(last.text, delta) : last.text;
    if (begins) wire.textOffsets.set(id, before.length);
    return replaceAt<ChatPart>(parts, parts.length - 1, { ...last, text: before + delta, state: 'streaming' });
  }
  // A new part. An id already writing (reasoning came between) keeps counting from where it began: that many characters
  // are behind this part, in the text part before it.
  const offset = wire.textOffsets.get(id);
  const before = offset === undefined ? undefined : parts[lastTextIndex(parts)];
  wire.textOffsets.set(id, offset !== undefined && before?.type === 'text' ? offset - before.text.length : 0);
  return [...parts, { type: 'text', text: delta, state: 'streaming' }];
}

function applyTextEnd(
  parts: ChatPart[],
  id: string,
  citations: readonly ChatCitation[] | undefined,
  wire: WireState,
): ChatPart[] {
  const offset = wire.textOffsets.get(id);
  // No delta ever arrived on this id: no text of its own, so nothing its citations could point at.
  if (offset === undefined) return parts;
  wire.textOffsets.delete(id);
  const index = lastTextIndex(parts);
  if (index === -1) return parts;
  const part = parts[index] as ChatTextPart;
  const added = citations ? rebasedCitations(citations, offset, part.text.length) : [];
  const merged = [...(part.citations ?? []), ...added];
  let next = replaceAt<ChatPart>(parts, index, {
    ...part,
    state: 'done',
    ...(merged.length > 0 ? { citations: merged } : {}),
  });
  // Every citation's source is a source part of the same message, whoever wrote the stream.
  for (const citation of added) next = insertSource(next, sourcePartOfCitationSource(citation.source));
  return next;
}

// =============================================================================
// Reasoning
// =============================================================================

function applyReasoningDelta(parts: ChatPart[], delta: string): ChatPart[] {
  if (delta === '') return parts;
  const last = parts[parts.length - 1];
  if (last?.type === 'reasoning') {
    return replaceAt<ChatPart>(parts, parts.length - 1, { ...last, text: last.text + delta, state: 'streaming' });
  }
  return [...closeStreaming(parts), { type: 'reasoning', text: delta, state: 'streaming' }];
}

function applyReasoningEnd(parts: ChatPart[]): ChatPart[] {
  const open = parts.findIndex(part => part.type === 'reasoning' && part.state === 'streaming');
  if (open === -1) return parts;
  const part = parts[open];
  return part.type === 'reasoning' ? replaceAt<ChatPart>(parts, open, { ...part, state: 'done' }) : parts;
}

// =============================================================================
// Data
// =============================================================================

type DataChunkOf<TYPE extends UiDataPartChunk['type']> = Extract<UiDataPartChunk, { type: TYPE }>;

function partOfDataChunk(chunk: UiDataPartChunk): ChatPart {
  const { transient: _transient, ...part } = chunk;
  return part;
}

/** A stored ticket event carries no sequence when its row did not, so a replayed copy meets it by what it says. */
function ticketEventPayloadOf(part: { data: object }): string {
  const { occurredAt: _occurredAt, ...rest } = part.data as ChatTicketEventPart['data'];
  return JSON.stringify(rest);
}

/**
 * The twin of a ticket event in the parts: only the LAST one is considered, because an older one may be a genuinely
 * repeated resolve and reopen, and two known and different sequences are proven distinct.
 */
function ticketEventTwinIndex(parts: readonly ChatPart[], chunk: DataChunkOf<'data-ticket-event'>): number {
  for (let i = parts.length - 1; i >= 0; i--) {
    const part = parts[i];
    if (part.type !== 'data-ticket-event') continue;
    const distinct = part.id !== undefined && chunk.id !== undefined;
    return !distinct && ticketEventPayloadOf(part) === ticketEventPayloadOf(chunk) ? i : -1;
  }
  return -1;
}

function replaceData(parts: ChatPart[], index: number, chunk: UiDataPartChunk): ChatPart[] {
  const existing = parts[index];
  if (!('data' in existing)) return parts;
  const data: Record<string, unknown> = { ...existing.data, ...chunk.data };
  // The first-known time wins: a hydrated twin carries the row's own time, a redelivery only its late arrival.
  const occurredAt = (existing.data as { occurredAt?: string }).occurredAt;
  if (occurredAt !== undefined) data.occurredAt = occurredAt;
  const id = existing.id ?? chunk.id;
  const next = { type: existing.type, ...(id !== undefined ? { id } : {}), data } as ChatPart;
  return sameValue(existing, next) ? parts : replaceAt(parts, index, next);
}

/** The compaction still open in these parts: the one a completion belongs to. Earlier ones completed in place. */
function openCompactionIndex(parts: readonly ChatPart[]): number {
  for (let i = parts.length - 1; i >= 0; i--) {
    const part = parts[i];
    if (part.type === 'data-context-compaction' && part.data.status === 'started') return i;
  }
  return -1;
}

/** True when a data part with this id is already in the message, behind the text it ends with (the AI SDK replaces such a part where it stands). */
function updatesAboveText(parts: readonly ChatPart[], chunk: UiDataPartChunk): boolean {
  if (chunk.id === undefined || parts[parts.length - 1]?.type !== 'text') return false;
  return parts.some(part => part.type === chunk.type && 'id' in part && part.id === chunk.id);
}

function applyData(parts: ChatPart[], received: UiDataPartChunk): ChatPart[] {
  const chunk =
    received.type === 'data-record-cards'
      ? { ...received, data: { records: normalizeRecordUris(received.data.records) } }
      : received;
  if (chunk.type === 'data-record-cards' && chunk.data.records.length === 0) return parts;
  // A completion finds the row its start drew, whoever decoded that start: a hydrated one has another id.
  if (chunk.type === 'data-context-compaction' && chunk.data.status === 'completed') {
    const open = openCompactionIndex(parts);
    if (open !== -1) return replaceData(parts, open, chunk);
  }
  const index =
    chunk.id !== undefined
      ? parts.findIndex(part => part.type === chunk.type && 'id' in part && part.id === chunk.id)
      : -1;
  if (index !== -1) return replaceData(parts, index, chunk);
  if (chunk.type === 'data-ticket-event') {
    const twin = ticketEventTwinIndex(parts, chunk);
    if (twin !== -1) return replaceData(parts, twin, chunk);
  }
  // A resolution names no text: with no offer here to flip, there is nothing to draw.
  if (chunk.type === 'data-escalation-offer' && chunk.data.text === undefined) return parts;
  return [...parts, partOfDataChunk(chunk)];
}

// =============================================================================
// Tools
// =============================================================================

function isFinal(part: ChatToolPart): boolean {
  return part.state === 'output-available' || part.state === 'output-error' || part.state === 'output-denied';
}

function mergeMetadata(
  existing: ChatToolMetadata | undefined,
  over: ChatToolMetadata | undefined,
): ChatToolMetadata | undefined {
  return over ? { ...existing, ...over } : existing;
}

/** Applies `update` to every tool part the id names. */
function updateToolParts(parts: ChatPart[], id: string, update: (part: ChatToolPart) => ChatToolPart): ChatPart[] {
  let next = parts;
  for (let i = 0; i < parts.length; i++) {
    const part = parts[i];
    if (!isToolPart(part) || !toolPartMatches(part, id)) continue;
    const updated = update(part);
    if (sameValue(part, updated)) continue;
    if (next === parts) next = parts.slice();
    next[i] = updated;
  }
  return next;
}

function baseOf(part: ChatToolPart) {
  return {
    type: part.type,
    toolName: part.toolName,
    toolCallId: part.toolCallId,
    ...(part.title !== undefined ? { title: part.title } : {}),
    ...(part.toolMetadata !== undefined ? { toolMetadata: part.toolMetadata } : {}),
  };
}

function approvalOf(part: ChatToolPart): ChatToolApproval | undefined {
  return 'approval' in part ? part.approval : undefined;
}

function withoutAnswer(approval: ChatToolApproval): Omit<ChatToolApproval, 'approved' | 'reason'> {
  const { approved: _approved, reason: _reason, ...rest } = approval;
  return rest;
}

/** A tool only runs after its gate was granted, so an output grants the approval it shows. */
function grantedApprovalOf(part: ChatToolPart): { approval?: ChatToolApprovalResponse<true> } {
  const approval = approvalOf(part);
  return approval ? { approval: { ...withoutAnswer(approval), approved: true } } : {};
}

/** The part denied: what it was asked, and the answer it holds. */
function deniedPartOf(part: ChatToolPart): ChatToolPart {
  const approval = approvalOf(part);
  return {
    ...baseOf(part),
    state: 'output-denied',
    input: part.input,
    approval: {
      ...withoutAnswer(approval ?? { id: part.toolCallId }),
      approved: false,
      ...(approval?.reason !== undefined ? { reason: approval.reason } : {}),
    },
  };
}

/**
 * A rejection stands whatever the server then says about it: a refusal (expired, already used) or a request that failed
 * ran nothing either. `output-error` only holds a granted approval, in the SDK's types too, so it ends denied.
 */
function isRejected(part: ChatToolPart): boolean {
  return approvalOf(part)?.approved === false;
}

/** Rejoin a stored result with the call that asked for approval on an earlier page. */
export function joinToolCall(earlier: ChatToolPart, later: ChatToolPart): ChatToolPart {
  if (isFinal(earlier)) return earlier;
  const denied = isRejected(earlier) || later.state === 'output-denied';
  if (denied) return deniedPartOf(earlier);
  const toolMetadata = {
    ...earlier.toolMetadata,
    ...later.toolMetadata,
    playbookStep: earlier.toolMetadata?.playbookStep ?? later.toolMetadata?.playbookStep,
    startedAt: earlier.toolMetadata?.startedAt ?? later.toolMetadata?.startedAt,
  };
  const hasResult = later.state === 'output-available' || later.state === 'output-error';
  if (hasResult) {
    return { ...later, ...baseOf(earlier), input: earlier.input, toolMetadata, ...grantedApprovalOf(earlier) };
  }
  const keepEarlierState = later.state === 'input-available' || earlier.state === 'approval-responded';
  if (keepEarlierState) return { ...earlier, toolMetadata };
  return { ...later, input: earlier.input, toolMetadata };
}

function applyToolInput(parts: ChatPart[], chunk: Extract<UiChunk, { type: 'tool-input-available' }>): ChatPart[] {
  const index = parts.findIndex(part => isToolPart(part) && part.toolCallId === chunk.toolCallId);
  const title = chunk.title !== undefined ? { title: chunk.title } : {};
  if (index === -1) {
    return [
      ...parts,
      {
        type: 'dynamic-tool',
        toolName: chunk.toolName,
        toolCallId: chunk.toolCallId,
        ...title,
        ...(chunk.toolMetadata !== undefined ? { toolMetadata: chunk.toolMetadata } : {}),
        state: 'input-available',
        input: chunk.input,
      },
    ];
  }
  const part = parts[index] as ChatToolPart;
  if (isFinal(part)) return parts;
  // A tool's run chunk may state no arguments: the card's stay.
  const keepsInput = isRecord(chunk.input) && Object.keys(chunk.input).length === 0;
  const toolMetadata = mergeMetadata(part.toolMetadata, chunk.toolMetadata);
  const next = {
    ...part,
    ...title,
    ...(toolMetadata !== undefined ? { toolMetadata } : {}),
    ...(keepsInput ? {} : { input: chunk.input }),
  } as ChatToolPart;
  return sameValue(part, next) ? parts : replaceAt<ChatPart>(parts, index, next);
}

function applyToolInputError(parts: ChatPart[], chunk: Extract<UiChunk, { type: 'tool-input-error' }>): ChatPart[] {
  const index = parts.findIndex(part => isToolPart(part) && part.toolCallId === chunk.toolCallId);
  const title = chunk.title !== undefined ? { title: chunk.title } : {};
  if (index === -1) {
    return [
      ...parts,
      {
        type: 'dynamic-tool',
        toolName: chunk.toolName,
        toolCallId: chunk.toolCallId,
        ...title,
        ...(chunk.toolMetadata !== undefined ? { toolMetadata: chunk.toolMetadata } : {}),
        state: 'output-error',
        input: chunk.input,
        errorText: chunk.errorText,
      },
    ];
  }
  const part = parts[index] as ChatToolPart;
  const toolMetadata = mergeMetadata(part.toolMetadata, chunk.toolMetadata);
  const next: ChatToolPart = isRejected(part)
    ? deniedPartOf(part)
    : {
        ...baseOf(part),
        ...title,
        ...(toolMetadata !== undefined ? { toolMetadata } : {}),
        state: 'output-error',
        input: chunk.input,
        errorText: chunk.errorText,
        ...grantedApprovalOf(part),
      };
  return sameValue(part, next) ? parts : replaceAt<ChatPart>(parts, index, next);
}

function applyApprovalRequest(
  parts: ChatPart[],
  chunk: Extract<UiChunk, { type: 'tool-approval-request' }>,
): ChatPart[] {
  const index = parts.findIndex(part => isToolPart(part) && part.toolCallId === chunk.toolCallId);
  if (index === -1) return parts;
  const part = parts[index] as ChatToolPart;
  if (isFinal(part) || part.state === 'approval-responded') return parts;
  const next: ChatToolPart = {
    ...baseOf(part),
    state: 'approval-requested',
    input: part.input,
    approval: {
      id: chunk.approvalId,
      ...(chunk.reason !== undefined ? { requestReason: chunk.reason } : {}),
      ...(chunk.approvalDescriptor !== undefined ? { descriptor: chunk.approvalDescriptor } : {}),
    },
  };
  return sameValue(part, next) ? parts : replaceAt<ChatPart>(parts, index, next);
}

function applyApprovalResponse(
  parts: ChatPart[],
  chunk: Extract<UiChunk, { type: 'tool-approval-response' }>,
): ChatPart[] {
  return updateToolParts(parts, chunk.approvalId, part => {
    const toolMetadata = mergeMetadata(part.toolMetadata, chunk.toolMetadata);
    if (part.state !== 'approval-requested' && part.state !== 'approval-responded') {
      // Past its gate the answer stands, and who gave it is still news: the click here settled it, the server names them.
      return approvalOf(part) ? { ...part, ...(toolMetadata !== undefined ? { toolMetadata } : {}) } : part;
    }
    return {
      ...baseOf(part),
      ...(toolMetadata !== undefined ? { toolMetadata } : {}),
      state: 'approval-responded',
      input: part.input,
      approval: {
        ...withoutAnswer(part.approval),
        approved: chunk.approved,
        ...(chunk.reason !== undefined ? { reason: chunk.reason } : {}),
      },
    };
  });
}

function applyOutputDenied(parts: ChatPart[], id: string): ChatPart[] {
  return updateToolParts(parts, id, part =>
    part.state === 'output-available' || part.state === 'output-error' ? part : deniedPartOf(part),
  );
}

function applyOutput(parts: ChatPart[], chunk: Extract<UiChunk, { type: 'tool-output-available' }>): ChatPart[] {
  return updateToolParts(parts, chunk.toolCallId, part => {
    if (part.state === 'output-denied') return part;
    const toolMetadata = mergeMetadata(part.toolMetadata, chunk.toolMetadata);
    return {
      ...baseOf(part),
      ...(toolMetadata !== undefined ? { toolMetadata } : {}),
      state: 'output-available',
      input: part.input,
      output: chunk.output,
      ...grantedApprovalOf(part),
    };
  });
}

function applyOutputError(parts: ChatPart[], chunk: Extract<UiChunk, { type: 'tool-output-error' }>): ChatPart[] {
  return updateToolParts(parts, chunk.toolCallId, part => {
    if (part.state === 'output-denied') return part;
    if (isRejected(part)) return deniedPartOf(part);
    const toolMetadata = mergeMetadata(part.toolMetadata, chunk.toolMetadata);
    return {
      ...baseOf(part),
      ...(toolMetadata !== undefined ? { toolMetadata } : {}),
      state: 'output-error',
      input: part.input,
      errorText: chunk.errorText,
      ...grantedApprovalOf(part),
    };
  });
}

// =============================================================================
// applyChunk
// =============================================================================

/** One chunk into one message's parts. */
export function applyChunk(parts: ChatPart[], chunk: UiChunk, wire: WireState): ChatPart[] {
  switch (chunk.type) {
    case 'text-start':
      wire.textOffsets.delete(chunk.id);
      return parts;
    case 'text-delta':
      return applyTextDelta(parts, chunk.id, chunk.delta, wire);
    case 'text-end':
      return applyTextEnd(parts, chunk.id, chunk.citations, wire);
    case 'reasoning-start':
      return parts;
    case 'reasoning-delta':
      return applyReasoningDelta(parts, chunk.delta);
    case 'reasoning-end':
      return applyReasoningEnd(parts);
    case 'source-url':
      return insertSource(parts, {
        type: 'source-url',
        sourceId: chunk.sourceId,
        url: chunk.url,
        ...(chunk.title !== undefined ? { title: chunk.title } : {}),
      });
    case 'source-document':
      return insertSource(parts, {
        type: 'source-document',
        sourceId: chunk.sourceId,
        mediaType: chunk.mediaType,
        title: chunk.title,
        ...(chunk.filename !== undefined ? { filename: chunk.filename } : {}),
      });
    case 'tool-input-available':
      return withCallTime(parts, applyToolInput(parts, chunk), chunk.toolCallId, wire.now);
    case 'tool-input-error':
      return applyToolInputError(parts, chunk);
    case 'tool-approval-request':
      return applyApprovalRequest(parts, chunk);
    case 'tool-approval-response':
      return applyApprovalResponse(parts, chunk);
    case 'tool-output-available':
      return withCallTime(parts, applyOutput(parts, chunk), chunk.toolCallId, wire.now);
    case 'tool-output-error':
      return withCallTime(parts, applyOutputError(parts, chunk), chunk.toolCallId, wire.now);
    case 'tool-output-denied':
      return applyOutputDenied(parts, chunk.toolCallId);
    case 'finish':
    case 'abort':
      wire.textOffsets.clear();
      wire.setStartsParagraph(false);
      return closeStreaming(parts);
    case 'error':
      wire.textOffsets.clear();
      return [...closeStreaming(parts), { type: 'data-error', data: { title: chunk.errorText } }];
    case 'start':
    case 'message-metadata':
      return parts;
    default:
      if (chunk.transient) {
        wire.onTransient?.(chunk);
        return parts;
      }
      // A card updated where it stands, above the text being written: what follows it is a new paragraph.
      if (updatesAboveText(parts, chunk)) wire.setStartsParagraph(true);
      return applyData(parts, chunk);
  }
}
