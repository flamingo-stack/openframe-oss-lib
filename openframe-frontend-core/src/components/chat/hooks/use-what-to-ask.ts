'use client';

import { useCallback, useEffect, useRef } from 'react';
import type { PlaybookRequest } from '../../../chat-protocol/playbook';
import { sentByWhatToAsk } from '../../../chat-protocol/what-can-you-do';
import { useSlashCommandRegistry, useWhatToAskCommand, whatToAskLabelOf } from './use-slash-commands';

export interface UseWhatToAskOptions {
  commandsUrl: string | undefined;
  /** The chat on screen is a new one: no dialog, no turn running. */
  isNewChat: boolean;
  startNewChat: () => void;
  send: (text: string, options: { playbook?: PlaybookRequest }) => Promise<unknown>;
}

export interface WhatToAsk {
  /** The entry as a list draws it: under the command's label, or null while the catalog that names it is read.
   *  Undefined when the chat's commands do not list it. */
  entry: { label: string | null } | undefined;
  ask: () => void;
}

/**
 * "What to ask?" is the `/what-can-you-do` slash command: the server answers it as a turn, and the entry is the
 * catalog's. Asked, it starts a new chat and sends what a tap on any chip does, never into the open conversation. The
 * send waits for the new chat, so it is the first message of a conversation of its own, and for the catalog, which names
 * it. A person who sends something else or picks a chat meanwhile has moved on: it is not sent then, nor in a later one.
 */
export function useWhatToAsk({ commandsUrl, isNewChat, startNewChat, send }: UseWhatToAskOptions): WhatToAsk {
  const command = useWhatToAskCommand(commandsUrl);
  // One cache entry with the command's.
  const { loading } = useSlashCommandRegistry(commandsUrl ?? '', { enabled: Boolean(commandsUrl) });
  const label = command && whatToAskLabelOf(command);
  const queuedRef = useRef<'for a new chat' | 'for the catalog' | null>(null);

  const sendCommand = useCallback(() => {
    const { text, playbook } = sentByWhatToAsk(label ?? undefined);
    void send(text, { playbook }).catch((err: unknown) => {
      console.error('[EmbeddableChat] what to ask failed:', err);
    });
  }, [send, label]);

  const ask = () => {
    startNewChat();
    if (!isNewChat) queuedRef.current = 'for a new chat';
    else if (loading) queuedRef.current = 'for the catalog';
    else sendCommand();
  };

  useEffect(() => {
    // In the new chat only the catalog is waited for, and leaving that chat drops the question.
    if (queuedRef.current !== null && isNewChat) queuedRef.current = 'for the catalog';
    else if (queuedRef.current === 'for the catalog') queuedRef.current = null;
    if (queuedRef.current === null || !isNewChat || loading) return;
    queuedRef.current = null;
    sendCommand();
  });

  return { entry: label || loading ? { label } : undefined, ask };
}
