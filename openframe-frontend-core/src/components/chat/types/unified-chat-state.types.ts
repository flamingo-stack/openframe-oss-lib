'use client';

/**
 * UnifiedChatState — the return shape that BOTH transport hooks must satisfy.
 *
 * Two transport implementations live behind this contract:
 *   - SSE: talks to the hub backend
 *   - NATS: talks to the OpenFrame backend
 *
 * The public `useUnifiedChat` hook hands the panel the host's engine, else the hub's, in
 * this shape. Consumers (`EmbeddableChat`, advanced custom
 * embedders) work against this contract and never see which transport is live.
 *
 * Fields that only one transport can populate are typed as nullable (per-turn
 * LLM metadata is SSE-only). Where there is none they're null.
 */

import type { ChatAttachment } from '../../../chat-protocol/attachment';
import type { OpenFrameMessageAttachment } from '../../../chat-protocol/attachment-profiles';
import type { ChatMessage } from '../../../chat-protocol/chat-message';
import type { PlaybookRequest } from '../../../chat-protocol/playbook';
import type { ChatRef } from '../chat-ref.types';
import type { ChatUsagePanelData } from '../usage/chat-usage';
import type { DialogItem } from './component.types';
import type { ChatContextItem } from './context-item.types';
import type { ChatMessageActions, TokenUsageCacheSplit } from './message.types';

// ─── Dialog-list host contract (shared by the NATS + SSE adapters) ───────────

/** Page-fetch parameters passed to a host `fetchDialogs` callback. The
 *  adapter owns the cursor — the host only resolves it against the backend.
 *  `search` is present ONLY when the adapter runs a server-side list search
 *  (never spread as an `undefined` key). */
export interface FetchDialogsParams {
  cursor?: string;
  limit?: number;
  search?: string;
  /** The owner filter, for a host that has one (`dialogScopes`): only the viewer's dialogs, or everyone's. */
  scope?: 'my' | 'all';
}

/** Successful `fetchDialogs` response. `nextCursor: null` means "no more
 *  pages" — used to terminate the infinite-scroll observer in the list. */
export interface FetchDialogsResult {
  dialogs: DialogItem[];
  nextCursor: string | null;
}

/**
 * Dialog-management capabilities a chat engine exposes to `EmbeddableChat`
 * (`UnifiedChatState.dialogCapabilities`), whether the engine is the panel's
 * own or one a host provides (`ChatEngineProvider`).
 */
export interface ChatDialogCapabilities {
  /** Show "Rename Chat" in the row ⋯ menu and the conversation header. */
  canRename?: boolean;
  /** Show "Archive Chat" in the row ⋯ menu and the conversation header. */
  canArchive?: boolean;
  /** Pages archived dialogs — presence gates the archive page + header button. */
  fetchArchivedDialogs?: (params: FetchDialogsParams) => Promise<FetchDialogsResult>;
  /** Restores an archived dialog — presence gates the restore button. */
  unarchiveDialog?: (id: string) => Promise<void>;
  /** Current list-search term (host/adapter owned; the list never filters). */
  searchQuery?: string;
  /** Presence wires the header magnifier + the rail's search field. */
  onSearchChange?: (query: string) => void;
  /** "Copy Chat Link" — the owner of the URL shape + clipboard write. */
  onCopyLink?: (dialog: DialogItem) => void;
  /**
   * "Compact Chat Memory" — summarizes the dialog's AI context on demand. The
   * host owns the request and its feedback; the compaction itself streams into
   * the thread as the usual context-compaction message.
   */
  compactDialog?: (dialog: DialogItem) => void;
  /**
   * When the list has settled EMPTY and is unsearched, land on the composer
   * instead of an empty "Current Chats" screen.
   *
   * A policy, not a transport detail: a public marketing panel must not make a
   * first-time visitor tap through an empty list to ask a question, while a
   * signed-in workspace panel wants the list (with its "Start New Chat"
   * affordance) as the landing surface. Omit to keep the list.
   */
  emptyListSkipsToCompose?: boolean;
}

/**
 * "This panel owns a conversation list, and no optional affordance on it."
 *
 * A frozen module singleton so it is referentially stable across renders —
 * it is read inside memo dependency lists, where a fresh `{}` would
 * invalidate them on every pass.
 */
export const EMPTY_DIALOG_CAPABILITIES: ChatDialogCapabilities = Object.freeze({});

// ─── Per-dialog token usage (Mingo backend telemetry) ────────────────────────

/**
 * Token usage snapshot for the active Mingo dialog, hydrated from the
 * backend's `dialog.tokenUsage` GraphQL field. Mirrors the shape returned
 * by the openframe `dialogs` GraphQL endpoint so hosts can pass it through
 * `fetchDialogMessages` without re-mapping.
 *
 * Null when no Mingo dialog is active, when the backend hasn't reported
 * usage yet, or on the hub's chat (SSE telemetry surfaces via
 * `currentInputTokens`/`currentOutputTokens` instead).
 */
export interface DialogTokenUsage extends TokenUsageCacheSplit {
  /** Backend chat-type discriminator, e.g. `ADMIN_AI_CHAT`. Free-form. */
  chatType?: string;
  /** Total input tokens consumed so far in this dialog. */
  inputTokensSize: number;
  /** Total output tokens emitted so far in this dialog. */
  outputTokensSize: number;
  /** Sum of input + output. May be > input + output when the backend
   *  counts cache reads in a separate bucket — trust the backend value. */
  totalTokensSize: number;
  /** Current LLM context-window occupancy in tokens — what the model
   *  has loaded right now, not the cumulative dialog sum. */
  contextSize?: number;
}

// ─── Connection state (transport-level) ──────────────────────────────────────

/**
 * High-level transport connection status. Drives any UI affordance that
 * needs to communicate "live tail is/isn't healthy" to the user. The hub's
 * chat (SSE) reports `'connected'` whenever a turn isn't streaming
 * — the SSE side is request-response and has no long-lived socket.
 */
export type ChatConnectionState = 'connected' | 'connecting' | 'disconnected';

// ─── Streaming phase (unified across transports) ─────────────────────────────

/**
 * Granular streaming-status enum the chat shell uses to render the
 * "Thinking..."/"Streaming..." indicator above the input.
 *
 * - 'idle'      → no in-flight turn
 * - 'thinking'  → request fired; no streamed text yet
 * - 'streaming' → the turn's stream opened; output in progress
 *
 * Common to the hub's chat (SSE) and an agent's chat (NATS) — the phase
 * machine fires identically in either transport, just driven by
 * different chunk boundaries.
 */
export type StreamingPhase = 'idle' | 'thinking' | 'streaming';

// ─── Usage breakdown (SSE-only telemetry) ────────────────────────────────────

/**
 * Cross-call token-usage breakdown extracted from the `finish` chunk's usage.
 * Surfaces sub-call costs for the Haiku rewriter/classifier/summarizer
 * pipeline plus the routing decision for the main answer.
 *
 * Lives on `UnifiedChatState.currentUsageBreakdown` as `null` until the
 * server's `finish` chunk lands. Always `null` on an agent's chat: NATS
 * agent doesn't surface this telemetry.
 */
export interface UnifiedUsageBreakdown {
  haikuRewriter?: { input: number; output: number };
  haikuClassifier?: { input: number; output: number };
  haikuSummarizer?: { input: number; output: number };
  routedAnswer?: { model: string; complexity: string; thinkingBudget: number };
}

// ─── startNewDialog options ──────────────────────────────────────────────────

/** How a new dialog starts. Every field is optional; an adapter reads what it can do. */
export interface ChatNewDialogOptions {
  /** Its name, given by the app (a tour, a launcher), so the list never shows it as a new chat. */
  title?: string;
  /** What it is opened for (the backend's intent: create one entity). The backend writes the first message. */
  intent?: string;
  /** A first message sent into it once it is open. */
  prompt?: string;
  /** The playbook that first message starts. */
  playbook?: PlaybookRequest;
}

// ─── sendMessage options ─────────────────────────────────────────────────────

/**
 * Options passed to `sendMessage`. Kept narrow on purpose — transport-specific
 * extras stay inside the transport implementation, not on the public surface.
 * Add fields here only when BOTH transports honour them.
 */
export interface UnifiedSendMessageOptions {
  /**
   * Treat the user message as background context only — added to the LLM
   * history so the model sees it, but NOT rendered in the UI. Used by hosts
   * to fire post-approval auto-continuation turns. The assistant response
   * still renders normally.
   */
  hidden?: boolean;

  /**
   * Image attachments uploaded via `useChatAttachments` to ride alongside
   * the user message, as `file` parts of it.
   *
   * The hub's chat (SSE): forwarded to the hub's `/api/docs/chat` endpoint.
   * An agent's chat (NATS): ignored (agent backend does not currently accept
   * image attachments — adapter will silently drop).
   */
  attachments?: ChatAttachment[];

  /**
   * Entity-context items the user attached via the composer's context picker
   * (the `+` "Assign Item" menu or the `@`-mention trigger). The lib collects
   * the selection and hands it to the host here on send; the host folds them
   * into its outgoing request payload (e.g. `contextItems: [{ type, id }]`).
   * Empty/undefined when the picker isn't configured or nothing is selected.
   */
  contextItems?: ChatContextItem[];

  /**
   * The OpenFrame (Mingo, Fae) chat files the message carries: ready files, each `id` the server's attachment id. The
   * optimistic bubble draws them, and the host's publish sends their ids (`MingoSendMessageInput.attachmentIds`). With
   * files the text may be empty. Absent without the feature.
   */
  openframeAttachments?: readonly OpenFrameMessageAttachment[];

  /**
   * The playbook this message starts: its address, how it was started and the form card's answers. The message's text
   * stays what the person sees. The hub's chat sends it beside the message; a live tail's host folds it into its own
   * request, or leaves it out (its agent reads the command in the text).
   */
  playbook?: PlaybookRequest;

  /**
   * Told why the send failed (the transport's error) before `sendMessage` resolves `false`, so the composer can hand
   * it to the host with the files it puts back (`OpenFrameChatAttachments.onMessageSendFailed`). The chat engine calls
   * it; an adapter that settles its own failures may not.
   */
  onSendFailed?: (error: unknown) => void;

  /**
   * The message belongs to the dialog on screen and nowhere else (an answer to a card in its thread): it goes there even
   * while a new dialog is being created, which otherwise takes the sends made meanwhile. The chat engine reads it.
   */
  inOpenDialog?: boolean;
}

// ─── Return shape ────────────────────────────────────────────────────────────

/**
 * The contract every transport hook returns. Stable across SSE and NATS —
 * consumers depend on this shape and never branch on the transport themselves.
 *
 * Per-turn LLM telemetry (provider, token counts, cache-hit %) is SSE-only.
 * On an agent's chat those fields are `null` because NATS-agent doesn't surface
 * per-turn LLM metadata the same way.
 */
export interface UnifiedChatState {
  // ─── Message thread ───────────────────────────────────────────────────────
  messages: ChatMessage[];

  /**
   * What a message's controls do (approve, reject, an ask card's option, a suggestion chip). Parts hold no callbacks, so
   * the renderer reaches these. A stable object: the message memo compares it by reference.
   */
  actions: ChatMessageActions;

  /**
   * The approval tiers drawn in the thread while pending; another tier's card waits for its resolution (it takes the
   * consumer's escalation treatment). `undefined` draws every tier. The part holds its tier
   * (`approval.descriptor.approvalType`), and `approvalDisplaysInline` is the one rule.
   */
  displayApprovalTypes?: readonly string[];

  /**
   * True while a user turn is in progress — server-side thinking, streaming,
   * or both. Driven by `streamingPhase` and, where the transport is a stream,
   * by that stream being open; exposed as a flat boolean for the chat-input
   * "submit disabled" affordance.
   */
  isLoading: boolean;

  /** Granular phase for the "Thinking..."/"Streaming..." status row above input. */
  streamingPhase: StreamingPhase;

  /**
   * The message the running turn writes into, when the transport names it: a card's answer continues the card's message,
   * which a newer answer may have followed. Unset or null, the last message is the one being written.
   */
  writingMessageId?: string | null;

  /** True while the adapter is rebuilding the message list from the
   *  server-side transcript store (the hub's chat mount-time hydration). Optional —
   *  transports without server hydration (NATS manages its own dialog
   *  loading) never set it. */
  isHydratingHistory?: boolean;

  // ─── Actions ──────────────────────────────────────────────────────────────
  /** Resolution MAY carry a boolean success flag (`false` = the request
   *  failed) — consumed by batch approve-all loops to mark failed rows.
   *  Callers that only await it are unaffected (`void` = success). */
  sendMessage: (text: string, options?: UnifiedSendMessageOptions) => Promise<void | boolean>;

  /** Abort the in-flight stream. No-op when idle. */
  stopMessage: () => void;

  /** Wipe the local message buffer. Does not touch server-side history. */
  clearMessages: () => void;

  /**
   * Trigger the chat's "Discuss this row" affordance — opens a focused
   * thread scoped to a specific RAG entity. The hub's chat only; on an agent's chat
   * this is a no-op (the agent has no entity-id-filtered retrieval).
   */
  discussRef: (ref: ChatRef) => void;

  /**
   * Trigger the chat's "Display this row" affordance — same as `discussRef`
   * but for read-only card display rather than a question. The hub's chat only:
   * it dispatches a `/<cmd> display "<x>"` slash command, and only the SSE
   * transport has a slash-command registry.
   *
   * OPTIONAL, and OMITTED — not stubbed — by adapters that have no display
   * path. Consumers gate the affordance on its presence (`entity-cards`'
   * dispatcher falls back to "Ask Mingo" when it is absent), so a no-op stub
   * renders a dead "Display" row where the action that works belongs.
   */
  displayRef?: (ref: ChatRef) => void;

  // ─── Per-turn LLM metadata (the hub's chat only) ──────────────────────────
  /**
   * Provider key recognised by `<ModelDisplay>` for icon selection.
   * Values: 'anthropic' | 'openai' | 'google' (case-insensitive).
   * Null on an agent's chat and during the brief window before the server's
   * first `message-metadata` chunk arrives.
   */
  currentProvider: string | null;

  /** Display label for the active model, e.g. "Sonnet 4.6". Null on an agent's chat. */
  currentModelLabel: string | null;

  /** Model's context-window cap in tokens. Null on an agent's chat. */
  currentContextWindowMaxTokens: number | null;

  /** Input tokens for the current turn (from the first usage chunk). Null on an agent's chat. */
  currentInputTokens: number | null;

  /** Output tokens for the current turn (only known after stream end). */
  currentOutputTokens: number | null;

  /**
   * What the chat holds now (the last request's whole input plus its output), for the context gauge. Unset or null, the gauge
   * reads input plus output, which on a turn with a follow-up counts the same history twice.
   */
  currentContextTokens?: number | null;

  /** Cache-hit % (read / total-input × 100). Only known after stream end. */
  currentCacheHitRatePct: number | null;

  /**
   * Cross-call token-usage breakdown (Haiku rewriter/classifier/summarizer
   * + routed-answer telemetry). Null until the `finish` chunk's usage
   * arrives. Always null on an agent's chat.
   */
  currentUsageBreakdown: UnifiedUsageBreakdown | null;

  /**
   * The Usage panel behind the composer's token counter (an agent's chat, e.g. Mingo). Set, the counter opens it on
   * click; unset or null, the counter is plain text as before (Fae, the hub's chat). The counter's own figures (`currentContextTokens`,
   * `currentContextWindowMaxTokens`) are the panel's Chat Context.
   */
  usagePanel?: ChatUsagePanelData | null;

  // ─── Dialog management (an agent's chat: its backend; the hub's chat: its server) ───
  //
  // All fields below are optional in practice: a transport adapter that
  // doesn't manage multi-dialog history (older `useNatsChatAdapter`
  // configs, the hub's chat without `chatConversationsUrl`) returns the
  // empty/null defaults so existing consumers keep working unchanged.
  // Callers gate UI on `dialogs.length > 0` or `activeDialogId != null`.

  /**
   * History of dialogs available to this chat. An agent's chat: paginated
   * from the openframe backend. The hub's chat: the server's conversation
   * list (`chatConversationsUrl`). Empty when the active adapter doesn't
   * expose dialog management.
   */
  dialogs: DialogItem[];

  /** Currently-selected dialog id, or `null` when no dialog is active
   *  (draft state — "start a new conversation"). */
  activeDialogId: string | null;

  /**
   * The open conversation's own record, when the host resolves one. A
   * conversation reached by link, notification or reload is not necessarily in
   * `dialogs` - it may be archived, or past the pages loaded so far - and
   * without its record the panel has no title, owner or restore action for it,
   * and no way to know it is archived: `archived` on it makes the conversation
   * read-only exactly as opening it from the Chat Archive does. Keyed on `id`:
   * a record for another dialog than `activeDialogId` is ignored. The host
   * keeps it current - once its `unarchiveDialog` resolves, the record must no
   * longer say archived.
   */
  activeDialog?: DialogItem | null;

  /** Switch the panel to an existing dialog. Idempotent — selecting the
   *  active id is a no-op. Pass `null` to drop back to draft state. */
  selectDialog: (id: string | null) => void;

  /** Allocate a fresh dialog and switch to it. Returns the new dialog id. When the
   *  adapter doesn't support creation, resolves to `null`. `options` names it, opens it for an intent, or sends a
   *  first message into it (a launcher's "Ask about X"); an adapter that has no use for one ignores it. */
  startNewDialog: (options?: ChatNewDialogOptions) => Promise<string | null>;

  /**
   * Why the open dialog could not be read, or null: its record does not resolve (deleted, someone else's, a mistyped
   * link) or its history failed. Without it such a dialog renders as an ordinary empty thread and says nothing.
   */
  dialogError?: string | null;

  /** The thread's tail is a context compaction still running: the composer stays locked, as for a turn. */
  isCompacting?: boolean;

  /**
   * Read the open dialog's history again (a ticket reopened elsewhere), through the same door as its first read. The
   * older pages the thread loaded above its first page stay.
   */
  reloadHistory?: () => void;

  /** Delete a dialog from history. No-op (resolves) when the adapter doesn't
   *  expose `deleteDialog`.
   *
   *  REJECTS when the backend call fails — the row is kept and the error is
   *  re-thrown so a confirmation modal can stay open for a retry instead of
   *  closing over a write that never landed. Callers must `await`/`.catch()`;
   *  a bare `void state.deleteDialog(id)` produces an unhandled rejection. */
  deleteDialog: (id: string) => Promise<void>;

  /** Rename a dialog. Optimistically updates the title in the local list.
   *  No-op (resolves) when the adapter doesn't expose a rename callback.
   *
   *  ALWAYS RESOLVES — unlike `deleteDialog` / `archiveDialog`. A failure rolls
   *  the optimistic title back and is logged, never re-thrown, because
   *  `useChatDialogManager` fires rename as `void renameDialog(...)` and closes
   *  its modal immediately; rejecting here would only produce an unhandled
   *  rejection. The rollback is the user-visible signal. */
  renameDialog: (id: string, title: string) => Promise<void>;

  /** Archive a dialog (removes it from the active list). No-op (resolves) when
   *  the adapter doesn't expose an archive callback.
   *  REJECTS on failure, keeping the row — see `deleteDialog`. */
  archiveDialog: (id: string) => Promise<void>;

  /** True while the dialog list is being fetched for the first time. */
  isDialogsLoading: boolean;

  /**
   * True while a new dialog is being created, until the render that opens it: the composer then belongs to that dialog.
   * Absent on an adapter that creates none.
   */
  isCreatingDialog?: boolean;

  /**
   * True while a new dialog that starts with a message is being created from the dialog on screen. The assistant answers
   * that message first, so no other is sent: the composer keeps the next one, as it does during an answer.
   */
  isFirstTurnPending?: boolean;

  /** True when the initial dialog-list load FAILED (e.g. backend down).
   *  Lets the UI distinguish a load error from a genuinely empty list and
   *  show a retry affordance instead of the new-user empty state. */
  dialogsError: boolean;

  /** Re-run the initial dialog-list load — retry after `dialogsError`. */
  reloadDialogs: () => void;

  /** True while message history for the active dialog is being fetched. */
  isMessagesLoading: boolean;

  /** Whether more dialogs remain on the server (server cursor pagination). */
  hasMoreDialogs: boolean;

  /** Fetch the next page of dialogs. No-op when `hasMoreDialogs` is false. */
  loadMoreDialogs: () => Promise<void>;

  /** Ownership scope of `dialogs` — `'my'` (current user's chats) or `'all'`
   *  (every admin's). Optional: adapters without ownership data omit it and
   *  the "My Chats / All Chats" selector stays hidden. The HOST owns the
   *  filtering — `dialogs` must already reflect this scope. */
  dialogScope?: 'my' | 'all';

  /** Switch the ownership scope — see `dialogScope`. */
  setDialogScope?: (scope: 'my' | 'all') => void;

  /** Whether more historical messages remain in the active dialog. */
  hasMoreMessages: boolean;

  /** Fetch the next page of historical messages for the active dialog. */
  loadMoreMessages: () => Promise<void>;

  /**
   * THE conversation-list signal. Present iff this state owns a conversation
   * list; absent = a single-thread panel. `EmbeddableChat` gates the whole
   * history surface — rail, stacked list, archive page, rename/archive menus,
   * header search — on its presence alone, so the panel never asks WHICH
   * transport it is talking to. Each field inside it then gates one
   * affordance, on the same rule the rest of this file uses: the presence of
   * a callback IS the capability.
   *
   * Deliberately ONE field, not a `dialogsManaged` boolean beside an object:
   * two signals derived from the same predicate can disagree, and every
   * producer would have to remember to set both.
   */
  dialogCapabilities?: ChatDialogCapabilities;

  // ─── Per-dialog token usage (an agent's chat only) ────────────────────────

  /** Cumulative token usage for the active agent dialog. Null on the hub's
   *  chat or when the backend hasn't reported usage yet. Per-turn
   *  metadata (`currentInputTokens` etc.) is orthogonal — that fires on
   *  every SSE usage chunk, while this hydrates from the dialog
   *  fetch + live `TOKEN_USAGE` events. */
  dialogTokenUsage: DialogTokenUsage | null;

  // ─── Connection state ─────────────────────────────────────────────────────

  /** High-level transport connection state. Drives reconnect UI on
   *  an agent's chat; always `'connected'` on the hub's chat (SSE is request-
   *  response and has no persistent socket to monitor). */
  connectionState: ChatConnectionState;
}
