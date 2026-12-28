import { type ChatPart, type ChatToolMetadata, type ChatToolPart, isToolPart } from './chat-message';
import { replaceAt } from './copy-on-write';

/** The call's start, once it runs, and its end, once it has a result: each written once, when it first happens. */
export function withCallTime(
  before: ChatPart[],
  parts: ChatPart[],
  toolCallId: string,
  now: (() => string) | undefined,
): ChatPart[] {
  const skipTiming = !now || parts === before;
  if (skipTiming) return parts;
  const index = parts.findIndex(part => isToolPart(part) && part.toolCallId === toolCallId);
  if (index === -1) return parts;
  const part = parts[index] as ChatToolPart;
  const { started, startedAt, endedAt } = part.toolMetadata ?? {};
  const ended = part.state === 'output-available' || part.state === 'output-error';
  const times: ChatToolMetadata = {
    ...(started && !ended && !startedAt ? { startedAt: now() } : {}),
    ...(ended && startedAt && !endedAt ? { endedAt: now() } : {}),
  };
  if (Object.keys(times).length === 0) return parts;
  return replaceAt<ChatPart>(parts, index, { ...part, toolMetadata: { ...part.toolMetadata, ...times } });
}
