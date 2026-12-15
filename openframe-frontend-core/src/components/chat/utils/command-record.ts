/**
 * The OpenFrame record a playbook's command is about (`/disk-cleanup [ACME-LT-042](record://device/<id>)`), for every
 * chat alike: named from the page that shows it, and attached to the message that sends the command.
 */
import { openFrameRecordKindOf } from '../../../chat-protocol/openframe-record-types';
import { readPlaybookCommand } from '../../../chat-protocol/playbook';
import { extractRecordLinks, parseRecordHref, recordLinkMarkdown } from '../../../chat-protocol/record-link';
import type { StatedPageRecord } from '../../../contexts/page-record';
import type { ChatContextItem } from '../types/context-item.types';

/** A command and the record address right after it, as the hub writes one for an OpenFrame page (it knows no name). */
function commandWithAddress(text: string): { command: string; address: string } | null {
  const read = readPlaybookCommand(text);
  const address = read?.typed?.trim() ?? '';
  return read && /^record:\/\/\S+$/.test(address) ? { command: `/${read.name}`, address } : null;
}

/** A command about the record on screen, as a person reads it: by the name its page gave. Other text is unchanged. */
export function nameCommandRecord(text: string, page: StatedPageRecord | null): string {
  if (!page?.name) return text;
  const named = commandWithAddress(text);
  const record = parseRecordHref(named?.address);
  const shown = parseRecordHref(page.uri);
  if (!named || !record || record.type !== shown?.type || record.id !== shown.id) return text;
  return `${named.command} ${recordLinkMarkdown(record, page.name)}`;
}

/** A page's answers for a playbook, the page's own record named by the name its page gave, as a picked one is. */
export function nameAnswerRecords(
  answers: Record<string, string>,
  page: StatedPageRecord | null,
): Record<string, string> {
  const shown = parseRecordHref(page?.uri);
  if (!page?.name || !shown) return answers;
  return Object.fromEntries(
    Object.entries(answers).map(([name, value]) => {
      const record = parseRecordHref(value.trim());
      const isShown = record?.type === shown.type && record.id === shown.id;
      return [name, isShown ? recordLinkMarkdown(record, page.name as string) : value];
    }),
  );
}

/**
 * The OpenFrame records a command names, attached to its message: the agent fills a playbook from the attached record,
 * never from the words after the command. One already attached (picked in the composer) is not repeated.
 */
export function withCommandRecords(
  text: string,
  attached: ChatContextItem[] | undefined,
): ChatContextItem[] | undefined {
  const command = text.trim();
  if (!readPlaybookCommand(command)) return attached;
  const address = parseRecordHref(commandWithAddress(command)?.address);
  const items = [...(attached ?? [])];
  for (const { type, id, label } of address ? [{ ...address, label: address.id }] : extractRecordLinks(command)) {
    const kind = openFrameRecordKindOf(type);
    if (kind && !items.some(item => item.type === kind && item.id === id)) items.push({ type: kind, id, label });
  }
  return items.length > 0 ? items : attached;
}
