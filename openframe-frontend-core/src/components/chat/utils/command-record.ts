/**
 * The OpenFrame record a playbook's command is about (`/disk-cleanup [ACME-LT-042](record://device/<id>)`), for every
 * chat alike: named from the page that shows it, and attached to the message that sends the command.
 */
import { openFrameRecordKindOf } from '../../../chat-protocol/openframe-record-types';
import { readPlaybookCommand } from '../../../chat-protocol/playbook';
import {
  extractRecordLinks,
  parseRecordHref,
  type RecordLink,
  recordLinkMarkdown,
  replaceRecordLinks,
} from '../../../chat-protocol/record-link';
import type { StatedPageRecord } from '../../../contexts/page-record';
import type { ChatContextItem } from '../types/context-item.types';

/** A command and the record at its end as a bare address, as the hub writes one for an OpenFrame page (it knows no
 *  name): `/disk-cleanup record://…`, or through its group, `/devices disk-cleanup record://…`. */
function commandWithAddress(text: string): { command: string; record: RecordLink } | null {
  const [, command, address] = /^(\S.*?)\s+(\S+)\s*$/s.exec(text) ?? [];
  const record = command && readPlaybookCommand(command) ? parseRecordHref(address) : null;
  return record ? { command, record } : null;
}

/** A command without the record it is about, however it is written: the record is the message's or the page's own. */
export function commandWithoutRecord(command: string): string {
  return commandWithAddress(command)?.command ?? replaceRecordLinks(command, () => '').trim();
}

const sameRecord = (a: RecordLink | null, b: RecordLink | null): boolean =>
  !!a && !!b && a.type === b.type && a.id === b.id;

/** A command about the record on screen, as a person reads it: by the name its page gave. Other text is unchanged. */
export function nameCommandRecord(text: string, page: StatedPageRecord | null): string {
  if (!page?.name) return text;
  const named = commandWithAddress(text);
  if (!named || !sameRecord(named.record, parseRecordHref(page.uri))) return text;
  return `${named.command} ${recordLinkMarkdown(named.record, page.name)}`;
}

/** A page's answers for a playbook, the page's own record named by the name its page gave, as a picked one is. */
export function nameAnswerRecords(
  answers: Record<string, string>,
  page: StatedPageRecord | null,
): Record<string, string> {
  const name = page?.name;
  const shown = parseRecordHref(page?.uri);
  if (!name || !shown) return answers;
  return Object.fromEntries(
    Object.entries(answers).map(([input, value]) => {
      const record = parseRecordHref(value.trim());
      return [input, record && sameRecord(record, shown) ? recordLinkMarkdown(record, name) : value];
    }),
  );
}

/**
 * The OpenFrame records a command names, attached to its message: the agent fills a playbook from the attached record,
 * never from the words after the command. One already attached (picked in the composer) is not repeated. They go
 * first, so a host that keeps only its first items keeps the record the playbook is filled from.
 */
export function withCommandRecords(
  command: string | undefined,
  attached: ChatContextItem[] | undefined,
): ChatContextItem[] | undefined {
  if (!command) return attached;
  const record = commandWithAddress(command)?.record;
  const named: ChatContextItem[] = [];
  for (const { type, id, label } of record ? [{ ...record, label: record.id }] : extractRecordLinks(command)) {
    const kind = openFrameRecordKindOf(type);
    const isIt = (item: ChatContextItem) => item.type === kind && item.id === id;
    if (kind && !named.some(isIt)) named.push(attached?.find(isIt) ?? { type: kind, id, label });
  }
  const items = [...named, ...(attached ?? []).filter(item => !named.includes(item))];
  return items.length > 0 ? items : attached;
}
