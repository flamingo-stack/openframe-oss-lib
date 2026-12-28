import type { ChatApprovalToolCallInput } from '../../../chat-protocol/chat-message';
/**
 * Message-related types. The message itself is `ChatMessage` (`chat-protocol/chat-message`), one shape in memory, on the
 * wire and in a stored row. What is here: the Mingo wire's vocabulary, what a persisted Mingo row holds, and the shapes a
 * card draws.
 */
import type { PlaybookRequest } from '../../../chat-protocol/playbook';
import type { ApprovalLevel } from '../../../types/permissions';
import type { MessageOwner } from './chat.types';

// ========== Message Type Definitions ==========

export const MESSAGE_TYPE = {
  TEXT: 'TEXT',
  THINKING: 'THINKING',
  ASK: 'ASK',
  /** The records an answer was given: `sources` on the entry, what becomes its source parts. */
  ATTACHMENTS: 'ATTACHMENTS',
  /** The records the answer shows as cards, chosen by the model's `show_records`
   *  tool call and checked by the server: a part of the message of its own, drawn
   *  where the call was made. A record named in the text is a chip, never a card. */
  RECORD_CARDS: 'RECORD_CARDS',
  EXECUTING_TOOL: 'EXECUTING_TOOL',
  EXECUTED_TOOL: 'EXECUTED_TOOL',
  APPROVAL_REQUEST: 'APPROVAL_REQUEST',
  APPROVAL_RESULT: 'APPROVAL_RESULT',
  ESCALATION_OFFER: 'ESCALATION_OFFER',
  TICKET_ESCALATED: 'TICKET_ESCALATED',
  TICKET_FILES_ADDED: 'TICKET_FILES_ADDED',
  TICKET_EVENT: 'TICKET_EVENT',
  ERROR: 'ERROR',
  MESSAGE_START: 'MESSAGE_START',
  MESSAGE_END: 'MESSAGE_END',
  MESSAGE_REQUEST: 'MESSAGE_REQUEST',
  AI_METADATA: 'AI_METADATA',
  TOKEN_USAGE: 'TOKEN_USAGE',
  CONTEXT_COMPACTION_START: 'CONTEXT_COMPACTION_START',
  CONTEXT_COMPACTION_END: 'CONTEXT_COMPACTION_END',
  DIRECT_MESSAGE: 'DIRECT_MESSAGE',
  SYSTEM: 'SYSTEM',
  DIALOG_CLOSED: 'DIALOG_CLOSED',
  /** The saved rules (Mingo Memory) an answer followed, by the answer's message id; read with `Message.appliedMingoRules`. */
  APPLIED_RULES: 'APPLIED_RULES',
  /** An email's envelope (email-to-ticket): the second part of an email message, after the TEXT part of its body. */
  EMAIL: 'EMAIL',
} as const;

export type MessageType = (typeof MESSAGE_TYPE)[keyof typeof MESSAGE_TYPE];

// ========== Scroll Anchor (per-message render hint) ==========

/** Per-message viewport-positioning hint sent on the per-turn
 *  `message-metadata` chunk at the START of every assistant response. The chat
 *  message-list reads it to override the default `use-stick-to-bottom`
 *  tail behaviour for a single message. Field is OPTIONAL — when omitted
 *  (or set to `'bottom'`) the chat tails as today. Only `'top'` opts in
 *  to the alternative behaviour (used by display-action answers whose
 *  body is a long article and should be read top-down). */
export const SCROLL_ANCHOR = { TOP: 'top', BOTTOM: 'bottom' } as const;

export type ScrollAnchor = (typeof SCROLL_ANCHOR)[keyof typeof SCROLL_ANCHOR];

// ========== Policy Review Types ==========

/** One guardrail rule the command review matched (ai-agent `PolicyReviewRule`). */
export type PolicyReviewRuleData = {
  code: string;
  /** The rule's name when it matched; the history keeps the name it had then. */
  label: string;
};

/**
 * Why the security policy gave a tool call its approval level (ai-agent `PolicyReview`). Sent only while
 * the semantic guardrail is on, on approval tool calls and on `EXECUTING_TOOL`. Enum values stay open
 * strings: the backend is narrowing `decision` (`SOFT_DENY` / `HARD_DENY` become `DENY`), and a value
 * this build does not know must not drop the review. Normalized by `chat-protocol/policy-review`.
 */
export type PolicyReviewData = {
  /** `CLASSIFIER` (the AI review) or `REGEX`. */
  source?: string;
  /** `POLICY`, `FALLBACK` (no rule of the policy matched), or a deny by a matched guardrail rule. */
  decision?: string;
  /** The level in force for this call. */
  approvalLevel?: ApprovalLevel;
  /** The level the organization's policy sets; differs from `approvalLevel` when a rule raised it. */
  policyLevel?: ApprovalLevel;
  operationCodes: string[];
  matchedRules: PolicyReviewRuleData[];
  /** The review's one-line reason; absent from a regex review. */
  reason?: string;
};

// ========== Tool Execution Types ==========

/** How a playbook's run stands, as the thread knows it: a step still "doing" when nothing works on it any more says so. */
export type PlaybookRunLiveness = 'running' | 'stopped' | 'ended';

export interface ToolExecutionData {
  type: 'EXECUTING_TOOL' | 'EXECUTED_TOOL';
  integratedToolType: string;
  toolFunction: string;
  /** Backend-issued human-readable title (mirrors `PendingToolCallData.toolTitle`). */
  toolTitle?: string;
  /**
   * Backend-issued human-readable explanation of what the tool is doing and why
   * (mirrors `PendingToolCallData.toolExplanation`). Only sent on `EXECUTING_TOOL`;
   * the row keeps it through its `EXECUTED_TOOL`.
   */
  toolExplanation?: string;
  /** The security policy's review of this call. Only sent on `EXECUTING_TOOL`, restored onto `EXECUTED_TOOL` like
   *  `toolExplanation`. */
  policyReview?: PolicyReviewData;
  parameters?: Record<string, unknown>;
  result?: string;
  success?: boolean;
  /**
   * The run's own words for its state, e.g. "Fixed on its own": the status line of the end client's row, and said after the
   * command in a technician's. Omitted: "Working on it", "Done" or "Failed" by state for the end client, the mark alone
   * for a technician.
   */
  statusLabel?: string;
  /**
   * Backend-issued id (matches `PendingToolCallData.toolExecutionRequestId`).
   * When present, this run lands on the matching approval batch row instead of
   * a row of its own.
   */
  toolExecutionRequestId?: string;
  /** When the call began and ended (ISO), for how long it took. */
  startedAt?: string;
  endedAt?: string;
}

// ========== Approval Request Types ==========

export interface ApprovalRequestField {
  /** Short label — e.g. "Subject", "Priority". Rendered in a muted
   *  caps style above the value. */
  label: string;
  /** Free-text value. Wraps and line-breaks are preserved
   *  (`whitespace-pre-wrap`). */
  value: string;
}

export interface ApprovalResultData {
  approvalRequestId: string;
  approved: boolean;
  approvalType?: string;
  /** Display name of the user who resolved the request; null/absent for system actions. */
  resolvedByName?: string | null;
}

// ========== Escalation Offer Types ==========

export interface EscalationOfferData {
  offerId: string;
  /** Backend-fixed card copy; the client never composes it. */
  text: string;
  /** Why the offer was raised (`TOOL`, `MANUAL`, a trigger reason). Carried
   *  for telemetry — every origin renders the same card. */
  origin?: string;
}

// ========== Ticket Escalated Types ==========

/** Open union: the wire currently defines only `INACTIVITY`, and the block
 *  renders from `text` rather than branching on this, so a reason added
 *  server-side needs no client change. */
export type TicketEscalationReason = 'INACTIVITY' | (string & {});

/** The handoff receipt — a real block on the wire, not something the client
 *  infers from an escalation offer's state. */
export interface TicketEscalatedData {
  ticketId: string;
  ticketNumber?: number;
  reason: TicketEscalationReason;
  /** Backend-authored explanation; the card falls back to generic copy when
   *  the wire omits it (the field is nullable). */
  text?: string;
}

// ========== Ticket Event Types ==========

/** Known `TicketEventData.kind` values. The vocabulary is OPEN on the wire:
 *  an unknown kind still renders (as a neutral info line) rather than being
 *  dropped, so the backend can add lifecycle kinds without a client release. */
export const TICKET_EVENT_KIND = {
  RESOLVED: 'RESOLVED',
  REOPENED: 'REOPENED',
} as const;

export type TicketEventKind = (typeof TICKET_EVENT_KIND)[keyof typeof TICKET_EVENT_KIND] | (string & {});

/** Ticket lifecycle receipt (`TICKET_EVENT`) — the ticket was resolved,
 *  reopened, etc. Same field names live (NATS chunk) and persisted
 *  (GraphQL `TicketEventData` among a message's `parts`), so ONE mapper covers
 *  both paths. All actor fields are optional: the event stays renderable
 *  when the backend can't attribute it. */
export interface TicketEventData {
  kind: TicketEventKind;
  actorId?: string;
  actorName?: string;
  /** Who acted — e.g. an AI agent vs a human. Open string like `kind`. */
  actorType?: string;
  reason?: string;
  /** Kind-token of the status the ticket reopened INTO (AI_ASSISTANCE /
   *  TECH_REQUIRED / CUSTOM / ...) — same open vocabulary the lifecycle
   *  statuses use. Picks the REOPENED card's subtitle deterministically;
   *  absent on RESOLVED events and older backends. */
  targetStatusKind?: string;
}

/**
 * Single tool call inside a batch approval request.
 * Mirrors backend PendingToolCallDto.
 */
export interface PendingToolCallData {
  toolExecutionRequestId: string;
  toolName: string;
  toolTitle?: string;
  toolExplanation?: string;
  toolType?: string;
  requiresApproval: boolean;
  approvalType?: string | null;
  toolCallArguments?: Record<string, unknown> | null;
  /** Why the policy gave this call its approval level; absent while the semantic guardrail is off. */
  policyReview?: PolicyReviewData;
  /**
   * The standing approvals the backend lets this call be approved with ("for this chat", "always"), beside a plain
   * approve. Absent or empty: approve once only.
   */
  allowedApprovalRuleScopes?: ChatApprovalRuleScope[];
}

/** A standing approval: for the rest of this chat, or always (for the call's customer). */
export type ChatApprovalRuleScope = 'SESSION' | 'ALWAYS';

/** What an approval carries beside its id. Every field is optional: an approve with none is the plain approve. */
export interface ChatApprovalOptions {
  /** Approve this and the same call from now on: for this chat, or always. */
  ruleScope?: ChatApprovalRuleScope;
  /** The calls' own inputs, from the editors the host draws in the card (`ChatHostExtensions.approvalInput`). */
  toolCallInputs?: ChatApprovalToolCallInput[];
  /** The name the technician typed, on a batch that asks for one (`confirmationNamesOf`: a Mingo wipe). */
  confirmation?: string;
}

/**
 * Per-tool execution state inside an approval batch.
 * Populated by EXECUTING_TOOL / EXECUTED_TOOL chunks that carry a
 * `toolExecutionRequestId` matching one of the batch's tool calls.
 */
export interface ApprovalBatchExecutionState {
  status: 'executing' | 'done';
  result?: string;
  success?: boolean;
  /** Nothing said how the row ended: no cross and no check, and `result` says so. */
  outcomeUnknown?: boolean;
  /** The server refused the answer sent for this row, and `result` is its sentence to a person, not a tool's raw output. */
  refused?: boolean;
}

export interface ApprovalBatchData {
  approvalRequestId: string;
  /** Highest approval type required across the batch (e.g. ADMIN beats CLIENT). */
  approvalType: string;
  toolCalls: PendingToolCallData[];
  /**
   * Keyed by `PendingToolCallData.toolExecutionRequestId`. Absent before
   * approval; rows without an entry render as "queued" (loader) once the
   * batch itself is approved.
   */
  executions?: Record<string, ApprovalBatchExecutionState>;
}

/** What a card's button calls. MAY resolve a boolean success flag: `false` means the confirm FAILED (expired proposal,
 *  network error). `void` is treated as success. */
export type ApprovalResolutionHandler = (
  requestId?: string,
  options?: ChatApprovalOptions,
) => void | boolean | Promise<void | boolean>;

/** One reading the assistant offers in an ask card. `label` is BOTH the row's headline and the exact text sent back when
 *  the row is picked: the backend's guide classifier resolves the user's next message against the labels it offered, so
 *  the reply must be the label verbatim. `description` is a short clarifying line rendered under it. */
export type AskOptionData = {
  label: string;
  description?: string;
};

/**
 * What a message's controls do. Parts are data and hold no callbacks, so a message's buttons reach these at render time:
 * a stable object from each adapter, compared by reference in the message's memo. Each one is optional: a thread with no
 * way to act draws its cards read-only.
 */
export interface ChatMessageActions {
  /** Approve a pending approval, by its `approval.id` or its batch's id. Resolves `false` when it failed. */
  approve?: (id: string, options?: ChatApprovalOptions) => void | boolean | Promise<void | boolean>;
  /** Reject a pending approval, by its `approval.id` or its batch's id. */
  reject?: (id: string, reason?: string) => void | boolean | Promise<void | boolean>;
  approveEscalation?: (id: string) => void | Promise<void>;
  rejectEscalation?: (id: string) => void | Promise<void>;
  /** Send a suggestion chip's prompt, and say which playbook it starts when it starts one. */
  pickSuggestion?: (prompt: string, playbook?: PlaybookRequest) => void;
  /**
   * Go on with a playbook from its own card: the form's Start, a waiting step's answer. Like an ask card it is offered
   * only until the person says anything after it.
   */
  continuePlaybook?: (text: string, playbook?: PlaybookRequest) => void;
  /** Send an ask card's option, by its label verbatim: the backend resolves the reply against the labels it offered. */
  selectAsk?: (label: string) => void;
}

// ========== Message Data Types (from GraphQL/API) ==========

export interface MessageDataBase {
  type: MessageType;
}

export interface TextMessageData extends MessageDataBase {
  type: 'TEXT';
  text?: string;
  /** Entity references the user attached to the message. Wire shape is
   *  `[{ type, id }]`; rows missing `id` are dropped by the history
   *  processor, so `id` is optional here. */
  contextItems?: Array<{ type?: string; id?: string }>;
  /** The playbook the message started, typed or tapped (`/slow-laptop`). */
  playbookCommand?: string | null;
}

export interface ThinkingMessageData extends MessageDataBase {
  type: 'THINKING';
  text?: string;
}

/** Persisted attachments row (GraphQL `RecordData`): the same array the live chunk carries, so history and realtime
 *  share one decoder. Left untyped: it is unvalidated wire data, and `createMingoDecoder` turns it into source parts. */
export interface AttachmentsMessageData extends MessageDataBase {
  type: 'ATTACHMENTS';
  sources?: unknown;
}

/** Persisted `RECORD_CARDS` row (GraphQL `RecordCardsData`); the live chunk has the same shape. */
export interface RecordCardsMessageData extends MessageDataBase {
  type: 'RECORD_CARDS';
  records?: unknown;
}

/** Persisted `ASK` row (GraphQL `AskData`). `text` is the intro sentence, ordinary answer text ahead of the card: the
 *  split the live `ASK` chunk carries. */
export interface AskMessageData extends MessageDataBase {
  type: 'ASK';
  text?: string;
  question?: string;
  /** WIRE shape: `label` is optional here because the backend can (and does) ship label-less rows; the decoder drops
   *  them, which is what turns this into the card's `AskOptionData[]`. */
  options?: Array<{ label?: string; description?: string }>;
}

export interface ExecutingToolMessageData extends MessageDataBase {
  type: 'EXECUTING_TOOL';
  integratedToolType?: string;
  toolFunction?: string;
  /** Backend-issued human-readable title (wire field, mirrors `ChunkData.title`). */
  title?: string;
  /** Backend-issued human-readable explanation (what/why) of the tool call. */
  toolExplanation?: string;
  /** WIRE shape of the policy review: normalized by `normalizePolicyReview` on the way in. */
  policyReview?: unknown;
  parameters?: Record<string, unknown>;
  toolExecutionRequestId?: string;
}

export interface ExecutedToolMessageData extends MessageDataBase {
  type: 'EXECUTED_TOOL';
  integratedToolType?: string;
  toolFunction?: string;
  /** Backend-issued human-readable title (wire field, mirrors `ChunkData.title`). */
  title?: string;
  parameters?: Record<string, unknown>;
  result?: string;
  success?: boolean;
  toolExecutionRequestId?: string;
}

export interface ApprovalRequestMessageData extends MessageDataBase {
  type: 'APPROVAL_REQUEST';
  approvalRequestId?: string;
  approvalType?: string;
  command?: string;
  explanation?: string;
  /** Present when the approval is a batch of tool calls (new format). WIRE shape: the review is normalized on replay. */
  toolCalls?: Array<Omit<PendingToolCallData, 'policyReview'> & { policyReview?: unknown }>;
}

export interface ApprovalResultMessageData extends MessageDataBase {
  type: 'APPROVAL_RESULT';
  approvalRequestId?: string;
  approved?: boolean;
  approvalType?: string;
  /** Display name of the user who resolved the request; null/absent for system actions. */
  resolvedByName?: string | null;
}

/**
 * Persisted escalation-offer row. The PENDING row carries `text`/`origin`;
 * the resolution is a SECOND row with the same `offerId`, state
 * APPROVED/DECLINED/SUPERSEDED and no text — matched on replay by id.
 */
export interface EscalationOfferMessageData extends MessageDataBase {
  type: 'ESCALATION_OFFER';
  offerId?: string;
  state?: string;
  text?: string;
  origin?: string;
  resolvedByUserId?: string | null;
  resolvedByName?: string | null;
}

export interface TicketEscalatedMessageData extends MessageDataBase {
  type: 'TICKET_ESCALATED';
  ticketId?: string;
  ticketNumber?: number;
  reason?: TicketEscalationReason;
  text?: string;
}

/** The files a chat's ticket took (a SYSTEM row of its own): the same field names as the live chunk. */
export interface TicketFilesAddedMessageData extends MessageDataBase {
  type: 'TICKET_FILES_ADDED';
  ticketId?: string;
  ticketNumber?: number | null;
  attachedFileCount?: number;
}

/** Persisted ticket lifecycle row: the same field names as the live chunk (see `TicketEventData`), decoded by the same
 *  mapper. Fields are wire-shaped (`| null`): every one is a nullable GraphQL scalar. */
export interface TicketEventMessageData extends MessageDataBase {
  type: 'TICKET_EVENT';
  kind?: string | null;
  actorId?: string | null;
  actorName?: string | null;
  actorType?: string | null;
  reason?: string | null;
  targetStatusKind?: string | null;
}

export interface ErrorMessageData extends MessageDataBase {
  type: 'ERROR';
  error?: string;
  details?: string;
}

export interface AIMetadataMessageData extends MessageDataBase {
  type: 'AI_METADATA';
  modelName?: string;
  providerName?: string;
  provider?: string;
  contextWindow?: number;
}

/**
 * What the backend adds to a reply's token usage once it reports the prompt cache: the reply's input split into the
 * part read fresh, the part reused from the cache and the part written to it (the three add up to `inputTokensSize`),
 * and the share of `contextSize` at which the chat's memory is compacted. Absent from older backends and from replies
 * saved before the split was recorded: each field is then unset or null, never a guessed 0.
 */
export interface TokenUsageCacheSplit {
  uncachedInputTokensSize?: number | null;
  cacheReadTokensSize?: number | null;
  cacheWriteTokensSize?: number | null;
  /** A ratio, e.g. `0.8`: memory is compacted once the chat holds more than this share of `contextSize`. */
  compactionThreshold?: number | null;
}

export interface TokenUsageData extends TokenUsageCacheSplit {
  inputTokensSize: number;
  outputTokensSize: number;
  totalTokensSize: number;
  contextSize: number;
}

export interface SystemMessageData extends MessageDataBase {
  type: 'SYSTEM';
  text?: string;
}

/**
 * Human-technician takeover row. A REALTIME-only concept: a persisted `DIRECT_MESSAGE` row contributes nothing on reload
 * (`processHistoricalMessages` pins it). Declared here so the wire shape is nameable without `any`.
 */
export interface DirectMessageData extends MessageDataBase {
  type: 'DIRECT_MESSAGE';
  text?: string;
}

export interface ContextCompactionStartMessageData extends MessageDataBase {
  type: 'CONTEXT_COMPACTION_START';
}

export interface ContextCompactionEndMessageData extends MessageDataBase {
  type: 'CONTEXT_COMPACTION_END';
  summary?: string;
}

/** One address of an email: its name when the email gave one. */
export interface EmailAddressData {
  address: string;
  name?: string | null;
}

/**
 * An email's envelope, the second part of an email message (the first is the TEXT of its body, quotes stripped). Only an
 * email-to-ticket backend has it, and a host asks for it with the history's `email` option.
 */
export interface EmailMessageData extends MessageDataBase {
  type: 'EMAIL';
  direction?: 'INBOUND' | 'OUTBOUND' | null;
  from?: EmailAddressData | null;
  to?: EmailAddressData[] | null;
  cc?: EmailAddressData[] | null;
  subject?: string | null;
  /** The folded part: the quoted thread and the signature. */
  quotedText?: string | null;
  /** A reply's state at the provider; null on an inbound email. */
  deliveryState?: 'SENDING' | 'DELIVERED' | 'FAILED' | null;
  deliveryFailureReason?: string | null;
  /** An automatic email (an out-of-office, a delivery report). */
  automatic?: boolean | null;
}

export type MessageData =
  | EmailMessageData
  | TextMessageData
  | ThinkingMessageData
  | AskMessageData
  | AttachmentsMessageData
  | RecordCardsMessageData
  | ExecutingToolMessageData
  | ExecutedToolMessageData
  | ApprovalRequestMessageData
  | ApprovalResultMessageData
  | EscalationOfferMessageData
  | TicketEscalatedMessageData
  | TicketFilesAddedMessageData
  | TicketEventMessageData
  | ErrorMessageData
  | AIMetadataMessageData
  | SystemMessageData
  | DirectMessageData
  | ContextCompactionStartMessageData
  | ContextCompactionEndMessageData;

// ========== Historical Message Types ==========

export interface HistoricalMessage {
  id: string;
  dialogId?: string;
  chatType?: string;
  createdAt: string;
  owner?: MessageOwner;
  /** What the row holds, one entry per part, as the backend's `Message.parts` answers it. */
  parts?: MessageData[];
  /** Persisted stream sequence of this row's last chunk (the backend's `lastChunkStreamSeq`). Passed through to the
   *  message's `metadata.streamSeq` so `mergeHistoryWithRealtime` can decide coverage per-role (a synthetic is covered
   *  only by a persisted row of its OWN role reaching its seq). Optional: absent for rows the backend doesn't stamp (e.g.
   *  user MESSAGE_REQUEST rows), which then don't participate in seq coverage. */
  lastChunkStreamSeq?: number | null;
  /** The files the message carries (`Message.attachments`, asked for only with attachments on). Unvalidated wire data:
   *  `openFrameMessageAttachmentsOf` reads it. */
  attachments?: unknown;
  /** The saved rules the message followed (`Message.appliedMingoRules`, asked for only with applied rules on).
   *  Unvalidated wire data: `appliedRulesOf` reads it. */
  appliedMingoRules?: unknown;
  /** The session notes used in the answer. Unvalidated wire data read by `appliedSessionNotesOf`. */
  appliedMingoSessionNotes?: unknown;
}
