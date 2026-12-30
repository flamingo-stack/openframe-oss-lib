/**
 * The ONE decoder: every way a message reaches this library, read into the same `UiChunk`s and `ChatMessage`s, and
 * validated on the way in (a raw cast is how a rename used to fail silently).
 *
 *   - `readUiChunks(body)` (`./ui-chunks`): the hub's stream;
 *   - `createMingoDecoder()`: a NATS chunk and a GraphQL row, one stateful decoder per dialog;
 *   - `messageOfStoredRow(row)`: a row of the hub's history.
 *
 * Server-safe: no React, no browser APIs beyond TextDecoder.
 */

import type { QuickActionIconSpec } from '../components/chat/quick-action-chip';
import { MESSAGE_TYPE } from '../components/chat/types/message-kind.types';
import { type ChatApprovalRuleScope, SCROLL_ANCHOR } from '../components/chat/types/message.types';
import { AUTO_CONTINUATION_DIRECTIVE_PREFIX } from '../components/chat/utils/auto-continuation-directive';
import type { NamedIconTheme } from '../utils/named-icon';
import { appliedRulesOf, appliedSessionNotesOf } from './applied-rules';
import {
  parseMessageMetadata,
  parseStoredParts,
  sourcePartOf,
  textOfParts,
  type ChatApprovalDescriptor,
  type ChatMessage,
  type ChatMessageMetadata,
  type ChatPart,
  type ChatSourcePart,
  type ChatToolMetadata,
} from './chat-message';
import { openFrameMessageAttachmentsOf } from './openframe-message-attachments';
import { openFrameTicketFilesReceiptOf, openFrameTicketFilesText } from './openframe-ticket-files';
import { PLAYBOOK_FORM_TOOL, PLAYBOOK_STEP_TOOL, parsePlaybookSteps } from './playbook';
import { policyReviewField } from './policy-review';
import { normalizeRecordUris, normalizeSourceId } from './record-link';
import type { ChatStreamEntry, UiChunk } from './ui-chunks';
import { isRecord } from './wire-narrow';

// =============================================================================
// Mingo
// =============================================================================

/** The tool OpenFrame's agent asks the reader with. The question comes as an entry of its own (`data-ask`). */
const ASK_USER_TOOL = 'askUser';

/** The tools whose result is drawn as something else than a tool row. */
const DRAWS_ITSELF: ReadonlySet<unknown> = new Set([PLAYBOOK_STEP_TOOL, PLAYBOOK_FORM_TOOL, ASK_USER_TOOL]);

/** What a GraphQL row knows that its `parts` entry does not. */
export interface MingoRowContext {
  /** The row's `lastChunkStreamSeq`. Only an entry alone in its row may claim it. */
  seq?: number;
  /** The row's own time, ISO. */
  createdAt?: string;
}

export interface MingoDecoder {
  /**
   * One NATS chunk, or with `row` one entry of a persisted row: a persisted entry is whole, so what it opens it also
   * closes. `seq` is the JetStream `streamSeq`, the reducer's idempotency gate. Unknown or malformed input answers no
   * chunks: a backend that adds a type must not break the stream.
   *
   * A chunk at or below the highest sequence this decoder has read is a redelivery, and answers no chunks and moves no
   * state: what the reducer's gate would drop must not flush a text this decoder is holding. So a decoder lives exactly
   * as long as its reducer's sequence does: a host that resets the reducer makes a new decoder.
   */
  decode(raw: unknown, options?: { row?: MingoRowContext }): ChatStreamEntry;
}

function str(value: unknown): string | undefined {
  return typeof value === 'string' ? value : undefined;
}

/** A standing approval's scope, or nothing for any other value. */
function ruleScopeOf(value: unknown): ChatApprovalRuleScope | undefined {
  return value === 'SESSION' || value === 'ALWAYS' ? value : undefined;
}

function nonEmpty(value: unknown): string | undefined {
  return typeof value === 'string' && value !== '' ? value : undefined;
}

function numOr(value: unknown, fallback = 0): number {
  return typeof value === 'number' ? value : fallback;
}

/** `{ [key]: value }` when the value is a finite number, else nothing: a field the sender left out stays out. */
function numField<K extends string>(key: K, value: unknown): Partial<Record<K, number>> {
  return typeof value === 'number' && Number.isFinite(value) ? ({ [key]: value } as Record<K, number>) : {};
}

/** Decode an error's `details`: a JSON envelope (`{ error: { message } }`) or an already human string. */
function errorDetails(details: unknown): string | undefined {
  if (typeof details !== 'string' || details === '') return undefined;
  let parsed: unknown;
  try {
    parsed = JSON.parse(details);
  } catch {
    return details;
  }
  if (!isRecord(parsed) || !isRecord(parsed.error)) return undefined;
  return str(parsed.error.message);
}

function askOptionsOf(raw: unknown): Array<{ label: string; description?: string }> {
  if (!Array.isArray(raw)) return [];
  return raw
    .filter(isRecord)
    .map(item => ({
      label: typeof item.label === 'string' ? item.label.trim() : '',
      description: str(item.description),
    }))
    .filter(option => option.label.length > 0)
    .map(({ label, description }) => ({ label, ...(description !== undefined ? { description } : {}) }));
}

/** A source row as a source part, or null for a row that names no record. GraphQL answers an unset field with null. */
function sourcePartOfRow(row: Record<string, unknown>): ChatSourcePart | null {
  const named = nonEmpty(row.sourceId);
  if (!named) return null;
  return sourcePartOf({
    sourceId: normalizeSourceId(named),
    url: row.type === 'source-document' ? null : nonEmpty(row.url),
    title: nonEmpty(row.title),
    mediaType: nonEmpty(row.mediaType),
    filename: nonEmpty(row.filename),
  });
}

/**
 * An MCP quick action's `icons` as the chip's icon: an image per host theme. The chip keeps each theme's image
 * (`themeUrls`) and draws the one for the page's theme (a light host, Fae, gets the dark glyph); `url` is the dark one,
 * the chat's own theme, else the first, for a renderer that reads no theme.
 */
function chipIconOf(icons: unknown): QuickActionIconSpec | undefined {
  if (!Array.isArray(icons)) return undefined;
  const images = icons.filter(isRecord).filter(icon => nonEmpty(icon.src));
  const first = images[0];
  if (!first) return undefined;
  const themeUrls: Partial<Record<NamedIconTheme, string>> = {};
  for (const theme of ['light', 'dark'] as const) {
    const image = images.find(icon => icon.theme === theme);
    if (image) themeUrls[theme] = image.src as string;
  }
  return {
    url: themeUrls.dark ?? (first.src as string),
    ...(Object.keys(themeUrls).length > 0 ? { themeUrls } : {}),
  };
}

/** The hub's `list_quick_actions` chips as the chat's own: `icons` is the chip's icon, `ref` the playbook it starts. */
function suggestionGroupsOf(groups: unknown): unknown {
  if (!Array.isArray(groups)) return groups;
  return (groups as unknown[]).map((group): unknown =>
    isRecord(group) && Array.isArray(group.prompts)
      ? {
          ...group,
          prompts: (group.prompts as unknown[]).map((chip): unknown =>
            isRecord(chip) ? { ...chip, icon: chipIconOf(chip.icons), playbook: chip.ref } : chip,
          ),
        }
      : group,
  );
}

function jsonObjectOf(value: unknown): Record<string, unknown> | null {
  if (isRecord(value)) return value;
  if (typeof value !== 'string') return null;
  try {
    const parsed: unknown = JSON.parse(value);
    return isRecord(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

/** A tool result the server returned as the turn's answer, read as the stored parts it maps to. */
function toolAnswerParts(result: unknown): ChatPart[] {
  const answer = jsonObjectOf(result);
  if (!answer) return nonEmpty(result) ? [{ type: 'text', text: result as string }] : [];
  const parts = parseStoredParts([
    { type: 'text', text: nonEmpty(answer.text) },
    { type: 'data-suggestions', data: { groups: suggestionGroupsOf(answer.groups), note: answer.note } },
    { type: 'data-playbook-inputs', data: answer.form },
  ]);
  if (parts.length > 0) return parts;
  return [{ type: 'text', text: `\`\`\`json\n${JSON.stringify(answer, null, 2)}\n\`\`\`` }];
}

/** A run's progress, from the agent's report of it; null when the report failed or says nothing this build can draw. */
function playbookStepsChunk(data: Record<string, unknown>): UiChunk | null {
  const run = data.success === false ? null : jsonObjectOf(data.result);
  const runId = nonEmpty(run?.runId);
  const steps = parsePlaybookSteps(run);
  return runId && steps ? { type: 'data-playbook-steps', id: runId, data: steps } : null;
}

export function createMingoDecoder(options: { now?: () => string } = {}): MingoDecoder {
  const now = options.now ?? (() => new Date().toISOString());
  let nextId = 0;
  const mintId = (prefix: string): string => `${prefix}${++nextId}`;
  /** The answer text's open id: one id across a turn's slices, until something that is not text follows. */
  let textId: string | null = null;
  let reasoningId: string | null = null;
  let compactionId: string | null = null;
  const seenTools = new Set<string>();
  const answeredTools = new Set<string>();
  let lastSeq = Number.NEGATIVE_INFINITY;

  function closeOpen(out: UiChunk[]): void {
    if (reasoningId !== null) {
      out.push({ type: 'reasoning-end', id: reasoningId });
      reasoningId = null;
    }
    closeText(out);
  }

  function closeText(out: UiChunk[]): void {
    if (textId === null) return;
    out.push({ type: 'text-end', id: textId });
    textId = null;
  }

  function writeText(content: string, out: UiChunk[]): void {
    if (reasoningId !== null) {
      out.push({ type: 'reasoning-end', id: reasoningId });
      reasoningId = null;
    }
    if (textId === null) {
      textId = mintId('t');
      out.push({ type: 'text-start', id: textId });
    }
    out.push({ type: 'text-delta', id: textId, delta: content });
  }

  function sourceChunks(data: Record<string, unknown>): UiChunk[] {
    const rows = Array.isArray(data.sources) ? data.sources.filter(isRecord) : [];
    return rows.map(sourcePartOfRow).filter((part): part is ChatSourcePart => part !== null);
  }

  // The backend once stringified absent arguments, and stored rows still carry that "null".
  function runParameters(parameters: unknown): Record<string, unknown> {
    if (!isRecord(parameters)) return {};
    return Object.fromEntries(Object.entries(parameters).filter(([, value]) => value !== 'null'));
  }

  function toolInput(data: Record<string, unknown>, toolCallId: string): UiChunk {
    const metadata: ChatToolMetadata = {
      started: true,
      ...(nonEmpty(data.integratedToolType) ? { integratedToolType: data.integratedToolType as string } : {}),
      ...(nonEmpty(data.toolExplanation) ? { toolExplanation: data.toolExplanation as string } : {}),
      ...(nonEmpty(data.statusLabel) ? { statusLabel: data.statusLabel as string } : {}),
      ...policyReviewField(data.policyReview),
    };
    const title = nonEmpty(data.title);
    seenTools.add(toolCallId);
    return {
      type: 'tool-input-available',
      toolCallId,
      toolName: str(data.toolFunction) ?? '',
      input: runParameters(data.parameters),
      dynamic: true,
      ...(title ? { title } : {}),
      toolMetadata: metadata,
    };
  }

  /** A running tool grants its own gate: a tool only runs after its gate was granted. */
  function grantOfRun(toolCallId: string): UiChunk {
    return { type: 'tool-approval-response', approvalId: toolCallId, approved: true };
  }

  /** A tool's result as the turn's answer, once per call. */
  function answerWith(toolCallId: string, result: unknown, out: UiChunk[]): void {
    if (answeredTools.has(toolCallId)) return;
    answeredTools.add(toolCallId);
    for (const part of toolAnswerParts(result)) {
      if (part.type === 'text') {
        writeText(part.text, out);
        closeText(out);
      } else if (part.type === 'data-suggestions' || part.type === 'data-playbook-inputs') {
        out.push(part);
      }
    }
  }

  function approvalChunks(data: Record<string, unknown>, isRow: boolean, out: UiChunk[]): void {
    const requestId = nonEmpty(data.approvalRequestId) ?? '';
    const approvalType = nonEmpty(data.approvalType) ?? (isRow ? 'CLIENT' : 'USER');
    const calls = Array.isArray(data.toolCalls) ? data.toolCalls.filter(isRecord) : [];
    for (const call of calls) {
      const id = nonEmpty(call.toolExecutionRequestId);
      if (!id) continue;
      const requiresApproval = call.requiresApproval === true;
      const explanation = nonEmpty(call.toolExplanation);
      const metadata: ChatToolMetadata = {
        ...(nonEmpty(call.toolType) ? { integratedToolType: call.toolType as string } : {}),
        ...(explanation ? { toolExplanation: explanation } : {}),
        ...policyReviewField(call.policyReview),
        ...(requiresApproval ? {} : { batchId: requestId }),
        ...ruleScopeFields(call),
      };
      const title = nonEmpty(call.toolTitle);
      const proposedArguments = isRecord(call.toolCallArguments) ? call.toolCallArguments : {};
      out.push({
        type: 'tool-input-available',
        toolCallId: id,
        toolName: str(call.toolName) ?? '',
        input: proposedArguments,
        dynamic: true,
        ...(title ? { title } : {}),
        ...(Object.keys(metadata).length > 0 ? { toolMetadata: metadata } : {}),
      });
      if (requiresApproval) {
        const descriptor: ChatApprovalDescriptor = {
          approvalType,
          batchId: requestId,
          ...(Object.keys(proposedArguments).length > 0 ? { proposedArguments } : {}),
        };
        out.push({
          type: 'tool-approval-request',
          approvalId: id,
          toolCallId: id,
          ...(explanation ? { reason: explanation } : {}),
          approvalDescriptor: descriptor,
        });
      }
    }
  }

  /** The standing approvals a call allows (`allowedApprovalRuleScopes`). */
  function ruleScopeFields(call: Record<string, unknown>): Partial<ChatToolMetadata> {
    const scopes = Array.isArray(call.allowedApprovalRuleScopes)
      ? call.allowedApprovalRuleScopes.flatMap(scope => ruleScopeOf(scope) ?? [])
      : [];
    return {
      ...(scopes.length > 0 ? { allowedApprovalRuleScopes: scopes } : {}),
    };
  }

  function escalationStatus(state: unknown): 'pending' | 'approved' | 'rejected' | 'cancelled' | null {
    switch (state) {
      case 'PENDING':
        return 'pending';
      case 'APPROVED':
        return 'approved';
      case 'DECLINED':
        return 'rejected';
      case 'SUPERSEDED':
        return 'cancelled';
      default:
        return null;
    }
  }

  function decode(raw: unknown, decodeOptions: { row?: MingoRowContext } = {}): ChatStreamEntry {
    const out: UiChunk[] = [];
    if (!isRecord(raw)) return { chunks: out };
    const { row } = decodeOptions;
    const isRow = row !== undefined;
    // A ticket event names its own sequence in the payload; the transport's envelope wins when both are there.
    const seq =
      typeof raw.streamSeq === 'number'
        ? raw.streamSeq
        : (row?.seq ??
          (raw.type === MESSAGE_TYPE.TICKET_EVENT && typeof raw.sequenceId === 'number' ? raw.sequenceId : undefined));
    if (!isRow && seq !== undefined) {
      if (seq <= lastSeq) return { seq, chunks: out };
      lastSeq = seq;
    }
    const at = typeof raw.streamPublishedAt === 'number' ? raw.streamPublishedAt : undefined;
    const resolvedByName = str(raw.resolvedByName) ?? str(raw.displayName);

    switch (raw.type) {
      case MESSAGE_TYPE.MESSAGE_START:
        closeOpen(out);
        out.push({ type: 'start', messageId: seq !== undefined ? `stream-${seq}` : mintId('stream-') });
        break;

      case MESSAGE_TYPE.MESSAGE_END:
        closeOpen(out);
        out.push({ type: 'finish', finishReason: 'stop' });
        break;

      case MESSAGE_TYPE.AI_METADATA: {
        const provider = nonEmpty(raw.providerName) ?? nonEmpty(raw.provider);
        const model = str(raw.modelName);
        if (model !== undefined && provider) {
          const modelLabel = str(raw.modelDisplayName);
          // No `contextWindowMaxTokens`: the ai-agent's `contextWindow` is the model's whole window (1,000,000 for
          // Claude Opus 5.5), not the chat's context budget (200,000). The budget comes with the token usage (the
          // stream's `TOKEN_USAGE`, the dialog's `tokenUsage`); until it does the counter says "—", never the window.
          out.push({
            type: 'message-metadata',
            messageMetadata: {
              model,
              provider,
              ...(modelLabel !== undefined ? { modelLabel } : {}),
            },
          });
        }
        break;
      }

      case MESSAGE_TYPE.TEXT:
        if (typeof raw.text === 'string' && raw.text !== '') {
          // A record shown whole is read from its top, like the hub's own display answer.
          if (!isRow && raw.scrollAnchor === SCROLL_ANCHOR.TOP) {
            out.push({ type: 'message-metadata', messageMetadata: { scrollAnchor: SCROLL_ANCHOR.TOP } });
          }
          writeText(raw.text, out);
          if (isRow) closeText(out);
        }
        break;

      case MESSAGE_TYPE.THINKING:
        if (typeof raw.text === 'string' && raw.text !== '') {
          if (reasoningId === null) {
            reasoningId = mintId('r');
            out.push({ type: 'reasoning-start', id: reasoningId });
          }
          out.push({ type: 'reasoning-delta', id: reasoningId, delta: raw.text });
          if (isRow) {
            out.push({ type: 'reasoning-end', id: reasoningId });
            reasoningId = null;
          }
        }
        break;

      // A source never splits text, so what is open stays open.
      case MESSAGE_TYPE.ATTACHMENTS:
        out.push(...sourceChunks(raw));
        break;

      case MESSAGE_TYPE.RECORD_CARDS: {
        closeOpen(out);
        const records = normalizeRecordUris(raw.records);
        if (records.length > 0) out.push({ type: 'data-record-cards', data: { records } });
        break;
      }

      case MESSAGE_TYPE.APPLIED_RULES: {
        const messageId = nonEmpty(raw.messageId);
        if (!messageId) break;
        const lastChunkStreamSeq = raw.lastChunkStreamSeq;
        out.push({
          type: 'data-applied-rules',
          id: messageId,
          data: {
            messageId,
            ...(typeof lastChunkStreamSeq === 'number' ? { lastChunkStreamSeq } : {}),
            ...(Array.isArray(raw.appliedMingoRules) ? { rules: appliedRulesOf(raw.appliedMingoRules) } : {}),
            ...(Array.isArray(raw.appliedMingoSessionNotes)
              ? { sessionNotes: appliedSessionNotesOf(raw.appliedMingoSessionNotes) }
              : {}),
          },
        });
        break;
      }

      // An ask card is only one with something to pick; its intro sentence is ordinary answer text in front of it.
      case MESSAGE_TYPE.ASK: {
        const question = typeof raw.question === 'string' ? raw.question.trim() : '';
        const askOptions = askOptionsOf(raw.options);
        if (!question || askOptions.length === 0) break;
        if (typeof raw.text === 'string' && raw.text !== '') writeText(raw.text, out);
        closeOpen(out);
        out.push({ type: 'data-ask', data: { question, options: askOptions } });
        break;
      }

      case MESSAGE_TYPE.EXECUTING_TOOL: {
        const toolCallId = nonEmpty(raw.toolExecutionRequestId);
        // No tool that draws itself opens a row while it runs: a run's report is its step list, a question its card, and
        // a playbook's question the turn's answer, known only from the result. A get_playbook that is not an answer gets
        // its row then.
        if (!toolCallId || DRAWS_ITSELF.has(raw.toolFunction)) break;
        closeOpen(out);
        out.push(grantOfRun(toolCallId), toolInput(raw, toolCallId));
        break;
      }

      case MESSAGE_TYPE.EXECUTED_TOOL: {
        const toolCallId = nonEmpty(raw.toolExecutionRequestId);
        if (!toolCallId) break;
        // A run's report is its step list; a report that failed or cannot be read is a tool row like any other, so its
        // error is in the thread rather than nowhere.
        const steps = raw.toolFunction === PLAYBOOK_STEP_TOOL ? playbookStepsChunk(raw) : null;
        if (steps) {
          closeOpen(out);
          out.push(steps);
          break;
        }
        closeOpen(out);
        // A question that was asked is its card. One that failed asked nothing, so its row says why.
        if (raw.toolFunction === ASK_USER_TOOL && raw.success !== false) break;
        // A playbook's question is the whole answer: its card says what the tool's row would.
        if (raw.toolFunction === PLAYBOOK_FORM_TOOL && raw.resultIsAnswer === true && raw.success !== false) {
          answerWith(toolCallId, raw.result, out);
          break;
        }
        out.push(grantOfRun(toolCallId));
        // A result can be all that reached this reader: its row still has to exist to take it.
        if (!seenTools.has(toolCallId)) out.push(toolInput(raw, toolCallId));
        if (raw.success === false) {
          out.push({ type: 'tool-output-error', toolCallId, dynamic: true, errorText: str(raw.result) ?? '' });
        } else {
          out.push({ type: 'tool-output-available', toolCallId, dynamic: true, output: raw.result ?? null });
          if (raw.resultIsAnswer === true) answerWith(toolCallId, raw.result, out);
        }
        break;
      }

      case MESSAGE_TYPE.APPROVAL_REQUEST:
        closeOpen(out);
        approvalChunks(raw, isRow, out);
        break;

      case MESSAGE_TYPE.APPROVAL_RESULT: {
        const approvalId = nonEmpty(raw.approvalRequestId);
        if (!approvalId) break;
        const approved = raw.approved === true;
        const approvedRuleScope = approved ? ruleScopeOf(raw.ruleScope) : undefined;
        const toolMetadata: ChatToolMetadata = {
          ...(resolvedByName !== undefined ? { resolvedByName } : {}),
          ...(approvedRuleScope ? { approvedRuleScope } : {}),
        };
        out.push({
          type: 'tool-approval-response',
          approvalId,
          approved,
          ...(Object.keys(toolMetadata).length > 0 ? { toolMetadata } : {}),
        });
        if (!approved) out.push({ type: 'tool-output-denied', toolCallId: approvalId });
        break;
      }

      case MESSAGE_TYPE.ESCALATION_OFFER: {
        const offerId = nonEmpty(raw.offerId);
        const status = escalationStatus(raw.state);
        if (!offerId || !status) break;
        closeOpen(out);
        const origin = str(raw.origin);
        out.push({
          type: 'data-escalation-offer',
          id: offerId,
          data:
            status === 'pending'
              ? { text: str(raw.text) ?? '', status, ...(origin !== undefined ? { origin } : {}) }
              : { status, ...(resolvedByName !== undefined ? { resolvedByName } : {}) },
        });
        break;
      }

      case MESSAGE_TYPE.TICKET_ESCALATED: {
        const ticketId = nonEmpty(raw.ticketId);
        const reason = nonEmpty(raw.reason);
        if (!ticketId || !reason) break;
        closeOpen(out);
        const ticketNumber = typeof raw.ticketNumber === 'number' ? raw.ticketNumber : undefined;
        const escalatedText = str(raw.text);
        out.push({
          type: 'data-ticket-escalated',
          id: ticketId,
          data: {
            ticketId,
            reason,
            ...(ticketNumber !== undefined ? { ticketNumber } : {}),
            ...(escalatedText !== undefined ? { text: escalatedText } : {}),
          },
        });
        break;
      }

      // Files the chat's ticket took: a system notice, as SYSTEM is (a participant chunk, so a direct-mode chat lets it
      // through and the history merge keys it by its seq), whose row draws as the receipt chip.
      case MESSAGE_TYPE.TICKET_FILES_ADDED: {
        const ticketFiles = openFrameTicketFilesReceiptOf(raw);
        if (!ticketFiles) break;
        out.push({
          type: 'data-chat-participant',
          transient: true,
          data: { kind: 'system', text: openFrameTicketFilesText(ticketFiles), ticketFiles },
        });
        break;
      }

      // `kind` is the one required field, and deliberately open: an unknown kind renders as a neutral line.
      case MESSAGE_TYPE.TICKET_EVENT: {
        const kind = typeof raw.kind === 'string' ? raw.kind.trim() : '';
        if (!kind) break;
        closeOpen(out);
        const reason = typeof raw.reason === 'string' && raw.reason.trim() ? raw.reason : undefined;
        const targetStatusKind =
          typeof raw.targetStatusKind === 'string' && raw.targetStatusKind.trim() ? raw.targetStatusKind : undefined;
        out.push({
          type: 'data-ticket-event',
          ...(seq !== undefined ? { id: String(seq) } : {}),
          data: {
            kind,
            ...(str(raw.actorId) !== undefined ? { actorId: raw.actorId as string } : {}),
            ...(str(raw.actorName) !== undefined ? { actorName: raw.actorName as string } : {}),
            ...(str(raw.actorType) !== undefined ? { actorType: raw.actorType as string } : {}),
            ...(reason !== undefined ? { reason } : {}),
            ...(targetStatusKind !== undefined ? { targetStatusKind } : {}),
            occurredAt: row?.createdAt ?? now(),
          },
        });
        break;
      }

      // Drawn inline: the turn goes on.
      case MESSAGE_TYPE.ERROR: {
        closeOpen(out);
        const details = errorDetails(raw.details);
        out.push({
          type: 'data-error',
          data: { title: nonEmpty(raw.error) ?? 'An error occurred', ...(details !== undefined ? { details } : {}) },
        });
        break;
      }

      case MESSAGE_TYPE.CONTEXT_COMPACTION_START:
        closeOpen(out);
        // By sequence where there is one: a hydrated row and a live chunk come from two decoders.
        compactionId = seq !== undefined ? `compaction-${seq}` : mintId('compaction-');
        out.push({ type: 'data-context-compaction', id: compactionId, data: { status: 'started' } });
        break;

      case MESSAGE_TYPE.CONTEXT_COMPACTION_END: {
        closeOpen(out);
        const summary = str(raw.summary) ?? str(raw.text);
        out.push({
          type: 'data-context-compaction',
          id: compactionId ?? mintId('compaction-'),
          data: { status: 'completed', ...(summary !== undefined ? { summary } : {}) },
        });
        compactionId = null;
        break;
      }

      case MESSAGE_TYPE.MESSAGE_REQUEST:
      case MESSAGE_TYPE.DIRECT_MESSAGE:
      case MESSAGE_TYPE.SYSTEM: {
        const attachments =
          raw.type === MESSAGE_TYPE.SYSTEM ? undefined : openFrameMessageAttachmentsOf(raw.attachments);
        if (raw.type !== MESSAGE_TYPE.MESSAGE_REQUEST && typeof raw.text !== 'string' && !attachments) break;
        const kind =
          raw.type === MESSAGE_TYPE.MESSAGE_REQUEST
            ? ('message-request' as const)
            : raw.type === MESSAGE_TYPE.DIRECT_MESSAGE
              ? ('direct-message' as const)
              : ('system' as const);
        const contextItems = Array.isArray(raw.contextItems)
          ? raw.contextItems
              .filter(isRecord)
              .filter(item => typeof item.type === 'string' && typeof item.id === 'string')
              .map(item => ({ type: item.type as string, id: item.id as string, label: item.id as string }))
          : undefined;
        const ownerType = str(raw.ownerType);
        const displayName = str(raw.displayName);
        const userId = str(raw.userId);
        const playbookCommand = str(raw.playbookCommand);
        const said = str(raw.text) ?? '';
        out.push({
          type: 'data-chat-participant',
          transient: true,
          data: {
            kind,
            text: said,
            ...(ownerType !== undefined ? { ownerType } : {}),
            ...(displayName !== undefined ? { displayName } : {}),
            ...(userId !== undefined ? { userId } : {}),
            ...(contextItems ? { contextItems } : {}),
            ...(playbookCommand ? { playbookCommand } : {}),
            ...(attachments ? { attachments } : {}),
          },
        });
        break;
      }

      case MESSAGE_TYPE.TOKEN_USAGE:
        out.push({
          type: 'data-token-usage',
          transient: true,
          data: {
            inputTokensSize: numOr(raw.inputTokensSize),
            outputTokensSize: numOr(raw.outputTokensSize),
            totalTokensSize: numOr(raw.totalTokensSize),
            contextSize: numOr(raw.contextSize),
            ...numField('uncachedInputTokensSize', raw.uncachedInputTokensSize),
            ...numField('cacheReadTokensSize', raw.cacheReadTokensSize),
            ...numField('cacheWriteTokensSize', raw.cacheWriteTokensSize),
            ...numField('compactionThreshold', raw.compactionThreshold),
          },
        });
        break;

      case MESSAGE_TYPE.DIALOG_CLOSED:
        out.push({ type: 'data-dialog-closed', transient: true, data: {} });
        break;

      default:
        break;
    }
    return { ...(seq !== undefined ? { seq } : {}), ...(at !== undefined ? { at } : {}), chunks: out };
  }

  return { decode };
}

// =============================================================================
// A stored row of the hub
// =============================================================================

/**
 * The message a row of `GET /api/chat/conversations/{id}/messages` draws, or null for a role the chat does not show. A user row the
 * chat never shows (the approval placeholder, the server's auto-continuation directive) is `hidden`, and a row with no
 * id is no message.
 */
export function messageOfStoredRow(row: unknown): ChatMessage | null {
  if (!isRecord(row)) return null;
  const { role } = row;
  const id = nonEmpty(row.id);
  if ((role !== 'assistant' && role !== 'user') || !id) return null;

  const parts = parseStoredParts(row.parts);
  const stored = parseMessageMetadata(row.metadata, 'stored-row');
  const text = textOfParts(parts);
  const hidden =
    role === 'user' &&
    !parts.some(part => part.type === 'file') &&
    (text === '' || text.startsWith(AUTO_CONTINUATION_DIRECTIVE_PREFIX));
  const metadata: ChatMessageMetadata = { ...stored, ...(hidden ? { hidden: true } : {}) };
  return {
    id,
    role,
    ...(Object.keys(metadata).length > 0 ? { metadata } : {}),
    parts,
  };
}

// =============================================================================
// `/api/search`
// =============================================================================

/** A search row's identity, title and address. */
export function recordSearchFieldsOf(row: Record<string, unknown>): {
  sourceId: string | null;
  title: string;
  url: string | null;
} {
  return { sourceId: nonEmpty(row.sourceId) ?? null, title: nonEmpty(row.title) ?? '', url: nonEmpty(row.url) ?? null };
}
