'use client';

/**
 * useStreamTurns: the turns of a STREAM transport (`ChatStreamTransport`), for the engine. A send is a request whose
 * response is the answer, read chunk by chunk through the thread's reducer:
 *
 *   transport.openTurn ─→ UiChunk ─→ ChatThreadStore (the reducers)
 *
 * What is here is what a stream has and a live tail does not: the request being open (`streamOpen`), a turn that is
 * its stream's to end, Stop as an abort, the dialog the server mints in the stream, and an approval answered by a
 * request of its own whose answer continues the card's message.
 *
 * Engine-internal: `useChatEngine` runs it, and a host never does.
 */

import { useCallback, useRef, useState } from 'react';
import { approvalStatusOf, isToolPart, type ChatMessage, type ChatToolPart } from '../../../chat-protocol/chat-message';
import type { UiChunk } from '../../../chat-protocol/ui-chunks';
import type { UnifiedSendMessageOptions } from '../types/unified-chat-state.types';
import type { WireCommandOverride } from '../utils/slash-dispatch-utils';
import type { ChatThreadStore } from './chat-thread-store';
import { ChatTurnRefused, type ChatStreamTransport, type ChatStreamTurn } from './chat-transport';

/** What a row says when nothing said how its approval ended: a stream that was cut or stopped. It may have run. */
export const APPROVAL_OUTCOME_UNKNOWN =
  'The answer stopped before saying how this ended, so it may or may not have gone through. Check before trying again.';

/** What a row says when the server refused with no words of its own, a gateway's page say. */
export const APPROVAL_REFUSED = 'The server refused this, so it did not run.';

/** The parts of one approval: the row it names, and when that row is in a batch, the whole batch. Only what still waits. */
function pendingApprovalParts(message: ChatMessage, id: string): ChatToolPart[] {
  const tools = message.parts.filter(isToolPart);
  const named = tools.find(part => 'approval' in part && part.approval?.id === id);
  const batchId = (named && 'approval' in named ? named.approval?.descriptor?.batchId : undefined) ?? id;
  return tools.filter(
    part =>
      approvalStatusOf(part) === 'pending' &&
      'approval' in part &&
      (part.approval?.id === id || part.approval?.descriptor?.batchId === batchId),
  );
}

/** The asked-for parts no answer reached: they still read as answered and waiting on their tool. */
function unansweredParts(messages: readonly ChatMessage[], asked: readonly ChatToolPart[]): ChatToolPart[] {
  const held = new Map(messages.flatMap(message => message.parts.filter(isToolPart)).map(p => [p.toolCallId, p]));
  return asked.filter(part => held.get(part.toolCallId)?.state === 'approval-responded');
}

/** The newest message holding a pending approval this id names. */
function cardOfApproval(
  messages: readonly ChatMessage[],
  id: string,
): { message: ChatMessage; parts: ChatToolPart[] } | null {
  for (let i = messages.length - 1; i >= 0; i--) {
    const parts = pendingApprovalParts(messages[i], id);
    if (parts.length > 0) return { message: messages[i], parts };
  }
  return null;
}

/** How long a stopped request may still take to name the chat it began. */
const NAMING_LIMIT_MS = 10_000;

/** A request stopped before the server named its chat: it is ended once it has, and the next message waits for the name. */
interface Naming {
  request: AbortController;
  done: Promise<void>;
  /** The chat was left meanwhile. */
  left: boolean;
}

function isAbort(err: unknown, ctrl: AbortController): boolean {
  return (err as { name?: string } | null)?.name === 'AbortError' || ctrl.signal.aborted;
}

/**
 * The message the answer to a card goes on in: the card's own. A card a playbook run asked for is with the run's plan, which
 * can be above later questions, so its answer goes on in the thread's last answer, or in a new one (null) under a question
 * that has none.
 */
function continuedMessageOf(
  messages: readonly ChatMessage[],
  card: { message: ChatMessage; parts: readonly ChatToolPart[] },
): ChatMessage | null {
  if (!card.parts.some(part => part.toolMetadata?.playbookStep)) return card.message;
  const last = messages[messages.length - 1];
  return last?.role === 'assistant' ? last : null;
}

function interruptedApprovalOf(
  messages: readonly ChatMessage[],
  turn: Extract<ChatStreamTurn, { kind: 'approval' }>,
): 'unknown' | 'ran' | undefined {
  if (!turn.parts.some(part => part.toolMetadata?.playbookStep)) return undefined;
  if (messages[messages.length - 1]?.id === turn.message.id) return undefined;
  const ids = new Set(turn.parts.map(part => part.toolCallId));
  const calls = messages.flatMap(message => message.parts.filter(isToolPart)).filter(part => ids.has(part.toolCallId));
  const hasUnknownOutcome = calls.some(
    part => part.state === 'approval-responded' || approvalStatusOf(part) === 'unknown',
  );
  if (hasUnknownOutcome) return 'unknown';
  return calls.some(part => approvalStatusOf(part) === 'approved') ? 'ran' : undefined;
}

function withApprovalOutcome(
  chunk: UiChunk,
  turn: ChatStreamTurn,
  store: ChatThreadStore<string>,
  key: string,
): UiChunk {
  const uninterrupted = chunk.type !== 'finish' || chunk.finishReason !== 'interrupted';
  if (uninterrupted) return chunk;
  const noApprovedAction = turn.kind !== 'approval' || !turn.approved;
  if (noApprovedAction) return chunk;
  store.flush();
  const interruptedApproval = interruptedApprovalOf(store.snapshotOf(key).messages, turn);
  return { ...chunk, messageMetadata: { ...chunk.messageMetadata, interruptedApproval } };
}

export interface StreamTurnSend extends UnifiedSendMessageOptions {
  /** Narrows retrieval to one record: a card's "Discuss". */
  commandOverride?: WireCommandOverride;
}

export interface UseStreamTurnsArgs {
  /** The engine's transport when it is a stream; null for a live tail, and nothing here does anything. */
  transport: ChatStreamTransport | null;
  store: ChatThreadStore<string>;
  /** The key the open dialog's thread is kept under, and the open dialog, read when a turn starts. */
  currentKey: () => string;
  currentDialogId: () => string | null;
  /** The server named the dialog this turn's request minted: the engine opens it, its thread kept under `key`. */
  onMinted: (dialogId: string, key: string, hidden: boolean) => void;
  /** A turn ended: `minted` when its request created the dialog it went into. */
  onSettled: (minted: boolean) => void;
}

export interface StreamTurns {
  /**
   * Resolves true on a clean turn, false when the request failed, was stopped before it went out, or a stream is already
   * open. Never rejects.
   */
  send: (text: string, options?: StreamTurnSend) => Promise<boolean>;
  /** Answer an approval by its id or its batch's id. False when a row ended with no answer, or a stream is open. */
  answer: (id: string, approved: boolean, reason?: string) => Promise<boolean>;
  /** End the turn where it is: what it said stays, marked aborted. */
  stop: () => void;
  /** Stop the stream writing, the turn left to whoever is next (a switch, a new chat). */
  abort: () => void;
  /** From the request until its reader has stopped. */
  streamOpen: boolean;
  /** The message the running turn writes into, held until its reader has stopped. */
  writingMessageId: (fromState: string | null) => string | null;
}

export function useStreamTurns({
  transport,
  store,
  currentKey,
  currentDialogId,
  onMinted,
  onSettled,
}: UseStreamTurnsArgs): StreamTurns {
  const abortControllerRef = useRef<AbortController | null>(null);
  // Render-visible mirror of the ref: from the request until its reader has stopped.
  const [streamOpen, setStreamOpen] = useState(false);
  const openStream = useCallback((ctrl: AbortController) => {
    abortControllerRef.current = ctrl;
    setStreamOpen(true);
  }, []);
  /** Whether the turn is still this stream's to end: a stopped one may be followed by a send before its reader has stopped. */
  const closeStream = useCallback((ctrl: AbortController): boolean => {
    if (abortControllerRef.current !== ctrl) return false;
    abortControllerRef.current = null;
    setStreamOpen(false);
    return true;
  }, []);
  /** The request of the first message of a chat the server has not named yet. */
  const unnamedRef = useRef<Naming | null>(null);
  const namingRef = useRef<Naming | null>(null);
  /** Stopped or left, a stream writes no more, whatever its reader is still doing. */
  const endStream = useCallback(() => {
    abortControllerRef.current?.abort();
    setStreamOpen(false);
  }, []);
  /** The chat is left: a name still on its way would open it again. */
  const abort = useCallback(() => {
    unnamedRef.current?.request.abort();
    if (namingRef.current) {
      namingRef.current.left = true;
      namingRef.current.request.abort();
    }
    endStream();
  }, [endStream]);
  /**
   * A stream writes where the wire names and Stop reaches one request, so anything sent on top of one takes both: its answer
   * lands under the new question, and Stop misses the stream still writing.
   */
  const isStreamWriting = useCallback(() => {
    const ctrl = abortControllerRef.current;
    return ctrl !== null && !ctrl.signal.aborted;
  }, []);

  // The latest callbacks, for a turn that outlives the render it started in.
  const portsRef = useRef({ transport, currentKey, currentDialogId, onMinted, onSettled });
  /* oxlint-disable-next-line react/refs -- Older than the rule: Oxlint's React Compiler reads components ESLint's
   * gave up on (2026-12-31). Fixing it changes how a live component renders, so do it when you work on this
   * component. */
  portsRef.current = { transport, currentKey, currentDialogId, onMinted, onSettled };

  /**
   * One request and the stream it answers, chunk by chunk through the reducer of `key`. Throws on a refused or failed
   * request; an abort ends it, and what arrived stays. Returns whether this stream minted the dialog.
   */
  const streamInto = useCallback(
    async (key: string, turn: ChatStreamTurn, ctrl: AbortController, hidden: boolean): Promise<boolean> => {
      const port = portsRef.current.transport;
      if (!port) throw new Error('This chat has no stream transport.');
      // The request ends with the turn, except one stopped before its chat has a name: cut there, the id is lost and the
      // next message starts another chat, without the question the server has stored.
      const request = new AbortController();
      const endRequest = () => {
        if (namingRef.current?.request !== request) request.abort();
      };
      ctrl.signal.addEventListener('abort', endRequest);
      if (ctrl.signal.aborted) endRequest();
      let named = () => {};
      const mayNameChat = turn.kind === 'message' && turn.dialogId === null && Boolean(port.dialogIdOf);
      if (mayNameChat) {
        unnamedRef.current = { request, done: new Promise(resolve => (named = resolve)), left: false };
      }
      let minted = false;
      const thread = store.bind(key);
      const applyStreamChunk = (chunk: UiChunk) => {
        const dialogId = port.dialogIdOf?.(chunk) ?? null;
        const createdDialog = dialogId && dialogId !== portsRef.current.currentDialogId();
        if (createdDialog && !request.signal.aborted) {
          minted = true;
          portsRef.current.onMinted(dialogId, key, hidden);
        }
        // The name is in `start` or in the chunk after it (a fixed answer), or nothing will name the chat.
        if ((dialogId || chunk.type !== 'start') && unnamedRef.current?.request === request) unnamedRef.current = null;
        if (ctrl.signal.aborted) return;
        thread.apply({ chunks: [withApprovalOutcome(chunk, turn, store, key)] });
      };
      try {
        for await (const chunk of await port.openTurn(turn, request.signal)) {
          const stopped = ctrl.signal.aborted;
          if (!stopped || namingRef.current?.request === request) applyStreamChunk(chunk);
          if (stopped && (request.signal.aborted || unnamedRef.current?.request !== request)) break;
        }
      } finally {
        ctrl.signal.removeEventListener('abort', endRequest);
        if (ctrl.signal.aborted) request.abort();
        if (unnamedRef.current?.request === request) unnamedRef.current = null;
        if (namingRef.current?.request === request) namingRef.current = null;
        named();
      }
      return minted;
    },
    [store],
  );

  const send = useCallback(
    async (text: string, options?: StreamTurnSend): Promise<boolean> => {
      const port = portsRef.current.transport;
      if (!port || isStreamWriting()) return false;
      const { hidden = false, attachments = [], commandOverride, playbook } = options ?? {};
      const key = portsRef.current.currentKey();
      const files = port.filePartsOf?.(attachments) ?? [];
      // Optimistic user bubble + assistant placeholder + phase 'thinking': one reducer command.
      store.mutate(key, r => r.beginSseSend({ text, files, hidden, playbookCommand: playbook?.ref }));

      const ctrl = new AbortController();
      openStream(ctrl);
      let minted = false;
      try {
        const naming = namingRef.current;
        if (naming) {
          await naming.done;
          // Stopped before it went out: nothing reached the server, so the composer takes the text back. Not in a chat left
          // meanwhile: the composer is the next chat's by then.
          if (ctrl.signal.aborted) return naming.left;
        }
        minted = await streamInto(
          key,
          {
            kind: 'message',
            dialogId: portsRef.current.currentDialogId(),
            text,
            files,
            ...(commandOverride ? { commandOverride } : {}),
            ...(playbook ? { playbook } : {}),
          },
          ctrl,
          hidden,
        );
        return true;
      } catch (err) {
        // A user's Stop: the partial answer stays with no error row, and it is no failure (the request may have
        // committed server-side).
        if (isAbort(err, ctrl)) return true;
        store.flush();
        store.mutate(key, r =>
          r.failTurn(err instanceof Error ? err.message : 'An error occurred while processing your request.'),
        );
        return false;
      } finally {
        const turnIsOurs = closeStream(ctrl);
        // Land the pending deltas BEFORE the turn settles (it drops an empty trailing placeholder and idles the phase).
        store.flush();
        if (turnIsOurs) store.mutate(key, r => r.endSseTurn());
        if (!ctrl.signal.aborted) portsRef.current.onSettled(minted);
      }
    },
    [store, streamInto, openStream, closeStream, isStreamWriting],
  );

  /**
   * The standard's round trip (`addToolApprovalResponse`, then "send only the last message"): the parts flip, the card's
   * message becomes the one being built, and the card's message goes back holding the answered parts. The answer
   * continues that message: an output or a denial per part (a refusal is an error on ITS part, so one row of a batch can
   * fail and the others proceed), the receipt, and the auto-continuation.
   */
  const answer = useCallback(
    async (id: string, approved: boolean, reason?: string): Promise<boolean> => {
      if (!portsRef.current.transport || isStreamWriting()) return false;
      const key = portsRef.current.currentKey();
      store.flush();
      const card = cardOfApproval(store.snapshotOf(key).messages, id);
      if (!card) return false;
      const { message, parts } = card;
      const thread = store.bind(key);
      for (const part of parts) {
        const approvalId = 'approval' in part ? part.approval?.id : undefined;
        if (!approvalId) continue;
        thread.apply({
          chunks: [
            {
              type: 'tool-approval-response',
              approvalId,
              approved,
              ...(reason !== undefined ? { reason } : {}),
              toolMetadata: { answerSent: true },
            },
          ],
        });
      }
      const continued = continuedMessageOf(store.snapshotOf(key).messages, card);
      store.mutate(key, r => (continued ? r.continueMessage(continued.id) : r.beginSseSend({ text: '' })));

      const ctrl = new AbortController();
      openStream(ctrl);
      let ok = true;
      let minted = false;
      // A row left waiting would spin for good: nothing else stops its loader, and a card is never stored for a reload to
      // settle it. A refused request fails its rows with what the server said; anything else that left a row unanswered
      // (a cut, Stop, no answer, a 5xx that may be a gateway's word about a write still running) says nobody knows.
      let refusal: string | null = null;
      try {
        minted = await streamInto(
          key,
          {
            kind: 'approval',
            dialogId: portsRef.current.currentDialogId(),
            message,
            parts,
            approved,
            ...(reason !== undefined ? { reason } : {}),
          },
          ctrl,
          true,
        );
      } catch (err) {
        if (err instanceof ChatTurnRefused) refusal = err.serverMessage ?? APPROVAL_REFUSED;
      }
      store.flush();
      for (const part of unansweredParts(store.snapshotOf(key).messages, parts)) {
        thread.apply({
          chunks: [
            {
              type: 'tool-output-error',
              toolCallId: part.toolCallId,
              dynamic: true,
              errorText: refusal ?? APPROVAL_OUTCOME_UNKNOWN,
              ...(refusal === null ? { toolMetadata: { outcomeUnknown: true } } : {}),
            },
          ],
        });
        ok = false;
      }
      const turnIsOurs = closeStream(ctrl);
      store.flush();
      if (turnIsOurs) store.mutate(key, r => r.endSseTurn());
      if (!ctrl.signal.aborted) portsRef.current.onSettled(minted);
      return ok;
    },
    [store, streamInto, openStream, closeStream, isStreamWriting],
  );

  const stop = useCallback(() => {
    const unnamed = unnamedRef.current;
    if (unnamed && namingRef.current !== unnamed) {
      namingRef.current = unnamed;
      setTimeout(() => unnamed.request.abort(), NAMING_LIMIT_MS);
    }
    endStream();
    store.flush();
    // The turn ends here: what it said stays, and nothing is left reading as streaming.
    store.bind(portsRef.current.currentKey()).apply({ chunks: [{ type: 'abort', reason: 'user' }] });
  }, [endStream, store]);

  // `finish` stops naming the message, and the turn runs until its reader has stopped: until then it is still the one
  // being written, or the last message, a newer answer perhaps, would read as being written and rebuild its text.
  const lastWrittenRef = useRef<string | null>(null);
  const writingMessageId = (fromState: string | null): string | null => {
    lastWrittenRef.current = fromState ?? (streamOpen ? lastWrittenRef.current : null);
    return lastWrittenRef.current;
  };

  return { send, answer, stop, abort, streamOpen, writingMessageId };
}
