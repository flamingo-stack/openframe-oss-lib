'use client';

/**
 * useNewDialog: leaving the open thread for a new one, for the engine. A stream's new dialog is the draft, which the
 * server mints on its first send; any other is created and opened by the app. Clearing the thread is here too: on a
 * stream it is the same step, a turn still writing being the left thread's.
 *
 * Engine-internal: `useChatEngine` runs it, and a host never does.
 */

import { type RefObject, useCallback } from 'react';
import type { PlaybookRequest } from '../../../chat-protocol/playbook';
import type { ChatNewDialogOptions, UnifiedSendMessageOptions } from '../types/unified-chat-state.types';
import type { ChatThreadStore } from './chat-thread-store';
import type { ChatHistoryBackend } from './chat-transport';

export interface UseNewDialogArgs {
  isStream: boolean;
  /** The host owns which dialog is open: no command here changes it. */
  isControlled: boolean;
  /** A dialog is being created: a second one is not started. */
  isCreating: boolean;
  store: ChatThreadStore<string>;
  /** The open dialog and its thread's key, moved at once as the draft opens, before the next render does. */
  dialogKey: string;
  currentDialogIdRef: RefObject<string | null>;
  dialogKeyRef: RefObject<string>;
  /** The key a dialog's thread is kept under; `null` for the draft's. */
  keyOf: (id: string | null) => string;
  history: () => ChatHistoryBackend;
  /** A send is about to go into the draft: entering it must not clear its thread. */
  holdDraft: () => void;
  openDialog: (id: string | null) => void;
  createAndOpen: (create: ChatNewDialogOptions) => Promise<string | null>;
  abortStream: () => void;
  sendTurn: (text: string, options?: UnifiedSendMessageOptions) => Promise<unknown>;
  publishInto: (
    key: string,
    dialogId: string,
    text: string,
    options: UnifiedSendMessageOptions,
    userRowId: string | undefined,
  ) => Promise<unknown>;
}

export interface NewDialogCommands {
  clearMessages: () => void;
  startNewDialog: (start?: ChatNewDialogOptions) => Promise<string | null>;
}

const withPlaybook = (playbook: PlaybookRequest | undefined) => (playbook ? { playbook } : {});

export function useNewDialog({
  isStream,
  isControlled,
  isCreating,
  store,
  dialogKey,
  currentDialogIdRef,
  dialogKeyRef,
  keyOf,
  history,
  holdDraft,
  openDialog,
  createAndOpen,
  abortStream,
  sendTurn,
  publishInto,
}: UseNewDialogArgs): NewDialogCommands {
  /** An empty thread under `key`. What is still streaming belongs to the thread being left, and never lands in it. */
  const emptyStreamThread = useCallback(
    (key: string) => {
      abortStream();
      store.flush();
      store.restart(key);
    },
    [abortStream, store],
  );

  /** A new dialog on a stream: the draft. A first message goes out in it at once, never in the thread being left. */
  const startDraft = useCallback(
    async ({ prompt, playbook }: ChatNewDialogOptions = {}): Promise<void> => {
      if (isControlled) return;
      const draftKey = keyOf(null);
      emptyStreamThread(draftKey);
      if (currentDialogIdRef.current !== null) {
        if (prompt) holdDraft();
        openDialog(null);
        currentDialogIdRef.current = null;
        dialogKeyRef.current = draftKey;
      }
      if (prompt) await sendTurn(prompt, withPlaybook(playbook));
    },
    [isControlled, keyOf, emptyStreamThread, currentDialogIdRef, dialogKeyRef, holdDraft, openDialog, sendTurn],
  );

  const clearMessages = useCallback(() => {
    if (!isStream) store.mutate(dialogKey, r => r.clearThread());
    else if (isControlled) emptyStreamThread(dialogKey);
    else void startDraft();
  }, [isStream, isControlled, store, dialogKey, emptyStreamThread, startDraft]);

  /**
   * A new dialog: created and opened, named when the app names it (renamed once it exists, so the list never shows it as
   * a new chat), and sent its first message when a launcher gives one. With no options and nothing to create one with,
   * it is the draft: no dialog open, the next send creates it. On a stream every new dialog is that draft, and null is
   * the answer: the server names it once the first send is under way.
   */
  const startNewDialog = useCallback(
    async (start: ChatNewDialogOptions = {}): Promise<string | null> => {
      if (isStream) {
        await startDraft(start);
        return null;
      }
      const backend = history();
      if (isCreating || !backend.createDialog) return null;
      const { prompt, playbook } = start;
      if (!prompt && !start.title && !start.intent) {
        openDialog(null);
        return null;
      }
      const newId = await createAndOpen(start);
      if (!newId) return null;
      if (start.title && backend.renameDialog) {
        try {
          await backend.renameDialog(newId, start.title);
        } catch (err) {
          console.error('[useChatEngine] naming the new dialog failed:', err);
        }
      }
      if (prompt) {
        const newKey = keyOf(newId);
        const userRowId = store.pushOptimisticSend(newKey, prompt, { playbookCommand: playbook?.ref });
        await publishInto(newKey, newId, prompt, { hidden: false, ...withPlaybook(playbook) }, userRowId);
      }
      return newId;
    },
    [isStream, startDraft, history, isCreating, openDialog, createAndOpen, keyOf, store, publishInto],
  );

  return { clearMessages, startNewDialog };
}
