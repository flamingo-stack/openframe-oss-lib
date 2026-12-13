/**
 * The OpenFrame record a playbook's command is about (`/disk-cleanup [ACME-LT-042](record://device/<id>)`), for every
 * chat alike: named from the page that shows it, and attached to the message that sends the command.
 */
import { openFrameRecordKindOf } from '../../../chat-protocol/openframe-record-types';
import { extractRecordLinks, parseRecordHref, recordLinkMarkdown } from '../../../chat-protocol/record-link';
import type { StatedPageRecord } from '../../../contexts/page-record';
import type { ChatContextItem } from '../types/context-item.types';

/** A command and the record address right after it, as the hub writes one for an OpenFrame page (it knows no name). */
const COMMAND_WITH_ADDRESS = /^(\/[a-z][a-z0-9-]*)\s+(record:\/\/\S+)\s*$/;
const COMMAND = /^\/[a-z][a-z0-9-]*(?:\s|$)/;

/** A command about the record on screen, as a person reads it: by the name its page gave. Other text is unchanged. */
export function nameCommandRecord(text: string, page: StatedPageRecord | null): string {
  if (!page?.name) return text;
  const [, command, address] = COMMAND_WITH_ADDRESS.exec(text) ?? [];
  const record = parseRecordHref(address);
  const shown = parseRecordHref(page.uri);
  if (!record || record.type !== shown?.type || record.id !== shown.id) return text;
  return `${command} ${recordLinkMarkdown(record, page.name)}`;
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
  if (!COMMAND.test(command)) return attached;
  const address = parseRecordHref(COMMAND_WITH_ADDRESS.exec(command)?.[2]);
  const items = [...(attached ?? [])];
  for (const { type, id, label } of address ? [{ ...address, label: address.id }] : extractRecordLinks(command)) {
    const kind = openFrameRecordKindOf(type);
    if (kind && !items.some(item => item.type === kind && item.id === id)) items.push({ type: kind, id, label });
  }
  return items.length > 0 ? items : attached;
}
