'use client';

import type { ReactNode } from 'react';
import { readPlaybookCommand } from '../../chat-protocol/playbook';
import { useIsChatCommand } from './hooks/use-slash-commands';

export interface ChatTypedCommandProps {
  command: string;
  commandsUrl: string;
  /** What is drawn once the chat says it has a command of that name: text such as `/tmp is full` starts none. */
  children: ReactNode;
}

/** A command the person typed, drawn only when the chat has it. */
export function ChatTypedCommand({ command, commandsUrl, children }: ChatTypedCommandProps) {
  const isCommand = useIsChatCommand(readPlaybookCommand(command)?.name ?? '', commandsUrl);
  // loading-standard-ok(NOTHING_WHILE_LOADING): until the chat answers, the words may name no command at all
  return isCommand ? children : null;
}
