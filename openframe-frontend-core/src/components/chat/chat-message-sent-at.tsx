'use client';

import { readPlaybookCommand } from '../../chat-protocol/playbook';
import { useIsChatCommand } from './hooks/use-slash-commands';
import { commandWithoutRecord } from './utils/command-record';

interface StartedCommandProps {
  /** The command the message started, or is by its shape alone when the person typed it. */
  command: string;
}

/** ` · /command`, beside the message's time. */
function StartedCommand({ command }: StartedCommandProps) {
  return <> · {commandWithoutRecord(command)}</>;
}

/** A command the person typed, once the chat says it has one of that name: text such as `/tmp is full` starts none. */
function TypedCommand({ command, commandsUrl }: StartedCommandProps & { commandsUrl: string }) {
  const isCommand = useIsChatCommand(readPlaybookCommand(command)?.name ?? '', commandsUrl);
  // loading-standard-ok(NOTHING_WHILE_LOADING): until the chat answers, the words may name no command at all
  return isCommand ? <StartedCommand command={command} /> : null;
}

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
  const isTyped = command !== undefined && text.trim() === command;
  return (
    <>
      {time}
      {command && isTyped && commandsUrl && <TypedCommand command={command} commandsUrl={commandsUrl} />}
      {command && !(isTyped && commandsUrl) && <StartedCommand command={command} />}
    </>
  );
}
