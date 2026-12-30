'use client';

/**
 * The command in the draft that takes a record (`/release-email `), so the composer can open the record picker for it.
 * The command's own row (`recordSource`) says whether it takes one; a command written by a link or pasted is looked up
 * by its name, once. A group command (`/devices`) takes one of its playbooks first; once one is written and followed by
 * a space (`/devices disk-scan `), the record that playbook works on is asked for next, as `/devices disk-scan <device>`.
 */

import { useEffect, useMemo, useRef, useState } from 'react';
import { type ChatPlaybookOption, PLAYBOOK_GROUP_SOURCE, readPlaybookCommand } from '../../../chat-protocol/playbook';
import { extractRecordLinks } from '../../../chat-protocol/record-link';
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { RECORD_SEARCH_DEBOUNCE_MS } from '../context-items-search';
import type { SlashCommandSummary, SlashCommandsProp } from '../types/component.types';
import { type CommandArgument, readCommandArgument } from '../utils/command-argument';
import { searchPlaybookRecords } from './use-playbook-records';

export interface RecordCommand {
  command: SlashCommandSummary;
  /** What is looked for so far: the words typed after it, without the command's own form (`display "…"`). */
  typed: string;
  /** The form those words are written in, which a picked record keeps. */
  form: CommandArgument['form'];
}

const NO_ACTIONS: Pick<SlashCommandSummary, 'actions'> = { actions: [] };

export function useRecordCommand(
  draft: string,
  slashCommands: SlashCommandsProp | undefined,
  /** The commands the `/` list has shown: one of them opens its picker at once, as the list closes. */
  listed?: ReadonlyMap<string, SlashCommandSummary>,
): { open: RecordCommand | null; dismiss: () => void; reopen: () => void } {
  const fetchCommands = slashCommands?.fetchCommands;
  const written = useMemo(() => readPlaybookCommand(draft), [draft]);
  // A space after the name is what asks for the record.
  const name = written?.typed == null ? null : written.name;
  const typed = written?.typed?.trim() ?? '';
  const [lookedUp, setLookedUp] = useState<SlashCommandSummary | null>(null);
  const listedCommand = name === null ? undefined : listed?.get(name);
  const command = listedCommand ?? lookedUp;
  /** Closed for this command: what is typed stays text until another command is written. */
  const [dismissed, setDismissed] = useState<string | null>(null);
  if (name === null && dismissed !== null) setDismissed(null);
  /** The commands found so far. One not found is looked up again: the list answers a failed read the same way. */
  const rowsRef = useRef(new Map<string, SlashCommandSummary>());

  useEffect(() => {
    if (name === null || listedCommand || !fetchCommands) return undefined;
    const ctrl = new AbortController();
    const read = async () => {
      const known = rowsRef.current;
      if (!known.has(name)) {
        const rows = await fetchCommands(name, ctrl.signal);
        const found = rows.find(row => row.id === name);
        if (found) known.set(name, found);
      }
      if (!ctrl.signal.aborted) setLookedUp(known.get(name) ?? null);
    };
    read().catch((err: unknown) => {
      if ((err as Error)?.name !== 'AbortError') console.warn('[chat] command lookup failed:', err);
    });
    return () => ctrl.abort();
  }, [name, listedCommand, fetchCommands]);

  // A playbook written after its group, then a space: what it takes next, looked up once by its name.
  const isGroup = command !== null && command.id === name && command.recordSource === PLAYBOOK_GROUP_SOURCE;
  const member = isGroup ? /^(\S+)\s+([\s\S]*)$/.exec(written?.typed ?? '') : null;
  const memberName = member?.[1] ?? null;
  const takes = useMemberTakes(name, memberName);
  const argument = readCommandArgument(command ?? NO_ACTIONS, typed);
  const target: RecordCommand | null =
    command === null || command.id !== name
      ? null
      : memberName !== null
        ? takes
          ? {
              command: { ...command, id: `${name} ${memberName}`, recordSource: takes.source, recordType: takes.noun },
              typed: member?.[2]?.trim() ?? '',
              form: 'words',
            }
          : null
        : command.recordSource
          ? { command, typed: argument.query, form: argument.form }
          : null;

  const targetId = target?.command.id ?? null;
  const dismiss = () => setDismissed(targetId);
  // A record already picked is its link: there is nothing left to choose.
  const open = target !== null && dismissed !== target.command.id && extractRecordLinks(target.typed).length === 0;
  /** The focus came back to the composer: a picker closed before opens again. */
  const reopen = () => setDismissed(null);
  return { open: open ? target : null, dismiss, reopen };
}

/** What a group's playbook takes next (`device`), from the group's own list; null while unknown or when it takes none.
 *  Asked once per name, after typing rests (the record searches' own wait): each answer is kept for the composer's life,
 *  a failed lookup is not, so the name is asked again. */
function useMemberTakes(group: string | null, member: string | null): ChatPlaybookOption['takes'] | null {
  const runtime = useChatRuntime();
  const [answers, setAnswers] = useState<ReadonlyMap<string, ChatPlaybookOption['takes'] | null>>(() => new Map());
  const key = group && member ? `${group} ${member}` : null;
  const known = key !== null && answers.has(key);
  useEffect(() => {
    if (!group || !member || !key || known) return undefined;
    const ctrl = new AbortController();
    const wait = setTimeout(() => {
      searchPlaybookRecords(runtime, {
        command: group,
        source: PLAYBOOK_GROUP_SOURCE,
        query: member,
        signal: ctrl.signal,
      })
        .then(page => {
          if (ctrl.signal.aborted || page === null) return;
          const takes = page.options.find(option => option.value === member)?.takes ?? null;
          setAnswers(held => new Map(held).set(key, takes));
        })
        .catch((err: unknown) => {
          if ((err as Error)?.name !== 'AbortError') console.warn('[chat] playbook lookup failed:', err);
        });
    }, RECORD_SEARCH_DEBOUNCE_MS);
    return () => {
      clearTimeout(wait);
      ctrl.abort();
    };
  }, [runtime, group, member, key, known]);
  return key ? (answers.get(key) ?? null) : null;
}
