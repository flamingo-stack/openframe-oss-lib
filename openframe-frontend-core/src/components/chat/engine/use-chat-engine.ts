'use client';

/**
 * useChatEngine: THE web chat, for every host (the hubs, OpenFrame Mingo, the Fae client), as one `UnifiedChatState`. A
 * host hands it a transport (`ChatTransport`) and a history backend (`ChatHistoryBackend`), and optionally the thread
 * store to keep its threads in.
 *
 *   live tail:  transport.useLiveTail ─→ catch-up buffer ─→ useChatChunkProcessor ─→ ChatThreadStore (the reducers)
 *               transport.publish / stop / approve / reject ←─ the state's commands
 *   stream:     transport.openTurn ─→ UiChunk ─→ ChatThreadStore (`useStreamTurns`), a send and an approval each a turn
 *   history:    history.fetchDialogMessages ─→ processHistoricalMessages ─→ store.hydrate
 *
 * The store decides how long a thread lives. Without one the engine keeps its own, for the life of the component; a host
 * that hands in a module-level store (`createChatThreadStore`) keeps its threads across unmounts, so a chat reopened
 * mid-turn shows the turn.
 *
 * Who owns the active dialog: with `history.fetchDialogs` the engine owns the list and the selection (managed); without
 * it a host that passes `dialogId` owns the selection (controlled), and one that does not leaves it to the engine
 * (`selectDialog`), a window that shows one dialog at a time (the Fae client).
 *
 * Everything a chat does with a dialog is here, once, and a host only names what its backend can do: the list with its
 * server-side search and owner scope (`dialogScopes`), the open dialog's record and why it could not be read
 * (`fetchDialog`, `dialogError`), a dialog created on the first send or for a launcher (`createDialog`,
 * `startNewDialog`), the composer lock of a compaction, a publish that waits for the tail (`awaitsSubscription`), the
 * optimistic answers of approvals and escalation offers, and a failed send's row.
 *
 * What a chat did beside this before, each host on its own, is here too: the list's first page and the open dialog's
 * record read again on a timer (`refresh`), a composer locked by a turn whose end never arrived released by an idle
 * record, a history read again on request (`reloadHistory`), the viewer's own direct message closing the turn it opened,
 * a card's Display (`slashCommands`), the link to copy (`copyDialogLink`) and the faces of history rows (`avatarUrlOf`).
 *
 * `active` gates the network work (the tail, the back-fill, the list), so the unified chat can keep an engine mounted for
 * a mode that is not showing. The thread is kept. The transport's kind is fixed for the life of the engine.
 */

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  approvalRequestIdOf,
  type ChatEmailEnvelope,
  type ChatMessage,
  type ChatMessageMetadata,
} from '../../../chat-protocol/chat-message';
import { defaultTableIdForDocumentType } from '../../../utils/source-icons';
import type { ChatRef } from '../chat-ref.types';
import { useChunkCatchup } from '../hooks/use-chunk-catchup';
import { useManagedDialogList } from '../hooks/use-managed-dialog-list';
import { CHAT_HISTORY_PAGE_SIZE } from '../mingo-chat-history';
import type { ChatDialogSide } from '../stream/chat-dialog-store';
import type { ChatApprovalStatus, ChunkData } from '../types';
import type { AssistantType } from '../types/chat.types';
import type { DialogItem, SlashCommandSummary } from '../types/component.types';
import type { ChatApprovalOptions, ChatMessageActions } from '../types/message.types';
import type {
  ChatConnectionState,
  ChatDialogCapabilities,
  ChatNewDialogOptions,
  UnifiedChatState,
  UnifiedSendMessageOptions,
  UnifiedUsageBreakdown,
} from '../types/unified-chat-state.types';
import { DISPLAY_ACTION_ID, writeCommandArgument } from '../utils/command-argument';
import { withCommandRecords } from '../utils/command-record';
import { buildDiscussPrompt } from '../utils/discuss-ref-prompt';
import { extractIncompleteTailState, isCompactingTail } from '../utils/extract-incomplete-message-state';
import { refetchedFirstPageThread, rowsDrawnDuringRead } from '../utils/history-merge';
import { processHistoricalMessages } from '../utils/process-historical-messages';
import { sanitizeTitleForChat } from '../utils/slash-dispatch-utils';
import {
  findLatestPendingId,
  pendingApprovalIdOf,
  pendingOfferIdOf,
  threadForDisplay,
  withThreadAuthor,
  type ThreadAuthorNames,
} from '../utils/thread-display';
import { chatDialogSideKey, createChatDialogSidesStore } from './chat-dialog-sides';
import { createChatThreadStore, type ChatThreadStore } from './chat-thread-store';
import type {
  ChatDialogRecord,
  ChatHistoryBackend,
  ChatRememberedDialog,
  ChatTransport,
  FetchDialogMessagesResult,
  UseChatLiveTail,
} from './chat-transport';
import {
  useChatChunkProcessor,
  type ChatChunkObservers,
  type ChatDirectMessageRules,
} from './use-chat-chunk-processor';
import { useChatThread } from './use-chat-thread';
import { useDialogCreate } from './use-dialog-create';
import { useStreamTurns } from './use-stream-turns';

export interface UseChatEngineConfig {
  transport: ChatTransport;
  history?: ChatHistoryBackend;
  /** Where the threads live. Default: a store of the engine's own, for the life of the component. */
  store?: ChatThreadStore<string>;
  /**
   * The side of the dialog this engine shows, for a dialog with sides (a ticket's end-user chat beside its technician's).
   * Its threads are kept under (dialog, side) in a store of dialogs with sides (`createChatDialogSidesStore`), where an
   * approval answered or a tool run on one side shows on the others. Fixed for the life of the engine.
   */
  side?: ChatDialogSide;
  /**
   * The dialog is in direct mode as far as the host knows (a person took it over): the thread drops the assistant's
   * chunks from the moment it is set, before a direct message on the wire says so.
   */
  directMode?: boolean;
  /**
   * The email a send goes out as, read when it is sent, while the host sends it by email (a reply by email on a ticket):
   * its row draws as that email, "Sending…", until the history brings the stored one. `undefined`: a chat message.
   */
  emailOfSend?: () => ChatEmailEnvelope | undefined;
  /**
   * The model the newest answer in the dialog's history ran on is the badge's, before the host's baseline
   * (`modelProvider`, `modelLabel`): its label, by provider and model id. Without it the badge is the baseline until a
   * turn names its model.
   */
  historyModelLabel?: (provider: string, model: string) => string;
  /**
   * The active dialog in bare-transport mode (no `history.fetchDialogs`): the host's, verbatim, `null` for none. Ignored
   * in managed mode, where the engine owns the selection.
   */
  dialogId?: string | null;
  /** Approval tiers drawn as actionable cards (default `['CLIENT']`): another tier's card waits on someone else. */
  displayApprovalTypes?: readonly string[];
  /** The assistant's name on a history page's rows (default 'Mingo'). */
  assistantName?: string;
  /** Which assistant a history page's rows and a new dialog's greeting are drawn as (default 'mingo'). */
  assistantType?: AssistantType;
  /** Only the history rows of this chat type (`ADMIN_AI_CHAT` for Mingo). */
  chatTypeFilter?: string;
  dialogsPageSize?: number;
  messagesPageSize?: number;
  /** The composer's model badge before a turn names one (the host's AI configuration). */
  modelProvider?: string | null;
  modelLabel?: string | null;
  /** The assistant's face on a history page's rows. */
  assistantAvatar?: string;
  /**
   * The thread as drawn: a row with no author is the assistant's (its name and face), the viewer's own (`names.own`) or
   * another person's (`names.other`, a technician). Omitted, rows are drawn as the reducer wrote them.
   */
  authors?: { assistant: { name: string | undefined; avatar: string | undefined }; names: ThreadAuthorNames };
  /** The list is filtered by owner on the server: the viewer's dialogs (`'my'`, the default) or everyone's. */
  dialogScopes?: boolean;
  /** The signed-in viewer's id: opening a dialog someone else owns moves the list to everyone's, which can list it. */
  currentUserId?: string;
  /** What the assistant says first in a dialog this chat creates to send into (its greeting). */
  newDialogGreeting?: string;
  /** What a chunk tells the host beside the thread, and the direct-message rules of a chat a person can write into. */
  observers?: ChatChunkObservers;
  directMessages?: ChatDirectMessageRules;
  /** A raw live chunk before it is decoded (a host's own title for a tool row). */
  transformChunk?: (raw: unknown) => unknown;
  /** Sending over a pending approval rejects it and over a pending escalation offer cancels it, as the backend does. */
  sendSupersedesPending?: boolean;
  /** What a failed send leaves in the thread: a sentence, or null for nothing (a dropped connection). Default its message. */
  sendFailureText?: (error: unknown) => string | null;
  /**
   * The server refused the message before storing it (`isOpenFrameSendRefusal`): the send leaves nothing in the thread,
   * its bubble and placeholder taken back, and the host says why beside the composer. Any other failure, one the message
   * may have outlived, keeps its row with `sendFailureText`. Default none.
   */
  sendRefused?: (error: unknown) => boolean;
  /** A card's answer failed and its optimistic flip was put back. */
  onActionError?: (action: ChatEngineAction, error: unknown) => void;
  /** Log what each chunk became. Read on every chunk. */
  debug?: () => boolean;
  /** Where the open dialog is remembered across reloads (the hub keeps it locally). Read once, when the engine mounts. */
  rememberDialog?: ChatRememberedDialog;
  /** "Copy Chat Link" in the header and on every row: the host owns the address and the clipboard. */
  copyDialogLink?: (dialog: DialogItem) => void;
  /** A list that settled empty and unsearched lands on the composer: a public panel's first-time visitor asks at once. */
  emptyListSkipsToCompose?: boolean;
  /** The slash-command catalog: a card's "Display" runs the command of its table that declares the `display` action. */
  slashCommands?: readonly SlashCommandSummary[];
  /** The table of a document type, for Display and, over a stream, Discuss. Default the lib's map. */
  tableIdForDocumentType?: (documentType: string) => string | null;
  /** A row author's face as a full address: history rows carry the stored, relative one. */
  avatarUrlOf?: (stored: string) => string | null | undefined;
  /** The list's first page, the open dialog's record and a locked composer, asked about again on a timer. */
  refresh?: ChatEngineRefresh;
}

/**
 * What the engine asks again, and how often: titles a server generates, row statuses and dialogs started elsewhere
 * arrive with no event, and a turn's end can be lost (a tail that died with it).
 */
export interface ChatEngineRefresh {
  /** The list's first page and the open dialog's record are read again this often. */
  intervalMs: number;
  /** Sooner while a dialog the list or the record shows waits for its generated title (`DialogItem.awaitsTitle`). */
  awaitingTitleMs?: number;
  /**
   * Sooner while the host expects the list to change with no event to say so (`expecting`): a row it draws as being
   * answered, whose end only the next read shows.
   */
  expectingMs?: number;
  /** The host's own state, passed as it changes. Without `expectingMs` it does nothing. */
  expecting?: boolean;
  /**
   * While the composer is locked, the open dialog's record is read this often, and one that says no answer is being
   * written (`streamState: 'IDLE'`), read after the lock and after the last chunk, releases it.
   */
  busyMs?: number;
  /** Whether a read may run now (a session that is signed out or hidden asks nothing). Default always. */
  allowed?: () => boolean;
}

/** A card's answer the engine sends. */
export type ChatEngineAction = 'approve' | 'reject' | 'approveEscalation' | 'rejectEscalation';

export interface UseChatEngineOptions {
  /** When false the engine goes idle (no tail, no back-fill, no list); its thread is kept. Default true. */
  active?: boolean;
}

/**
 * How often the list is read again: the shortest of the sooner intervals whose reason holds now (a title awaited, the
 * host expecting a change), else the usual one. A reason with no interval set, or one that does not hold, is passed as
 * `undefined`.
 */
export function soonestRefreshMs(
  intervalMs: number | undefined,
  sooner: ReadonlyArray<number | undefined>,
): number | undefined {
  const due = sooner.filter((ms): ms is number => typeof ms === 'number' && ms > 0);
  return due.length > 0 ? Math.min(...due) : intervalMs;
}

/** The key of the "no dialog selected" thread. */
const DRAFT_DIALOG_KEY = '__draft__';

/** A stream transport has no tail. */
const NO_TAIL_PORT: { useLiveTail: UseChatLiveTail } = { useLiveTail: () => undefined };

/** A chat with no slash-command catalog has nothing to display a row with. */
const NO_COMMANDS: readonly SlashCommandSummary[] = [];

/** A one-thread chat selects nothing. */
const NO_SELECTION = (_id: string | null): void => undefined;

function supportsDisplay(command: SlashCommandSummary): boolean {
  return command.actions.some(action => action.id === DISPLAY_ACTION_ID);
}

/**
 * The chat message that displays `reference`, or null when the catalog has no command for it: the command of the row's
 * own table (`sourceRepo`, when a row knows it), else of its document type's, that declares the `display` action.
 */
export function displayCommandFor(
  reference: ChatRef,
  commands: readonly SlashCommandSummary[],
  tableIdForDocumentType: (documentType: string) => string | null = defaultTableIdForDocumentType,
): string | null {
  const tableIds = [reference.sourceRepo, tableIdForDocumentType(reference.type)];
  const command = tableIds
    .filter((tableId): tableId is string => Boolean(tableId))
    .map(tableId => commands.find(candidate => candidate.primarySourceId === tableId && supportsDisplay(candidate)))
    .find((candidate): candidate is SlashCommandSummary => Boolean(candidate));
  if (!command) return null;
  // The slug is what the backend resolves fastest; the title the fallback and the id the last resort.
  const slug = typeof reference.metadata?.slug === 'string' ? reference.metadata.slug : '';
  const value = slug || sanitizeTitleForChat(reference.title) || reference.id;
  return writeCommandArgument('display', command.id, value);
}

/** A context budget, or null when there is none to show (absent, 0 for "not reported"). */
function budgetOrNull(size: number | null | undefined): number | null {
  return typeof size === 'number' && size > 0 ? size : null;
}

/** The newest answer that has reported usage: the live turn's, or until it reports, the one before it. */
function latestUsageOf(messages: readonly ChatMessage[]): NonNullable<ChatMessageMetadata['usage']> | null {
  for (let i = messages.length - 1; i >= 0; i--) {
    const usage = messages[i].metadata?.usage;
    if (messages[i].role === 'assistant' && usage) return usage;
  }
  return null;
}

function isWireRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

/** The `breakdown` on a turn's usage is an opaque wire blob; these readers hand back what `UnifiedUsageBreakdown` holds. */
function readTokenPair(value: unknown): { input: number; output: number } | undefined {
  if (!isWireRecord(value) || typeof value.input !== 'number') return undefined;
  // A pair that omitted `output` must not put `undefined` into a `number` field and NaN any downstream sum.
  return { input: value.input, output: typeof value.output === 'number' ? value.output : 0 };
}

function readRoutedAnswer(value: unknown): { model: string; complexity: string; thinkingBudget: number } | undefined {
  if (!isWireRecord(value) || typeof value.model !== 'string') return undefined;
  return {
    model: value.model,
    complexity: typeof value.complexity === 'string' ? value.complexity : '',
    thinkingBudget: typeof value.thinkingBudget === 'number' ? value.thinkingBudget : 0,
  };
}

function usageBreakdownOf(raw: unknown): UnifiedUsageBreakdown | null {
  if (!isWireRecord(raw)) return null;
  return {
    haikuRewriter: readTokenPair(raw.haikuRewriter),
    haikuClassifier: readTokenPair(raw.haikuClassifier),
    haikuSummarizer: readTokenPair(raw.haikuSummarizer),
    routedAnswer: readRoutedAnswer(raw.routedAnswer),
  };
}

/** A row's author face as a full address. One object per row, so the message memo holds. */
const avatarResolved = new WeakMap<ChatMessage, { of: unknown; message: ChatMessage }>();
function withAvatarUrl(message: ChatMessage, avatarUrlOf: (stored: string) => string | null | undefined): ChatMessage {
  const cached = avatarResolved.get(message);
  if (cached && cached.of === avatarUrlOf) return cached.message;
  const author = message.metadata?.author;
  const avatar = author?.avatar ? avatarUrlOf(author.avatar) : undefined;
  const resolved =
    !author?.avatar || !avatar || avatar === author.avatar
      ? message
      : { ...message, metadata: { ...message.metadata, author: { ...author, avatar } } };
  avatarResolved.set(message, { of: avatarUrlOf, message: resolved });
  return resolved;
}

/** How long a send waits for the tail to subscribe to its dialog (`awaitsSubscription`). */
const SUBSCRIPTION_WAIT_MS = 30_000;

/** How long an intent dialog this chat just created waits before its history is read again, when the first read said
 *  the server does not have it yet. */
const FRESH_DIALOG_REREAD_MS = 1_000;

/** How long a send made while its dialog's first history page is still being read waits for it (`awaitFirstPage`). */
const FIRST_PAGE_WAIT_MS = SUBSCRIPTION_WAIT_MS;

/**
 * How long a replaying tail's catch-up after a gap may hold the backlog window open (`onCatchUpStart`): it closes when
 * the tail says it has delivered what it held (`onResync`), and at the latest after this, so a catch-up that never
 * reports cannot keep the echo purge off.
 */
const CATCH_UP_WINDOW_MS = 10_000;

/** A send that could not go out because the dialog never became readable or subscribed. */
const CONNECT_FAILURE = 'The chat could not connect. Please try again.';

/** How a held send's wait for its dialog's first history page ended. */
type FirstPageOutcome = 'ready' | 'unread' | 'stopped';

/** How a send's wait for the tail to subscribe to its dialog ended. */
type SubscriptionOutcome = 'subscribed' | 'unsubscribed' | 'stopped';

/** What a dialog the list has not named yet is called. */
const NEW_DIALOG_TITLE = 'New Chat';

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

/** The open dialog's record, as read for one dialog: absent while it is read, null when it did not resolve. */
interface DialogRecordEntry {
  dialogId: string;
  record: ChatDialogRecord | null;
  error: string | null;
}

const DEFAULT_DISPLAY_APPROVAL_TYPES: readonly string[] = ['CLIENT'];

/** The highest persisted stream sequence a hydrated thread holds, or null for none. */
function maxStreamSeq(messages: readonly ChatMessage[]): number | null {
  let max: number | null = null;
  for (const message of messages) {
    // A ticket's files are published after the reply's MESSAGE_START but stored before the reply: resuming after their
    // seq would skip that start while the reply is still being written. The replay brings them again, and the reducer
    // knows the row.
    if (message.metadata?.openframeTicketFiles) continue;
    const seq = message.metadata?.streamSeq;
    if (typeof seq === 'number' && (max === null || seq > max)) max = seq;
  }
  return max;
}

/** The model the newest answer of a thread ran on, as its history row named it. */
function newestModelOf(messages: readonly ChatMessage[]): { provider: string; model: string } | null {
  for (let i = messages.length - 1; i >= 0; i--) {
    const { role, metadata } = messages[i];
    if (role === 'assistant' && metadata?.provider && metadata.model) {
      return { provider: metadata.provider, model: metadata.model };
    }
  }
  return null;
}

export function useChatEngine(config: UseChatEngineConfig, options: UseChatEngineOptions = {}): UnifiedChatState {
  const { active = true } = options;
  const {
    transport,
    history = {},
    dialogId: controlledDialogId,
    displayApprovalTypes = DEFAULT_DISPLAY_APPROVAL_TYPES,
    assistantName = 'Mingo',
    assistantType = 'mingo',
    chatTypeFilter,
    dialogsPageSize = CHAT_HISTORY_PAGE_SIZE,
    messagesPageSize = 50,
    modelProvider = null,
    modelLabel = null,
    assistantAvatar,
    authors,
    dialogScopes = false,
    currentUserId,
    newDialogGreeting,
    observers,
    directMessages,
    transformChunk,
    sendSupersedesPending = false,
    sendFailureText = errorText,
    sendRefused,
    onActionError,
    debug,
    rememberDialog,
    copyDialogLink,
    emptyListSkipsToCompose = false,
    slashCommands = NO_COMMANDS,
    tableIdForDocumentType = defaultTableIdForDocumentType,
    avatarUrlOf,
    refresh,
    side,
    directMode,
    emailOfSend,
    historyModelLabel,
  } = config;
  const { fetchDialogs, fetchDialogMessages, fetchArchivedDialogs } = history;
  // The kind is fixed for the engine's life: a live tail is a hook, called on every render or never.
  const stream = transport.kind === 'stream' ? transport : null;
  const liveTail = transport.kind === 'stream' ? null : transport;

  // The transport and the history as a host passes them, often a new object each render: every command reads them
  // here, so the state's commands keep their identity (the message memo compares `actions` by reference).
  const portsRef = useRef({
    transport,
    history,
    sendFailureText,
    sendRefused,
    onActionError,
    transformChunk,
    rememberDialog,
    emailOfSend,
  });
  useEffect(() => {
    portsRef.current = {
      transport,
      history,
      sendFailureText,
      sendRefused,
      onActionError,
      transformChunk,
      rememberDialog,
      emailOfSend,
    };
  });

  // ─── Active dialog ────────────────────────────────────────────────────────
  // Capability, not value: with `fetchDialogs` the engine owns the selection, and a `dialogId` passed beside it is
  // ignored. Without it a host that passes `dialogId` owns it, `null` included ("none, idle tail"); one that does not
  // leaves it to the engine.
  const isManagedMode = fetchDialogs !== undefined;
  const isControlled = !isManagedMode && controlledDialogId !== undefined;
  const [internalDialogId, setInternalDialogId] = useState<string | null>(() => rememberDialog?.load() ?? null);
  const dialogId = isControlled ? (controlledDialogId ?? null) : internalDialogId;
  // A stream chat with no list is one thread: the dialog its server minted is the engine's own business, never shown.
  const showsDialogs = !stream || isManagedMode;

  // The remembered dialog follows the selection.
  useEffect(() => {
    if (!isControlled) portsRef.current.rememberDialog?.save(internalDialogId);
  }, [isControlled, internalDialogId]);

  // The committed dialog, for async continuations: one whose dialog is no longer active must not touch the new one.
  const currentDialogIdRef = useRef<string | null>(dialogId);
  useEffect(() => {
    currentDialogIdRef.current = dialogId;
  });

  const replayCompletedForDialogRef = useRef<string | null>(null);
  useEffect(() => {
    replayCompletedForDialogRef.current = null;
  }, [dialogId]);

  // A dialog a stream's server minted mid-turn: its thread stays under the key the turn writes into (the draft's), until
  // the dialog is left.
  const [mintedAlias, setMintedAlias] = useState<{ dialogId: string; key: string } | null>(null);
  // A minted alias is a key already (the turn's), side included.
  const keyOfDialog = useCallback(
    (id: string | null): string => {
      if (id && mintedAlias?.dialogId === id) return mintedAlias.key;
      const base = id ?? DRAFT_DIALOG_KEY;
      return side === undefined ? base : chatDialogSideKey(base, side);
    },
    [mintedAlias, side],
  );

  // ─── The thread ───────────────────────────────────────────────────────────
  // Approval statuses are id-keyed and GLOBAL across dialogs (a resolved approval must not come back actionable after a
  // switch), so the engine keeps an instance-lifetime map that tops up every (re)entered dialog.
  const [globalApprovalStatuses] = useState<Record<string, ChatApprovalStatus>>(() => ({}));
  const [ownStore] = useState(() =>
    side === undefined
      ? createChatThreadStore<string>({ options: () => ({ approvalStatuses: globalApprovalStatuses }) })
      : createChatDialogSidesStore({ sides: [side], options: () => ({ approvalStatuses: globalApprovalStatuses }) }),
  );
  const store = config.store ?? ownStore;
  // A side is kept under (dialog, side): a store that reads its keys as dialog ids would keep every side as a dialog.
  if (side !== undefined && store.identityOf(chatDialogSideKey(DRAFT_DIALOG_KEY, side)).side !== side) {
    throw new Error('[useChatEngine] a `side` needs a store of dialogs with sides (`createChatDialogSidesStore`).');
  }
  const dialogKey = keyOfDialog(dialogId);
  const dialogKeyRef = useRef(dialogKey);
  useEffect(() => {
    dialogKeyRef.current = dialogKey;
  });
  const keyOfDialogRef = useRef(keyOfDialog);
  useEffect(() => {
    keyOfDialogRef.current = keyOfDialog;
  });
  const { state } = useChatThread(store, dialogKey);

  /** The turn the open thread is in ends here: its message closed, the composer free. */
  const closeTurn = useCallback(
    (key: string) => {
      store.mutate(key, r => {
        r.apply({ chunks: [{ type: 'finish' }] });
        r.setPhase('idle');
      });
    },
    [store],
  );

  // The viewer's own direct message came back and no answer follows it: the turn the send opened is closed, so what
  // comes next is not written into its placeholder, and the lock it took is lowered.
  const chunkObservers = useMemo<ChatChunkObservers>(
    () => ({
      ...observers,
      onOwnDirectEcho: seq => {
        closeTurn(dialogKeyRef.current);
        observers?.onOwnDirectEcho?.(seq);
      },
    }),
    [observers, closeTurn],
  );

  useEffect(() => {
    Object.assign(globalApprovalStatuses, state.approvalStatuses);
  }, [globalApprovalStatuses, state.approvalStatuses]);

  // The direct-mode barrier the host knows of, on the open thread's reducer.
  useEffect(() => {
    if (directMode !== undefined) store.mutate(dialogKey, r => r.setDirectMode(directMode));
  }, [store, dialogKey, directMode]);

  const processChunk = useChatChunkProcessor({
    thread: store.bind(dialogKey),
    observers: chunkObservers,
    ...directMessages,
    ...(debug ? { debug } : {}),
  });

  // ─── Approvals ────────────────────────────────────────────────────────────
  // Republished from an effect: a click arrives after a commit, so the bodies close over committed values.
  const handleApproveRef = useRef<(requestId: string, options?: ChatApprovalOptions) => Promise<void>>(async () => {});
  const handleRejectRef = useRef<(requestId: string, reason?: string) => Promise<void>>(async () => {});
  const handleOfferRef = useRef<(offerId: string, approve: boolean) => Promise<void>>(async () => {});
  useEffect(() => {
    handleApproveRef.current = async (id: string, approvalOptions?: ChatApprovalOptions) => {
      const port = portsRef.current.transport;
      const approve = port.kind === 'stream' ? undefined : port.approve;
      if (!approve) return;
      // An approval hands the turn back to the agent: lock the composer now. Only the click that took the lock may
      // release it on a failure.
      const key = dialogKey;
      const requestId = approvalRequestIdOf(store.snapshotOf(key).messages, id);
      const tookLock = store.mutate(key, r => {
        const took = r.state.streamingPhase === 'idle';
        r.setApprovalStatus(requestId, 'approved');
        if (took) r.setPhase('thinking');
        return took;
      });
      try {
        // A plain approve is the one-argument call it always was.
        await (approvalOptions ? approve(requestId, approvalOptions) : approve(requestId));
      } catch (err) {
        store.mutate(key, r => {
          r.setApprovalStatus(requestId, null);
          if (tookLock && r.state.streamingPhase === 'thinking') r.setPhase('idle');
        });
        console.error('[useChatEngine] approve failed:', err);
        portsRef.current.onActionError?.('approve', err);
      }
    };
    handleRejectRef.current = async (id: string, reason?: string) => {
      const port = portsRef.current.transport;
      const reject = port.kind === 'stream' ? undefined : port.reject;
      if (!reject) return;
      // No lock: a rejection keeps the composer free for a correction.
      const key = dialogKey;
      const requestId = approvalRequestIdOf(store.snapshotOf(key).messages, id);
      store.mutate(key, r => r.setApprovalStatus(requestId, 'rejected'));
      try {
        await reject(requestId, reason);
      } catch (err) {
        store.mutate(key, r => r.setApprovalStatus(requestId, null));
        console.error('[useChatEngine] reject failed:', err);
        portsRef.current.onActionError?.('reject', err);
      }
    };
    // An offer resolves on the click, for the same reason: a failure puts it back as it was, asking again.
    handleOfferRef.current = async (offerId: string, approve: boolean) => {
      const port = portsRef.current.transport;
      if (port.kind === 'stream') return;
      const answer = approve ? port.approveEscalation : port.rejectEscalation;
      if (!answer) return;
      const key = dialogKey;
      store.mutate(key, r => r.projectApprovalResolution(offerId, approve ? 'approved' : 'rejected'));
      try {
        await answer(offerId);
      } catch (err) {
        store.mutate(key, r => {
          r.projectApprovalResolution(offerId, 'pending');
          r.setApprovalStatus(offerId, null);
        });
        console.error('[useChatEngine] escalation answer failed:', err);
        portsRef.current.onActionError?.(approve ? 'approveEscalation' : 'rejectEscalation', err);
      }
    };
  });

  // ─── The open dialog's own record ─────────────────────────────────────────
  // A dialog reached by link, notification or reload is not necessarily in the list (archived, or past the pages read):
  // its record gives the panel its title, owner and archived state, and says when the dialog does not resolve.
  const [recordEntry, setRecordEntry] = useState<DialogRecordEntry | null>(null);
  /** What a command just changed on a dialog, laid on its record (a rename, a restore) so the panel says it at once. */
  const patchRecord = useCallback((id: string, patch: Partial<DialogItem>) => {
    setRecordEntry(prev =>
      prev && prev.dialogId === id && prev.record
        ? { ...prev, record: { ...prev.record, dialog: { ...prev.record.dialog, ...patch } } }
        : prev,
    );
  }, []);

  // ─── Dialog list (managed mode) ───────────────────────────────────────────
  const { creating, dialogCreateRef, trackCreate } = useDialogCreate();
  const isCreatingDialog = creating !== null;
  // The list's server-side search and owner scope: a change of either reloads its first page.
  const [searchQuery, setSearchQuery] = useState('');
  const [dialogScope, setDialogScope] = useState<'my' | 'all'>('my');
  // The backend's commands, each laying what it changed on the open dialog's record once it succeeded.
  const backendRename = history.renameDialog;
  const renameOnBackend = useMemo(
    () =>
      backendRename &&
      (async (id: string, title: string) => {
        await backendRename(id, title);
        patchRecord(id, { title });
      }),
    [backendRename, patchRecord],
  );
  const backendArchive = history.archiveDialog;
  const archiveOnBackend = useMemo(
    () =>
      backendArchive &&
      (async (id: string) => {
        await backendArchive(id);
        patchRecord(id, { archived: true });
      }),
    [backendArchive, patchRecord],
  );
  // Leaving a dialog is the engine's, through the selection: a stream's open request goes with it.
  const leaveDialogRef = useRef<(id: string) => void>(() => undefined);
  const {
    dialogs,
    isDialogsLoading,
    dialogsError,
    hasMoreDialogs,
    reloadDialogs,
    loadMoreDialogs,
    renameDialog,
    archiveDialog,
    deleteDialog,
    upsertDialogTop,
    bumpDialogToTop,
    patchDialog,
    applyFreshFirstPage,
  } = useManagedDialogList({
    autoLoad: active,
    fetchDialogs,
    renameDialog: renameOnBackend,
    archiveDialog: archiveOnBackend,
    deleteDialog: history.deleteDialog,
    pageSize: dialogsPageSize,
    search: searchQuery || undefined,
    ...(dialogScopes ? { scope: dialogScope } : {}),
    logTag: '[useChatEngine]',
    onDialogRemoved: (id, reason) => {
      if (reason === 'deleted') store.drop(keyOfDialogRef.current(id));
      if (isManagedMode) leaveDialogRef.current(id);
    },
  });
  const backendUnarchive = history.unarchiveDialog;
  // A restored dialog is back in the list, and its record no longer says archived.
  const unarchiveDialog = useMemo(
    () =>
      backendUnarchive &&
      (async (id: string) => {
        await backendUnarchive(id);
        patchRecord(id, { archived: false });
        reloadDialogs();
      }),
    [backendUnarchive, patchRecord, reloadDialogs],
  );

  // ─── History ──────────────────────────────────────────────────────────────
  // Every page fact is TAGGED with its dialog, so a switch resets them by no longer matching: nothing is written from
  // the switch's effect, and a page of the dialog left can never be read as the new one's.
  const [cursorEntry, setCursorEntry] = useState<{ dialogId: string; cursor: string | null } | null>(null);
  // The same entry, for a first page read again to tell whether the cursor past the thread's older pages is this dialog's.
  const cursorEntryRef = useRef<{ dialogId: string; cursor: string | null } | null>(null);
  const messagesNextCursor = cursorEntry && cursorEntry.dialogId === dialogId ? cursorEntry.cursor : null;
  /** The dialog whose first page has been read (or failed): until then its history is loading. */
  const [loadedFor, setLoadedFor] = useState<string | null>(null);
  /** The dialog whose first page failed: its history says so (`dialogError`) and the tail opens from the stream's start. */
  const [historyFailedFor, setHistoryFailedFor] = useState<string | null>(null);
  /** The dialog an older page failed for: paging stops asking until a page answers again (its sentinel would ask on
   *  every scroll to the end). */
  const [olderFailedFor, setOlderFailedFor] = useState<string | null>(null);
  /** Older pages in flight. */
  const [pagesLoading, setPagesLoading] = useState(0);
  const isMessagesLoading =
    (active && !!dialogId && fetchDialogMessages !== undefined && loadedFor !== dialogId) || pagesLoading > 0;
  /** The highest sequence the history held, per dialog: where a replaying tail starts. */
  const [historySeq, setHistorySeq] = useState<{ dialogId: string; seq: number | null } | null>(null);
  // The same, for a send deciding whether the tail could miss it (`awaitPublishable`): it reads it after an await.
  const historySeqRef = useRef<{ dialogId: string; seq: number | null } | null>(null);
  const recordHistorySeq = useCallback((next: { dialogId: string; seq: number | null }) => {
    historySeqRef.current = next;
    setHistorySeq(next);
  }, []);
  // With no history to read, a replaying tail starts at the stream's start.
  const fromSeq = !fetchDialogMessages
    ? null
    : historySeq && historySeq.dialogId === dialogId
      ? historySeq.seq
      : undefined;

  const { fetchDialog } = history;
  const openRecord = recordEntry && recordEntry.dialogId === dialogId ? recordEntry : null;
  // The dialog whose agent is known to be working on a turn of its own: its record says an answer is being written, its
  // history ends with an unfinished turn, or the tail started a turn and has not ended it. Stop stops it on the server
  // even while it cancels unsent sends.
  const serverTurnForRef = useRef<string | null>(null);
  // When the tail last delivered: a record that says the backend is idle is believed only if nothing came after it was asked.
  const lastEventAtRef = useRef(0);
  /** How many times the open record was asked for again (the refresh timer): each one reads it once more. */
  const [recordReads, setRecordReads] = useState(0);
  // The host's model changed (its settings): the open dialog's budget is the new model's, which only its record says
  // until the next reply streams. Read it again, and let that read replace the usage the stream left.
  const [usageModel, setUsageModel] = useState(modelLabel);
  /** The read whose usage replaces the stream's: the one the model change asked for, of the dialog open then. A later
   *  read (the timer) or another dialog's read is not it, so it never overwrites what streamed since. */
  const [usageReread, setUsageReread] = useState<{ dialogId: string; read: number } | null>(null);
  if (usageModel !== modelLabel) {
    setUsageModel(modelLabel);
    if (usageModel != null && dialogId) {
      setUsageReread({ dialogId, read: recordReads + 1 });
      setRecordReads(recordReads + 1);
    }
  }
  useEffect(() => {
    if (!active || !dialogId || !fetchDialog) return undefined;
    let current = true;
    const key = keyOfDialogRef.current(dialogId);
    const replacesUsage = usageReread?.dialogId === dialogId && usageReread.read === recordReads;
    const askedAt = Date.now();
    fetchDialog(dialogId)
      .then(record => {
        if (!current) return;
        setRecordEntry({ dialogId, record, error: record ? null : 'This conversation could not be found.' });
        // Whether an answer is being written, believed only when the tail delivered nothing after the record was asked:
        // a turn's start and end on the tail are newer than a record read before them.
        if (record?.streamState && currentDialogIdRef.current === dialogId && lastEventAtRef.current < askedAt) {
          if (record.streamState === 'STREAMING') serverTurnForRef.current = dialogId;
          else if (serverTurnForRef.current === dialogId) serverTurnForRef.current = null;
        }
        // A title the list does not have yet (generated since the list was read).
        if (record) patchDialog(dialogId, { title: record.dialog.title });
        // The dialog's usage until the stream says more.
        // After a model change the record's answer wins, none included: the old model's budget is no longer this
        // dialog's.
        if (record && replacesUsage) {
          store.mutate(key, r => r.setDialogTokenUsage(record.tokenUsage ?? null));
        } else if (record?.tokenUsage && !store.snapshotOf(key).state.dialogTokenUsage) {
          store.mutate(key, r => r.setDialogTokenUsage(record.tokenUsage ?? null));
        }
      })
      .catch((err: unknown) => {
        if (!current) return;
        console.error('[useChatEngine] fetchDialog failed:', err);
        // A read again that failed keeps what the first one said.
        setRecordEntry(prev =>
          prev && prev.dialogId === dialogId && prev.record ? prev : { dialogId, record: null, error: errorText(err) },
        );
      });
    return () => {
      current = false;
    };
  }, [active, dialogId, fetchDialog, store, patchDialog, recordReads, usageReread]);

  // The list's scope follows the open dialog once: someone else's dialog is on no tab but everyone's. Reconciled during
  // render, so the tab that cannot list it never shows for a frame; never back, which would fight a person's own pick.
  const [scopeReconciledFor, setScopeReconciledFor] = useState<string | null>(null);
  const openOwnerId = openRecord?.record?.dialog.owner?.id ?? undefined;
  if (dialogScopes && dialogId && openRecord?.record && scopeReconciledFor !== dialogId) {
    setScopeReconciledFor(dialogId);
    if (openOwnerId && currentUserId && openOwnerId !== currentUserId) setDialogScope('all');
  }

  const dialogError =
    openRecord?.error ?? (dialogId && historyFailedFor === dialogId ? 'This conversation could not be loaded.' : null);

  // ─── Connection ───────────────────────────────────────────────────────────
  const [connectedForDialog, setConnectedForDialog] = useState<string | null>(null);
  const hasConnectedOnceRef = useRef(false);

  // The back-fill of a tail that does not replay: chunks emitted while the engine was inactive or before the tail came up.
  const backfills = liveTail !== null && !liveTail.replays;
  /** A tail that replays from the history's last seq itself (JetStream). */
  const tailReplays = liveTail !== null && liveTail.replays === true;
  const {
    processChunk: catchupProcessChunk,
    catchUpChunks,
    startInitialBuffering,
    resetChunkTracking,
    resetAndCatchUp,
    isBufferingActive,
  } = useChunkCatchup({
    dialogId: active && backfills ? dialogId : null,
    onChunkReceived: (chunk: ChunkData) => processChunk(chunk),
    fetchChunks: liveTail?.fetchChunks,
  });

  // Monotonic guards: a slow page for a dialog the user has left must not land on the one they switched to. Every read
  // supersedes an older page still in flight; a first page is superseded only by a later first page (or the switch), so an
  // older page read meanwhile cannot cancel a reload: the reload keeps what that page adds (`refetchedFirstPageThread`).
  const historyLoadSeqRef = useRef(0);
  const firstPageSeqRef = useRef(0);
  // The thread's rows when the first page that lands next started to be read: what the live tail drew after that, the
  // page may lack (`rowsDrawnDuringRead`).
  const idsAtFirstPageReadRef = useRef<ReadonlySet<string>>(new Set());

  // Intent dialogs this chat created whose first history page has not landed yet. The server may not serve a dialog it
  // created a moment ago: a `missing` first page is read once more, and such a dialog is never left for being missing.
  const freshIntentDialogsRef = useRef(new Set<string>());

  // A send into a dialog whose first history page has not landed shows at once but publishes only after it: the page
  // then cannot hold the send (it was read before the send left), so it goes before it instead of replacing it. The
  // dialog whose first page has landed (or that has none to read), the dialogs holding such sends, and the sends' waits.
  const firstPageForRef = useRef<string | null>(null);
  const heldSendsRef = useRef(new Set<string>());
  const firstPageWaitersRef = useRef(new Map<string, Array<(outcome: FirstPageOutcome) => void>>());
  const settleFirstPageWaiters = useCallback((id: string, outcome: FirstPageOutcome) => {
    const waiters = firstPageWaitersRef.current.get(id);
    if (!waiters) return;
    firstPageWaitersRef.current.delete(id);
    for (const settle of waiters) settle(outcome);
  }, []);

  // Sends of each dialog still waiting to be published (`awaitPublishable`): a later send queues behind them, and Stop
  // cancels them (`cancelUnsentSends`).
  const unsentSendsRef = useRef(new Map<string, number>());
  const holdUnsent = useCallback((id: string) => {
    unsentSendsRef.current.set(id, (unsentSendsRef.current.get(id) ?? 0) + 1);
    let released = false;
    return () => {
      if (released) return;
      released = true;
      const left = (unsentSendsRef.current.get(id) ?? 1) - 1;
      if (left > 0) unsentSendsRef.current.set(id, left);
      else unsentSendsRef.current.delete(id);
    };
  }, []);

  /** One page, or `null` when a later load superseded it, or `'failed'`. Writes nothing: `applyHistoryPage` does. */
  const readHistoryPage = useCallback(
    async (id: string, cursor?: string): Promise<FetchDialogMessagesResult | 'failed' | null> => {
      if (!fetchDialogMessages) return null;
      historyLoadSeqRef.current += 1;
      const guard = cursor === undefined ? firstPageSeqRef : historyLoadSeqRef;
      if (cursor === undefined) {
        firstPageSeqRef.current += 1;
        idsAtFirstPageReadRef.current = new Set(store.snapshotOf(keyOfDialogRef.current(id)).messages.map(m => m.id));
      }
      const seq = guard.current;
      try {
        const result = await fetchDialogMessages({ dialogId: id, cursor, limit: messagesPageSize });
        return seq === guard.current ? result : null;
      } catch (err) {
        console.error('[useChatEngine] fetchDialogMessages failed:', err);
        return seq === guard.current ? 'failed' : null;
      }
    },
    [fetchDialogMessages, messagesPageSize, store],
  );

  // A dialog the backend says the caller cannot read, opened with nothing sent into it: it is left (`leaveDialogRef`).
  const isStream = stream !== null;
  const applyHistoryPage = useCallback(
    (id: string, cursor: string | undefined, page: FetchDialogMessagesResult | 'failed' | null): void => {
      if (page === null) return;
      // An older page read from a cursor a first page has since replaced (a reload that replaced the thread) reaches
      // rows above ones the thread no longer shows: prepended, it would leave a hole with its own cursor past it.
      if (cursor !== undefined && cursorEntryRef.current?.cursor !== cursor) return;
      const key = keyOfDialogRef.current(id);
      if (cursor === undefined) setLoadedFor(id);
      if (page === 'failed') {
        if (cursor === undefined) {
          recordHistorySeq({ dialogId: id, seq: null });
          setHistoryFailedFor(id);
        } else {
          setOlderFailedFor(id);
        }
        return;
      }
      if (cursor === undefined) setHistoryFailedFor(prev => (prev === id ? null : prev));
      setOlderFailedFor(prev => (prev === id ? null : prev));
      if (cursor === undefined && page.missing) {
        // Deleted, or no longer the caller's (claimed by an account this browser is signed out of): kept open, every
        // later send would go into a dialog the server refuses to record. Unless the viewer has already written in it.
        if (
          store.snapshotOf(key).messages.length === 0 &&
          currentDialogIdRef.current === id &&
          !freshIntentDialogsRef.current.has(id)
        ) {
          leaveDialogRef.current(id);
        }
        return;
      }
      const processed =
        page.thread ??
        processHistoricalMessages(page.messages ?? [], {
          assistantName,
          ...(assistantAvatar !== undefined ? { assistantAvatar } : {}),
          assistantType,
          chatTypeFilter,
          approvalStatuses: store.snapshotOf(key).state.approvalStatuses,
        }).messages;
      let keepsCursor = false;
      if (cursor === undefined) {
        const historyMaxSeq = maxStreamSeq(processed);
        const tailReplaysFlag = !(
          tailReplays &&
          (historyMaxSeq === null || replayCompletedForDialogRef.current === id)
        );
        const replayingBacklogFlag =
          tailReplays && historyMaxSeq !== null && replayCompletedForDialogRef.current !== id;
        const incompleteTail = extractIncompleteTailState(processed);
        // Only ever noted here: the record may know of an answer this page cannot show, and the turn's end comes on the tail.
        if (incompleteTail?.agentBusy) serverTurnForRef.current = id;
        if (isStream && store.snapshotOf(key).messages.length > 0) {
          // A send that went out before the history landed: nothing typed is lost, the history goes before it.
          store.mutate(key, r => r.prependMessages(processed));
        } else if (heldSendsRef.current.has(id) && store.snapshotOf(key).messages.length > 0) {
          // Sends typed while this page was read: their publish is held until now (`awaitFirstPage`), so the page cannot
          // hold them. It goes before them, with what a hydration would say of the tail and of an unfinished last turn
          // (no adoption: the send owns the open turn).
          store.mutate(key, r => {
            r.prependMessages(processed);
            r.setTailReplaysHistory(tailReplaysFlag);
            r.setReplayingBacklog(replayingBacklogFlag);
            if (incompleteTail) r.initializeWithState(null, incompleteTail);
          });
        } else {
          // The first page: THE hydration door. Adoption is armed only while a back-fill is still buffering, the replay
          // that would consume it. A replaying tail with no seq to resume after opens on new messages only, so it can
          // never deliver again a prompt this history holds. Read again over the thread that shows it (a reload, a
          // resync), it keeps the older pages loaded above it, and the cursor that reaches past them, and the rows the
          // live tail drew during the read below it: the tail does not deliver them again.
          const rereads = cursorEntryRef.current?.dialogId === id;
          const thread = store.snapshotOf(key).messages;
          const kept = rereads ? refetchedFirstPageThread(thread, processed) : null;
          const drawnDuringRead = rereads
            ? rowsDrawnDuringRead(thread, idsAtFirstPageReadRef.current, processed, historyMaxSeq)
            : [];
          keepsCursor = kept !== null;
          store.hydrate(key, [...(kept ?? processed), ...drawnDuringRead], {
            expectingReplay: backfills && isBufferingActive(),
            tailReplaysHistory: tailReplaysFlag,
            // The tail resumes after this seq and first delivers what it held then: turns older than any send from here.
            replayingBacklog: replayingBacklogFlag,
          });
        }
        recordHistorySeq({ dialogId: id, seq: historyMaxSeq });
      } else {
        store.mutate(key, r => r.prependMessages(processed));
      }
      if (page.tokenUsage !== undefined) store.mutate(key, r => r.setDialogTokenUsage(page.tokenUsage ?? null));
      if (!keepsCursor) {
        cursorEntryRef.current = { dialogId: id, cursor: page.nextCursor };
        setCursorEntry(cursorEntryRef.current);
      }
    },
    [
      store,
      assistantName,
      assistantAvatar,
      assistantType,
      chatTypeFilter,
      isBufferingActive,
      backfills,
      tailReplays,
      isStream,
      recordHistorySeq,
    ],
  );

  const loadDialogHistory = useCallback(
    async (id: string, cursor?: string): Promise<void> => {
      const fresh = cursor === undefined && freshIntentDialogsRef.current.has(id);
      let page = await readHistoryPage(id, cursor);
      if (fresh && page !== null && page !== 'failed' && page.missing) {
        await new Promise(resolve => setTimeout(resolve, FRESH_DIALOG_REREAD_MS));
        if (currentDialogIdRef.current !== id) {
          freshIntentDialogsRef.current.delete(id);
          settleFirstPageWaiters(id, 'unread');
          return;
        }
        page = await readHistoryPage(id, cursor);
      }
      applyHistoryPage(id, cursor, page);
      if (fresh && page !== null) freshIntentDialogsRef.current.delete(id);
      // The FINAL first page (after a fresh intent dialog's re-read) releases the sends held for it: a read that failed
      // leaves nothing to replace them, a missing dialog cannot take them.
      if (cursor === undefined && page !== null) {
        heldSendsRef.current.delete(id);
        if (page === 'failed' || !page.missing) {
          firstPageForRef.current = id;
          settleFirstPageWaiters(id, 'ready');
        } else {
          settleFirstPageWaiters(id, 'unread');
        }
      }
    },
    [readHistoryPage, applyHistoryPage, settleFirstPageWaiters],
  );

  // Dialogs this chat just created: their thread already holds the send that created them, and they have no history to
  // read, so (re)entering one keeps its thread and its tail starts at the stream's start.
  const createdDialogsRef = useRef(new Set<string>());

  // Reset when the active dialog changes, and read its history once the engine is active: a dialog restored while the
  // engine was idle (a mode not showing) is read when it becomes active.
  const prevDialogIdRef = useRef<string | null | undefined>(undefined);
  const requestedForRef = useRef<string | null>(null);
  useEffect(() => {
    if (prevDialogIdRef.current !== dialogId) {
      prevDialogIdRef.current = dialogId;
      requestedForRef.current = null;
      // From here a send belongs to the dialog on screen. One already waiting keeps the create it waits for.
      dialogCreateRef.current = null;
      // Invalidates an in-flight page of the previous dialog, the clear path too.
      historyLoadSeqRef.current += 1;
      firstPageSeqRef.current += 1;
      // Sends held for a dialog that is no longer open will not see its page: they fail where they were typed.
      for (const id of [...firstPageWaitersRef.current.keys()])
        if (id !== dialogId) settleFirstPageWaiters(id, 'unread');
      // A send made while this dialog was being created is in its thread before this commit, held for its first page.
      const holdsSend = heldSendsRef.current.has(dialogId ?? DRAFT_DIALOG_KEY);
      heldSendsRef.current.clear();
      if (holdsSend && dialogId) heldSendsRef.current.add(dialogId);
      if (firstPageForRef.current !== dialogId) firstPageForRef.current = null;
      if (serverTurnForRef.current !== dialogId) serverTurnForRef.current = null;
      if (dialogId && createdDialogsRef.current.delete(dialogId)) {
        firstPageForRef.current = dialogId;
        requestedForRef.current = dialogId;
        setLoadedFor(dialogId);
        recordHistorySeq({ dialogId, seq: 0 });
        return;
      }
      // A clean slate for the (re)entered dialog; the statuses survive, topped up with the global map (the reducer's
      // precedence: what the stream learned wins). Only such a send is in a created dialog's thread: it stays.
      if (!holdsSend) store.restart(dialogKey);
      store.mergeApprovalStatuses(dialogKey, globalApprovalStatuses);
    }
    if (!active || !dialogId || requestedForRef.current === dialogId) return;
    requestedForRef.current = dialogId;
    void loadDialogHistory(dialogId);
  }, [
    active,
    dialogCreateRef,
    dialogId,
    dialogKey,
    store,
    globalApprovalStatuses,
    loadDialogHistory,
    settleFirstPageWaiters,
    recordHistorySeq,
  ]);
  useEffect(
    () => () => {
      for (const id of [...firstPageWaitersRef.current.keys()]) settleFirstPageWaiters(id, 'unread');
    },
    [settleFirstPageWaiters],
  );

  /** The open dialog's history read again (a reopened ticket): its first page through the hydration door, below the older
   *  pages the thread loaded. */
  const reloadHistory = useCallback(() => {
    const id = currentDialogIdRef.current;
    if (id) void loadDialogHistory(id);
  }, [loadDialogHistory]);

  // The initial back-fill of a fresh dialog, beside the history: it buffers the raw chunks the tail may have missed.
  useEffect(() => {
    if (!active || !dialogId || !backfills) return;
    // A dead tail replays its APPROVAL_RESULT / EXECUTING_TOOL chunks on every open, and its releasing MESSAGE_END
    // never replays: the agent-busy lock is suppressed for the replay window (a counter: windows can overlap).
    const key = keyOfDialogRef.current(dialogId);
    store.mutate(key, r => r.adjustAgentBusySuppression(1));
    resetChunkTracking();
    startInitialBuffering();
    catchUpChunks()
      .catch((err: unknown) => {
        console.error('[useChatEngine] initial catchup failed:', err);
      })
      .finally(() => {
        store.mutate(key, r => {
          r.adjustAgentBusySuppression(-1);
          // A replay that produced no MESSAGE_START must not leave adoption armed for the next genuine turn.
          r.armAdoptTrailingAssistant(false);
        });
      });
  }, [active, dialogId, store, backfills, resetChunkTracking, startInitialBuffering, catchUpChunks]);

  // A reconnect of a tail that does not replay: the history first (direct messages are never in the chunk back-fill),
  // then the chunk tail over it, with live deliveries buffered for the whole of it.
  const handleConnect = () => {
    if (!backfills) return;
    if (!hasConnectedOnceRef.current) {
      hasConnectedOnceRef.current = true;
      return;
    }
    const reconnectDialogId = dialogId;
    const reconnectKey = reconnectDialogId ? keyOfDialogRef.current(reconnectDialogId) : null;
    if (reconnectKey) store.mutate(reconnectKey, r => r.adjustAgentBusySuppression(1));
    startInitialBuffering();
    void (async () => {
      try {
        if (reconnectDialogId && fetchDialogMessages) await loadDialogHistory(reconnectDialogId);
        if (reconnectDialogId !== currentDialogIdRef.current) return;
        await resetAndCatchUp();
      } catch (err) {
        console.error('[useChatEngine] reconnect catchup failed:', err);
      } finally {
        if (reconnectKey) {
          store.mutate(reconnectKey, r => {
            r.adjustAgentBusySuppression(-1);
            // The replayed START was consumed live and is skipped by the replay: clear adoption.
            r.armAdoptTrailingAssistant(false);
          });
        }
      }
    })();
  };

  // The dialog the tail is subscribed to, and the sends waiting for it (`awaitsSubscription`).
  const subscribedForRef = useRef<string | null>(null);
  const subscriptionWaitersRef = useRef(new Map<string, Array<(outcome: SubscriptionOutcome) => void>>());
  const settleSubscriptionWaiters = useCallback((id: string, outcome: SubscriptionOutcome) => {
    const waiters = subscriptionWaitersRef.current.get(id);
    if (!waiters) return;
    subscriptionWaitersRef.current.delete(id);
    for (const settle of waiters) settle(outcome);
  }, []);
  useEffect(() => {
    subscribedForRef.current = null;
    // A send waiting on a dialog that is no longer open will not be subscribed for.
    for (const id of [...subscriptionWaitersRef.current.keys()])
      if (id !== dialogId) settleSubscriptionWaiters(id, 'unsubscribed');
  }, [dialogId, settleSubscriptionWaiters]);
  useEffect(
    () => () => {
      for (const id of [...subscriptionWaitersRef.current.keys()]) settleSubscriptionWaiters(id, 'unsubscribed');
    },
    [settleSubscriptionWaiters],
  );
  /**
   * Resolves 'subscribed' once the tail is subscribed to the dialog, 'unsubscribed' when it is not within the wait or the
   * dialog left, 'stopped' when the user stopped the send first (`cancelUnsentSends`).
   */
  const awaitSubscription = useCallback(
    (id: string): Promise<SubscriptionOutcome> => {
      if (subscribedForRef.current === id) return Promise.resolve('subscribed');
      return new Promise<SubscriptionOutcome>(resolve => {
        const timer = setTimeout(() => settleSubscriptionWaiters(id, 'unsubscribed'), SUBSCRIPTION_WAIT_MS);
        const waiters = subscriptionWaitersRef.current.get(id) ?? [];
        waiters.push(outcome => {
          clearTimeout(timer);
          resolve(outcome);
        });
        subscriptionWaitersRef.current.set(id, waiters);
      });
    },
    [settleSubscriptionWaiters],
  );

  // A catch-up's backlog window (`onCatchUpStart`) and its cap.
  const catchUpTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const closeCatchUpWindow = useCallback(
    (id: string) => {
      if (catchUpTimerRef.current) clearTimeout(catchUpTimerRef.current);
      catchUpTimerRef.current = null;
      store.mutate(keyOfDialogRef.current(id), reducer => reducer.setReplayingBacklog(false));
    },
    [store],
  );
  useEffect(
    () => () => {
      if (catchUpTimerRef.current) clearTimeout(catchUpTimerRef.current);
    },
    [],
  );

  const tailPort = liveTail ?? NO_TAIL_PORT;
  tailPort.useLiveTail({
    enabled: active && dialogId != null,
    dialogId,
    fromSeq,
    onEvent: (raw, messageType) => {
      lastEventAtRef.current = Date.now();
      const payload = portsRef.current.transformChunk ? portsRef.current.transformChunk(raw) : raw;
      // Through the back-fill buffer, so its dedupe sees the live tail too; a replaying tail goes straight in.
      if (backfills) catchupProcessChunk(payload as ChunkData, messageType);
      else processChunk(payload);
      const at = currentDialogIdRef.current ?? null;
      const type = (payload as { type?: unknown } | null)?.type;
      if (at && type === 'MESSAGE_START') serverTurnForRef.current = at;
      else if (type === 'MESSAGE_END' && serverTurnForRef.current === at) serverTurnForRef.current = null;
      setConnectedForDialog(at);
    },
    onConnect: handleConnect,
    onResync: () => {
      if (!dialogId) return;
      closeCatchUpWindow(dialogId);
      void loadDialogHistory(dialogId);
    },
    onCatchUpStart: () => {
      if (!tailReplays || !dialogId || currentDialogIdRef.current !== dialogId) return;
      // A tail back from a gap replays turns that began before a send made since: the same backlog window a first
      // subscribe opens at hydration, so their boundaries neither purge a live echo entry nor take a send's placeholder.
      store.mutate(keyOfDialog(dialogId), reducer => reducer.setReplayingBacklog(true));
      if (catchUpTimerRef.current) clearTimeout(catchUpTimerRef.current);
      catchUpTimerRef.current = setTimeout(() => closeCatchUpWindow(dialogId), CATCH_UP_WINDOW_MS);
    },
    onReplayComplete: () => {
      if (!tailReplays || !dialogId || currentDialogIdRef.current !== dialogId) return;
      replayCompletedForDialogRef.current = dialogId;
      store.mutate(keyOfDialog(dialogId), reducer => {
        reducer.setTailReplaysHistory(false);
        reducer.setReplayingBacklog(false);
      });
    },
    onSubscribed: () => {
      if (!dialogId) return;
      subscribedForRef.current = dialogId;
      settleSubscriptionWaiters(dialogId, 'subscribed');
    },
  });

  // "connecting" until the dialog's tail has produced an event; derived, so a switch reads "connecting" on its own.
  const connectionState: ChatConnectionState =
    !liveTail || !active || !dialogId ? 'connected' : connectedForDialog === dialogId ? 'connected' : 'connecting';

  // ─── A stream's turns ─────────────────────────────────────────────────────
  const streamTurns = useStreamTurns({
    transport: stream,
    store,
    currentKey: () => dialogKeyRef.current,
    currentDialogId: () => currentDialogIdRef.current,
    // The server named the dialog this turn created: it is open, its thread the one the turn is writing, and its
    // history is this turn (a read of it would put the same turn in twice once the server has stored it).
    onMinted: (newId, key, hidden) => {
      createdDialogsRef.current.add(newId);
      firstPageForRef.current = newId;
      setMintedAlias({ dialogId: newId, key });
      setInternalDialogId(newId);
      currentDialogIdRef.current = newId;
      // The list shows it at once; the end-of-turn reload swaps in the server's title (the server owns titles).
      if (isManagedMode && !hidden) upsertDialogTop({ id: newId, title: NEW_DIALOG_TITLE, timestamp: new Date() });
    },
    // The list follows the transcript: a first turn reads the list again (the row is stored by the time the stream
    // ends), a later one moves its row to the top, as the server orders it.
    onSettled: minted => {
      if (!isManagedMode) return;
      if (minted) reloadDialogs();
      else if (currentDialogIdRef.current) bumpDialogToTop(currentDialogIdRef.current);
    },
  });
  const {
    send: sendTurn,
    answer: answerTurn,
    stop: stopTurn,
    abort: abortStream,
    streamOpen,
    writingMessageId: writingMessageOfTurn,
  } = streamTurns;

  // ─── Commands ─────────────────────────────────────────────────────────────
  /** Open a dialog the engine owns the selection of. A controlled host is told nothing: its `dialogId` is the dialog. */
  const openDialog = useCallback(
    (id: string | null) => {
      if (isControlled || id === currentDialogIdRef.current) return;
      // A stream still writing belongs to the thread being left.
      abortStream();
      setMintedAlias(null);
      setInternalDialogId(id);
    },
    [isControlled, abortStream],
  );
  useEffect(() => {
    leaveDialogRef.current = id => {
      if (currentDialogIdRef.current === id) openDialog(null);
    };
  });

  /** Create a dialog and open it; the list shows it at once. Null when it could not be created. */
  const createAndOpenDialog = useCallback(
    (create: ChatNewDialogOptions & { sendOptions?: UnifiedSendMessageOptions }): Promise<string | null> => {
      const { createDialog } = portsRef.current.history;
      if (!createDialog) return Promise.resolve(null);
      // A first message of files alone is a send too, though its text is empty.
      const sends = !!create.prompt || (create.sendOptions?.openframeAttachments?.length ?? 0) > 0;
      const greets = !!create.intent && !sends;
      return trackCreate(
        { from: currentDialogIdRef.current, greets },
        () =>
          createDialog({
            ...(create.title ? { title: create.title } : {}),
            ...(create.intent ? { intent: create.intent } : {}),
            ...(create.prompt ? { firstMessage: create.prompt } : {}),
            ...(create.sendOptions ? { sendOptions: create.sendOptions } : {}),
          }),
        newId => {
          // The list shows the new conversation at once, under its name; the next refresh replaces it with the real entry.
          upsertDialogTop({ id: newId, title: create.title || NEW_DIALOG_TITLE, timestamp: new Date() });
          // An intent dialog's greeting is the server's, written as the dialog is created: it is read from history like
          // any opened dialog. A dialog this chat starts with a send skips that read, an intent one included: its thread
          // already holds the send, which entering through the history would clear before the server has it.
          if (greets) freshIntentDialogsRef.current.add(newId);
          else {
            createdDialogsRef.current.add(newId);
            // No history to read: a send into it goes out at once.
            firstPageForRef.current = newId;
          }
          openDialog(newId);
          currentDialogIdRef.current = newId;
          if (sends && newDialogGreeting) {
            store.upsertMessage(keyOfDialogRef.current(newId), {
              id: `welcome-${newId}`,
              role: 'assistant',
              metadata: { createdAt: new Date().toISOString(), author: { name: assistantName, assistantType } },
              parts: [{ type: 'text', text: newDialogGreeting }],
            });
          }
        },
      );
    },
    [store, trackCreate, openDialog, upsertDialogTop, newDialogGreeting, assistantName, assistantType],
  );

  /**
   * Resolves once the dialog's final first history page has landed ('ready'), when it never will (missing, the dialog
   * left, the wait over: 'unread'), or when the user stopped the send first ('stopped').
   */
  const awaitFirstPage = useCallback(
    (id: string): Promise<FirstPageOutcome> => {
      if (firstPageForRef.current === id) return Promise.resolve('ready');
      return new Promise<FirstPageOutcome>(resolve => {
        const timer = setTimeout(() => settleFirstPageWaiters(id, 'unread'), FIRST_PAGE_WAIT_MS);
        const waiters = firstPageWaitersRef.current.get(id) ?? [];
        waiters.push(outcome => {
          clearTimeout(timer);
          resolve(outcome);
        });
        firstPageWaitersRef.current.set(id, waiters);
      });
    },
    [settleFirstPageWaiters],
  );

  /** Sending over a pending approval interrupts it, and over a pending escalation offer supersedes it. */
  const supersedePending = useCallback(
    (key: string) => {
      if (!sendSupersedesPending) return;
      // Each card resolves as the bubble appears (the backend answers the approval rejected a moment later).
      const { messages: thread } = store.snapshotOf(key);
      const pendingId = findLatestPendingId(thread, pendingApprovalIdOf);
      const pendingOfferId = findLatestPendingId(thread, pendingOfferIdOf);
      store.mutate(key, r => {
        if (pendingId) r.projectApprovalResolution(pendingId, 'rejected');
        if (pendingOfferId) r.projectApprovalResolution(pendingOfferId, 'cancelled');
      });
    },
    [store, sendSupersedesPending],
  );

  /**
   * What a send waits for before it is published: its dialog's first history page while that is still being read, then
   * the tail when a publish before it subscribes could lose its answer or overtake an earlier send. 'stopped': the user
   * stopped it first (`cancelUnsentSends`). Throws when the dialog never became readable or subscribed.
   */
  const awaitPublishable = useCallback(
    async (
      id: string,
      key: string,
      tail: { replays: boolean; awaitsSubscription: boolean; answered: boolean },
      queued: boolean,
    ): Promise<'go' | 'stopped'> => {
      const held = portsRef.current.history.fetchDialogMessages !== undefined && firstPageForRef.current !== id;
      if (held) {
        // The page cannot hold a send that leaves after it was read: it goes before the send instead of replacing it.
        heldSendsRef.current.add(id);
        const outcome = await awaitFirstPage(id);
        if (outcome === 'stopped') return 'stopped';
        if (outcome === 'unread') throw new Error(CONNECT_FAILURE);
      }
      // A replaying tail opens after the page; a send waits for it when it was held for that page (its echo and answer
      // come on it), when the tail opens on new messages only and an answer is due (no seq to resume after: the start of
      // an answer published before it subscribes is lost), or when an earlier send of the dialog is still waiting (this
      // one goes after it). A tail that resumes after a seq delivers a publish made before it subscribed, and a direct
      // message has no answer to lose (its host reads the history while the tail is down), so those go out at once.
      const seq = historySeqRef.current;
      const opensOnNewOnly = tail.answered && seq?.dialogId === id && seq.seq === null;
      if (tail.awaitsSubscription || (tail.replays && (held || queued || opensOnNewOnly))) {
        const subscribed = await awaitSubscription(id);
        if (subscribed === 'stopped') return 'stopped';
        if (subscribed === 'unsubscribed') throw new Error(CONNECT_FAILURE);
      }
      if (held) supersedePending(key);
      return 'go';
    },
    [awaitFirstPage, awaitSubscription, supersedePending],
  );

  /**
   * Publish into a dialog: once it can take the send (`awaitPublishable`), and a failure left as a row. A refusal of the
   * message itself (`sendRefused`) takes back its rows instead: `userRowId` is its bubble.
   */
  const publishInto = useCallback(
    async (
      key: string,
      targetDialogId: string | null,
      text: string,
      sendOptions: UnifiedSendMessageOptions,
      userRowId: string | undefined,
    ) => {
      const { transport: port, sendFailureText: failureText, sendRefused: refused } = portsRef.current;
      try {
        if (port.kind === 'stream') throw new Error('A stream transport sends its own turns.');
        if (targetDialogId) {
          const queued = (unsentSendsRef.current.get(targetDialogId) ?? 0) > 0;
          const release = holdUnsent(targetDialogId);
          let waited: 'go' | 'stopped';
          try {
            waited = await awaitPublishable(
              targetDialogId,
              key,
              {
                replays: port.replays === true,
                awaitsSubscription: port.awaitsSubscription === true,
                answered: directMode !== true,
              },
              queued,
            );
          } finally {
            release();
          }
          if (waited === 'stopped') {
            // Stopped before it went out: nothing reaches the server, and its echo entry is spent.
            store.mutate(key, r => r.consumeOwnEcho(text));
            return false;
          }
        }
        const { onSendFailed: _onSendFailed, inOpenDialog: _inOpenDialog, ...publishOptions } = sendOptions;
        // A command's record goes with it, whether it was picked, came with a chip or was pasted.
        const contextItems = withCommandRecords(publishOptions.playbook?.ref ?? text, publishOptions.contextItems);
        const sent = await port.publish(text, {
          ...publishOptions,
          ...(contextItems ? { contextItems } : {}),
          dialogId: targetDialogId,
        });
        return sent !== false;
      } catch (err) {
        sendOptions.onSendFailed?.(err);
        if (refused?.(err)) {
          store.mutate(key, r => r.retractOptimisticSend(userRowId, text));
          return false;
        }
        const failure = failureText(err);
        store.mutate(key, r => {
          r.setPhase('idle');
          if (failure) r.failTurn(failure);
        });
        console.error('[useChatEngine] send failed:', err);
        return false;
      }
    },
    [store, holdUnsent, awaitPublishable, directMode],
  );

  const sendMessage = useCallback(
    async (text: string, sendOptions?: UnifiedSendMessageOptions): Promise<boolean> => {
      if (isStream) return sendTurn(text, sendOptions);
      const hidden = sendOptions?.hidden ?? false;
      const send = { ...sendOptions, hidden };
      // The bubble draws the files the message carries; the host's publish sends their ids.
      const optimistic = {
        hidden,
        openframeAttachments: sendOptions?.openframeAttachments,
        playbookCommand: sendOptions?.playbook?.ref,
        email: portsRef.current.emailOfSend?.(),
      };
      // A send made while a dialog is being created goes into that one (a launcher's click, then a message sent before
      // its dialog opened), unless that dialog starts with a message of its own: the server takes no other until it is
      // answered, so the send is refused. Any other send with no dialog open creates one first, when the backend can.
      // A send refused here, or whose create failed, sends nothing: the composer gets its text back.
      const running = isControlled || sendOptions?.inOpenDialog ? null : dialogCreateRef.current;
      if (running && !running.greets) return false;
      if (running || (!dialogId && !isControlled && portsRef.current.history.createDialog)) {
        const newId = await (running?.opened ?? createAndOpenDialog({ prompt: text, sendOptions: send }));
        if (!newId) return false;
        const newKey = keyOfDialogRef.current(newId);
        const userRowId = store.pushOptimisticSend(newKey, text, optimistic);
        return publishInto(newKey, newId, text, send, userRowId);
      }
      // A send held for the first page resolves the cards that page brings when it goes out (`publishInto`).
      supersedePending(dialogKey);
      // The bubble, its placeholder, the echo it expects and the phase: all the reducer's.
      const userRowId = store.pushOptimisticSend(dialogKey, text, optimistic);
      return publishInto(dialogKey, dialogId, text, send, userRowId);
    },
    [
      store,
      dialogKey,
      dialogId,
      isControlled,
      dialogCreateRef,
      createAndOpenDialog,
      publishInto,
      supersedePending,
      isStream,
      sendTurn,
    ],
  );

  /** Cancels the dialog's sends still waiting to be published (`awaitPublishable`); whether there were any. */
  const cancelUnsentSends = useCallback(
    (id: string): boolean => {
      const had = (unsentSendsRef.current.get(id) ?? 0) > 0 || firstPageWaitersRef.current.has(id);
      settleFirstPageWaiters(id, 'stopped');
      settleSubscriptionWaiters(id, 'stopped');
      return had;
    },
    [settleFirstPageWaiters, settleSubscriptionWaiters],
  );

  const stopMessage = useCallback(() => {
    if (isStream) {
      stopTurn();
      return;
    }
    store.mutate(dialogKey, r => r.setPhase('idle'));
    if (dialogId && cancelUnsentSends(dialogId) && serverTurnForRef.current !== dialogId) {
      // Only sends that had not gone out yet: they never will, and there is no turn on the server to stop.
      return;
    }
    const port = portsRef.current.transport;
    const stop = port.kind === 'stream' ? undefined : port.stop;
    if (stop && dialogId) {
      void stop(dialogId).catch((err: unknown) => {
        console.error('[useChatEngine] stop failed:', err);
      });
    }
  }, [store, dialogKey, dialogId, isStream, stopTurn, cancelUnsentSends]);

  const clearMessages = useCallback(() => {
    if (isStream) {
      // A new chat: whatever is still streaming belongs to the thread being left, and the next send goes out with no
      // dialog, so the server mints a fresh one.
      abortStream();
      store.flush();
      store.mutate(dialogKey, r => r.reset());
      openDialog(null);
      return;
    }
    store.mutate(dialogKey, r => r.clearThread());
  }, [store, dialogKey, isStream, abortStream, openDialog]);

  const selectDialog = openDialog;

  /** A new dialog on a stream: the draft, which the server mints on its first send. The send goes out in the draft at
   *  once, never in the dialog being left. */
  const startStreamDialog = useCallback(
    async ({ prompt, playbook }: ChatNewDialogOptions): Promise<void> => {
      if (isControlled) return;
      abortStream();
      store.flush();
      const draftKey = keyOfDialogRef.current(null);
      store.restart(draftKey);
      if (currentDialogIdRef.current !== null) {
        // Entering the draft clears its thread, unless a send is in it already.
        if (prompt) heldSendsRef.current.add(DRAFT_DIALOG_KEY);
        openDialog(null);
        currentDialogIdRef.current = null;
        dialogKeyRef.current = draftKey;
      }
      if (prompt) await sendTurn(prompt, playbook ? { playbook } : undefined);
    },
    [isControlled, abortStream, store, openDialog, sendTurn],
  );

  /**
   * A new dialog: created and opened, named when the app names it (renamed once it exists, so the list never shows it as
   * a new chat), and sent its first message when a launcher gives one. With no options and nothing to create one with,
   * it is the draft: no dialog open, the next send creates it. On a stream every new dialog is that draft, and null is
   * the answer: the server names it once the first send is under way.
   */
  const startNewDialog = useCallback(
    async (start: ChatNewDialogOptions = {}): Promise<string | null> => {
      if (isStream) {
        await startStreamDialog(start);
        return null;
      }
      if (isCreatingDialog) return null;
      const { history: backend } = portsRef.current;
      if (!backend.createDialog) return null;
      const { prompt, playbook } = start;
      if (!prompt && !start.title && !start.intent) {
        openDialog(null);
        return null;
      }
      const newId = await createAndOpenDialog(start);
      if (!newId) return null;
      if (start.title && backend.renameDialog) {
        try {
          await backend.renameDialog(newId, start.title);
        } catch (err) {
          console.error('[useChatEngine] naming the new dialog failed:', err);
        }
      }
      if (prompt) {
        const newKey = keyOfDialogRef.current(newId);
        const userRowId = store.pushOptimisticSend(newKey, prompt, { playbookCommand: playbook?.ref });
        await publishInto(newKey, newId, prompt, { hidden: false, ...(playbook ? { playbook } : {}) }, userRowId);
      }
      return newId;
    },
    [isStream, startStreamDialog, isCreatingDialog, openDialog, createAndOpenDialog, publishInto, store],
  );

  const loadMoreMessages = useCallback(async (): Promise<void> => {
    if (!dialogId || !messagesNextCursor) return;
    setPagesLoading(count => count + 1);
    try {
      await loadDialogHistory(dialogId, messagesNextCursor);
    } finally {
      setPagesLoading(count => count - 1);
    }
  }, [dialogId, messagesNextCursor, loadDialogHistory]);

  const logSendFailure = useCallback((err: unknown) => {
    // A card or a chip has no composer promise for the rejection to surface through.
    console.error('[useChatEngine] send failed:', err);
  }, []);

  // An escalation answer is offered only when the transport has one; the presence, not the function, is the capability.
  const canApproveEscalation = liveTail?.approveEscalation !== undefined;
  const canRejectEscalation = liveTail?.rejectEscalation !== undefined;
  // What a message's controls do: a stable object, the message memo compares it by reference. A stream answers no card
  // while its request is open: the card's buttons read the absence (a turn may be loading while paused on its own card,
  // so the gate is the stream's and not the panel's).
  const asks = useMemo<ChatMessageActions>(
    () => ({
      selectAsk: label => void sendMessage(label, { inOpenDialog: true }).catch(logSendFailure),
      pickSuggestion: (prompt, playbook) =>
        void sendMessage(prompt, playbook ? { playbook } : undefined).catch(logSendFailure),
      // A playbook's form sits in its chat's thread like an ask card, and so does its answer.
      continuePlaybook: (text, playbook) =>
        void sendMessage(text, { ...(playbook ? { playbook } : {}), inOpenDialog: true }).catch(logSendFailure),
    }),
    [sendMessage, logSendFailure],
  );
  const answers = useMemo<ChatMessageActions>(
    () =>
      isStream
        ? { ...asks, approve: id => answerTurn(id, true), reject: (id, reason) => answerTurn(id, false, reason) }
        : {
            approve: (id, approvalOptions) =>
              approvalOptions ? handleApproveRef.current(id, approvalOptions) : handleApproveRef.current(id),
            reject: (id, reason) => handleRejectRef.current(id, reason),
            ...(canApproveEscalation
              ? { approveEscalation: (offerId: string) => handleOfferRef.current(offerId, true) }
              : {}),
            ...(canRejectEscalation
              ? { rejectEscalation: (offerId: string) => handleOfferRef.current(offerId, false) }
              : {}),
            ...asks,
          },
    [asks, isStream, answerTurn, canApproveEscalation, canRejectEscalation],
  );
  const actions = isStream && streamOpen ? asks : answers;

  // "Ask" on a card. Over a stream retrieval narrows to the record (`entityIdFilter`), so the prompt need not name it;
  // an agent on a live tail has no record-filtered retrieval, so the prompt names the record and the agent reads it.
  const discussRef = useCallback(
    (reference: ChatRef) => {
      if (!isStream) {
        void sendMessage(buildDiscussPrompt(reference, { includeReference: true })).catch(logSendFailure);
        return;
      }
      const tableId = tableIdForDocumentType(reference.type);
      const refId = (reference.id ?? '').trim();
      if (!tableId || !refId) {
        console.warn(`[useChatEngine] discussRef: no table or id for type="${reference.type}"; ignoring click`);
        return;
      }
      void sendTurn(buildDiscussPrompt(reference), { commandOverride: { entityIdFilter: { tableId, id: refId } } });
    },
    [sendMessage, logSendFailure, isStream, tableIdForDocumentType, sendTurn],
  );

  // "Display" on a card: the catalog's display command of the row's table. Absent, not stubbed, while the catalog has
  // none: the affordance is gated on its presence.
  const canDisplay = slashCommands.some(supportsDisplay);
  const displayRef = useMemo<UnifiedChatState['displayRef']>(() => {
    if (!canDisplay) return undefined;
    return (reference: ChatRef) => {
      const text = displayCommandFor(reference, slashCommands, tableIdForDocumentType);
      if (!text) {
        console.warn(
          `[useChatEngine] displayRef: no display command for type="${reference.type}" sourceRepo="${reference.sourceRepo}"; ignoring click`,
        );
        return;
      }
      void sendMessage(text).catch(logSendFailure);
    };
  }, [canDisplay, slashCommands, tableIdForDocumentType, sendMessage, logSendFailure]);

  const { streamingPhase, dialogTokenUsage = null, liveModel = null } = state;

  // ─── The context budget ───────────────────────────────────────────────────
  // The budget is the current model's. The dialog's record says it (the backend resolves it from the model selected
  // now, and the record is read again when the host's model changes). A token usage only says the budget of the model
  // that answered, and a live tail replays the last one after a reload, so it stands in only until the record has a
  // budget (a new chat). The model's own window comes last, for a host that reports no usage at all.
  const recordBudget = budgetOrNull(openRecord?.record?.tokenUsage?.contextSize);
  const idleBudget =
    recordBudget ?? budgetOrNull(dialogTokenUsage?.contextSize) ?? budgetOrNull(liveModel?.contextWindowMaxTokens);
  // A turn keeps the budget it started with: a model saved while it is answered counts from its end.
  const answering = streamingPhase !== 'idle';
  const [turnBudget, setTurnBudget] = useState<{ dialogId: string | null; budget: number | null } | null>(null);
  if (answering && turnBudget?.dialogId !== dialogId) {
    setTurnBudget({ dialogId, budget: idleBudget });
  } else if (!answering && turnBudget !== null) {
    setTurnBudget(null);
  }
  const contextBudget =
    answering && turnBudget?.dialogId === dialogId && turnBudget.budget != null ? turnBudget.budget : idleBudget;
  // The model of the newest answer in the history, labelled by the host, when it asks for one.
  const historyModel = useMemo(() => {
    if (!historyModelLabel) return null;
    const newest = newestModelOf(state.messages);
    return newest ? { provider: newest.provider, modelLabel: historyModelLabel(newest.provider, newest.model) } : null;
  }, [historyModelLabel, state.messages]);
  const writingMessageId = isStream ? writingMessageOfTurn(state.writingMessageId ?? null) : state.writingMessageId;
  // The thread as drawn: one copy of each card (a live tail's history and its replay both hold them), a row with no
  // author of its own given the chat's voice, and every face a full address.
  // `authors` is read by value, so a host that builds it inline does not redraw the thread each render.
  const hasAuthors = authors !== undefined;
  const authorName = authors?.assistant.name;
  const authorAvatar = authors?.assistant.avatar;
  const ownName = authors?.names.own ?? '';
  const otherName = authors?.names.other ?? '';
  const messages = useMemo(() => {
    const thread = isStream ? state.messages : threadForDisplay(state.messages);
    if (!hasAuthors && !avatarUrlOf) return thread;
    return thread.map(message => {
      const authored = hasAuthors
        ? withThreadAuthor(message, { name: authorName, avatar: authorAvatar }, { own: ownName, other: otherName })
        : message;
      return avatarUrlOf ? withAvatarUrl(authored, avatarUrlOf) : authored;
    });
  }, [state.messages, isStream, hasAuthors, authorName, authorAvatar, ownName, otherName, avatarUrlOf]);
  // A compaction still running locks the composer as a turn does; a stream's `finish` ends the phase before its reader
  // has stopped, and until it has a send would be refused, so the composer offers none.
  const isCompacting = isCompactingTail(state.messages);
  const isLoading = streamingPhase !== 'idle' || isCompacting || streamOpen;
  const isFirstTurnPending = !isControlled && creating !== null && !creating.greets && creating.from === dialogId;
  const hasMoreMessages = messagesNextCursor != null && olderFailedFor !== dialogId;
  // The open dialog's record: what the list may not hold.
  const activeDialog: DialogItem | null = openRecord?.record?.dialog ?? null;

  // ─── Asked again on a timer ───────────────────────────────────────────────
  const {
    intervalMs: refreshMs,
    awaitingTitleMs,
    expectingMs,
    expecting,
    busyMs,
    allowed: refreshAllowed,
  } = refresh ?? {};
  const refreshAllowedRef = useRef(refreshAllowed);
  useEffect(() => {
    refreshAllowedRef.current = refreshAllowed;
  });
  const awaitingTitle = dialogs.some(dialog => dialog.awaitsTitle) || activeDialog?.awaitsTitle === true;
  const listRefreshMs = soonestRefreshMs(refreshMs, [
    awaitingTitle ? awaitingTitleMs : undefined,
    expecting ? expectingMs : undefined,
  ]);
  const listSearch = searchQuery || undefined;
  useEffect(() => {
    if (!active || !listRefreshMs) return undefined;
    let current = true;
    const timer = setInterval(() => {
      if (refreshAllowedRef.current && !refreshAllowedRef.current()) return;
      if (fetchDialogs) {
        fetchDialogs({
          limit: dialogsPageSize,
          ...(listSearch !== undefined ? { search: listSearch } : {}),
          ...(dialogScopes ? { scope: dialogScope } : {}),
        })
          .then(page => {
            if (current) applyFreshFirstPage(page);
          })
          .catch(() => {
            // The next tick asks again; the list on screen stays as it is.
          });
      }
      setRecordReads(count => count + 1);
    }, listRefreshMs);
    return () => {
      current = false;
      clearInterval(timer);
    };
  }, [
    active,
    listRefreshMs,
    fetchDialogs,
    dialogsPageSize,
    listSearch,
    dialogScopes,
    dialogScope,
    applyFreshFirstPage,
  ]);

  // A locked composer whose turn's end never arrived (a tail that died with it, an approval that was answered and never
  // went on): an IDLE record, asked for after the lock and after the last chunk, with nothing arriving while it was read,
  // releases it.
  const busy = streamingPhase !== 'idle';
  const busySinceRef = useRef(0);
  useEffect(() => {
    if (busy) busySinceRef.current = Date.now();
  }, [busy, dialogId]);
  useEffect(() => {
    if (!active || !busy || !busyMs || !dialogId || !fetchDialog || isStream) return undefined;
    let current = true;
    const id = dialogId;
    const timer = setInterval(() => {
      if (refreshAllowedRef.current && !refreshAllowedRef.current()) return;
      const askedAt = Date.now();
      if (askedAt - busySinceRef.current < busyMs) return;
      void fetchDialog(id)
        .then(record => {
          if (!current || currentDialogIdRef.current !== id) return;
          const nothingSince = lastEventAtRef.current < askedAt && busySinceRef.current < askedAt;
          if (record?.streamState === 'IDLE' && nothingSince) closeTurn(keyOfDialogRef.current(id));
        })
        .catch(() => {
          // Asked again on the next tick.
        });
    }, busyMs);
    return () => {
      current = false;
      clearInterval(timer);
    };
  }, [active, busy, busyMs, dialogId, fetchDialog, isStream, closeTurn]);

  // ─── The conversation list's capabilities ─────────────────────────────────
  // A live-tail chat's panel owns a dialog list, one with no affordances without `fetchDialogs`; a stream chat with no
  // list is one thread, and reports none. Each field is gated on its own callback.
  const { compactDialog } = history;
  const dialogCapabilities = useMemo<ChatDialogCapabilities | undefined>(() => {
    if (!isManagedMode) {
      return isStream
        ? undefined
        : { canRename: false, canArchive: false, fetchArchivedDialogs: undefined, unarchiveDialog: undefined };
    }
    return {
      canRename: !!history.renameDialog,
      canArchive: !!history.archiveDialog,
      fetchArchivedDialogs,
      unarchiveDialog,
      searchQuery,
      onSearchChange: setSearchQuery,
      ...(copyDialogLink ? { onCopyLink: copyDialogLink } : {}),
      ...(emptyListSkipsToCompose ? { emptyListSkipsToCompose } : {}),
      ...(compactDialog
        ? {
            compactDialog: (dialog: DialogItem) => {
              void compactDialog(dialog.id).catch((err: unknown) => {
                console.error('[useChatEngine] compactDialog failed:', err);
              });
            },
          }
        : {}),
    };
  }, [
    isManagedMode,
    isStream,
    history.renameDialog,
    history.archiveDialog,
    fetchArchivedDialogs,
    unarchiveDialog,
    searchQuery,
    copyDialogLink,
    emptyListSkipsToCompose,
    compactDialog,
  ]);

  // ─── What a turn says about its model and its tokens ──────────────────────
  // Over a stream each answer reports its own usage; over a live tail the dialog's running usage does.
  const turnUsage = useMemo(() => (isStream ? latestUsageOf(state.messages) : null), [isStream, state.messages]);
  const usageBreakdown = useMemo(() => usageBreakdownOf(turnUsage?.breakdown), [turnUsage]);

  return useMemo<UnifiedChatState>(
    () => ({
      messages,
      actions,
      displayApprovalTypes,
      isLoading,
      streamingPhase,
      writingMessageId,
      sendMessage,
      stopMessage,
      clearMessages,
      discussRef,
      displayRef,
      reloadHistory,
      // The model: a live `message-metadata` chunk, else the newest answer's in the history (`historyModelLabel`), else
      // the host's baseline.
      currentProvider: liveModel?.provider ?? historyModel?.provider ?? modelProvider ?? null,
      currentModelLabel: liveModel?.modelLabel ?? historyModel?.modelLabel ?? modelLabel ?? null,
      currentContextWindowMaxTokens: contextBudget,
      currentInputTokens: turnUsage ? (turnUsage.inputTokens ?? null) : (dialogTokenUsage?.inputTokensSize ?? null),
      currentOutputTokens: turnUsage ? (turnUsage.outputTokens ?? null) : (dialogTokenUsage?.outputTokensSize ?? null),
      currentContextTokens: turnUsage?.contextTokens ?? null,
      currentCacheHitRatePct: turnUsage?.hit_rate_pct ?? null,
      currentUsageBreakdown: usageBreakdown,
      dialogs,
      activeDialogId: showsDialogs ? dialogId : null,
      activeDialog,
      selectDialog: showsDialogs ? selectDialog : NO_SELECTION,
      startNewDialog,
      deleteDialog,
      renameDialog,
      archiveDialog,
      isDialogsLoading: isDialogsLoading || isCreatingDialog,
      isCreatingDialog,
      isFirstTurnPending,
      dialogsError,
      reloadDialogs,
      isMessagesLoading: showsDialogs && isMessagesLoading,
      ...(isStream ? { isHydratingHistory: isMessagesLoading } : {}),
      hasMoreDialogs,
      loadMoreDialogs,
      ...(dialogScopes ? { dialogScope, setDialogScope } : {}),
      hasMoreMessages,
      loadMoreMessages,
      dialogCapabilities,
      dialogTokenUsage,
      connectionState,
      dialogError,
      isCompacting,
    }),
    [
      messages,
      actions,
      displayApprovalTypes,
      isLoading,
      streamingPhase,
      writingMessageId,
      sendMessage,
      stopMessage,
      clearMessages,
      discussRef,
      displayRef,
      reloadHistory,
      dialogs,
      dialogId,
      showsDialogs,
      activeDialog,
      dialogScopes,
      dialogScope,
      dialogError,
      isCompacting,
      selectDialog,
      startNewDialog,
      deleteDialog,
      renameDialog,
      archiveDialog,
      isDialogsLoading,
      dialogsError,
      reloadDialogs,
      isCreatingDialog,
      isFirstTurnPending,
      isMessagesLoading,
      isStream,
      hasMoreDialogs,
      loadMoreDialogs,
      hasMoreMessages,
      loadMoreMessages,
      dialogCapabilities,
      dialogTokenUsage,
      liveModel,
      historyModel,
      contextBudget,
      modelProvider,
      modelLabel,
      turnUsage,
      usageBreakdown,
      connectionState,
    ],
  );
}
