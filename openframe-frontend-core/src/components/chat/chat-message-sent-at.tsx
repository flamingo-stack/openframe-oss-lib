'use client';

import { ChatTypedCommand } from './chat-typed-command';
import { commandWithoutRecord } from './utils/command-record';

export interface ChatMessageSentAtProps {
  time: string;
  /** The command the message started, for an operator. */
  command?: string;
  /** The message's own words: the command itself when it was typed. */
  text: string;
  /** Where this chat's commands are asked for. Absent (a transcript of another chat): the stored command is drawn as is. */
  commandsUrl?: string;
}

/** When a message was sent, and the command it started. */
export function ChatMessageSentAt({ time, command, text, commandsUrl }: ChatMessageSentAtProps) {
  if (!command) return time;
  const started = <> · {commandWithoutRecord(command)}</>;
  const isTyped = text.trim() === command;
  return (
    <>
      {time}
      {isTyped && commandsUrl ? (
        <ChatTypedCommand command={command} commandsUrl={commandsUrl}>
          {started}
        </ChatTypedCommand>
      ) : (
        started
      )}
    </>
  );
}
