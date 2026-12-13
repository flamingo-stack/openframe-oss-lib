'use client';

/**
 * The records offered while one is typed after a command in the composer. The command's own row (`recordSource`) says
 * whether it takes one; a command written by a link or pasted is looked up by its name, once.
 */

import { useEffect, useMemo, useRef, useState } from 'react';
import type { ChatPlaybookOption } from '../../../chat-protocol/playbook';
import { extractRecordLinks } from '../../../chat-protocol/record-link';
import type { SlashCommandSummary, SlashCommandsProp } from '../types/component.types';

const SEARCH_DEBOUNCE_MS = 200;
/** A command, a space, then the record. The whole text after the command is the record. */
const COMMAND_WITH_RECORD = /^\/([a-z][a-z0-9-]*)\s+([\s\S]*)$/;

export interface CommandRecords {
  /** The command in the draft, when it takes a record. */
  command: SlashCommandSummary | null;
  records: readonly ChatPlaybookOption[];
  /** Stop offering for this draft: one was picked, or the person closed the list. */
  dismiss: (draft: string) => void;
}

const NONE: CommandRecords['records'] = [];

export function useCommandRecords(draft: string, slashCommands: SlashCommandsProp | undefined): CommandRecords {
  const searchRecords = slashCommands?.searchRecords;
  const fetchCommands = slashCommands?.fetchCommands;
  const match = useMemo(() => (searchRecords ? draft.match(COMMAND_WITH_RECORD) : null), [draft, searchRecords]);
  const name = match?.[1] ?? null;
  const typed = match?.[2].trim() ?? '';
  const [dismissed, setDismissed] = useState<string | null>(null);
  const [found, setFound] = useState<{
    draft: string;
    command: SlashCommandSummary;
    records: readonly ChatPlaybookOption[];
  } | null>(null);
  /** Each command looked up once: its row, or null for a name the chat does not have. */
  const commandsRef = useRef(new Map<string, SlashCommandSummary | null>());

  // A record already picked is its link: there is nothing left to search.
  const open = name !== null && dismissed !== draft && extractRecordLinks(typed).length === 0;
  useEffect(() => {
    if (!open || name === null || !searchRecords || !fetchCommands) return undefined;
    const ctrl = new AbortController();
    const run = async () => {
      const known = commandsRef.current;
      if (!known.has(name)) {
        const rows = await fetchCommands(name, ctrl.signal);
        known.set(name, rows.find(row => row.id === name) ?? null);
      }
      const command = known.get(name);
      if (!command?.recordSource || ctrl.signal.aborted) return;
      const records = await searchRecords(command, typed, ctrl.signal);
      if (!ctrl.signal.aborted) setFound({ draft, command, records });
    };
    const handle = setTimeout(() => {
      run().catch((err: unknown) => {
        if ((err as Error)?.name !== 'AbortError') console.warn('[chat] record suggestions failed:', err);
      });
    }, SEARCH_DEBOUNCE_MS);
    return () => {
      clearTimeout(handle);
      ctrl.abort();
    };
  }, [open, name, typed, draft, searchRecords, fetchCommands]);

  // While the next answer is read the last one stays, as long as it is the same command's.
  const current = open && found?.command.id === name ? found : null;
  return { command: current?.command ?? null, records: current?.records ?? NONE, dismiss: setDismissed };
}
