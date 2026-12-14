'use client';

/**
 * The command in the draft that takes a record (`/release-email `), so the composer can open the record picker for it.
 * The command's own row (`recordSource`) says whether it takes one; a command written by a link or pasted is looked up
 * by its name, once.
 */

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { readPlaybookCommand } from '../../../chat-protocol/playbook';
import { extractRecordLinks } from '../../../chat-protocol/record-link';
import type { SlashCommandSummary, SlashCommandsProp } from '../types/component.types';

export interface RecordCommand {
  command: SlashCommandSummary;
  /** What is typed after it so far. */
  typed: string;
}

export function useRecordCommand(
  draft: string,
  slashCommands: SlashCommandsProp | undefined,
): { open: RecordCommand | null; dismiss: () => void } {
  const fetchCommands = slashCommands?.fetchCommands;
  const written = useMemo(() => readPlaybookCommand(draft), [draft]);
  // A space after the name is what asks for the record.
  const name = written?.typed == null ? null : written.name;
  const typed = written?.typed?.trim() ?? '';
  const [command, setCommand] = useState<SlashCommandSummary | null>(null);
  /** Closed for this command: what is typed stays text until another command is written. */
  const [dismissed, setDismissed] = useState<string | null>(null);
  if (name === null && dismissed !== null) setDismissed(null);
  /** The commands found so far. One not found is looked up again: the list answers a failed read the same way. */
  const rowsRef = useRef(new Map<string, SlashCommandSummary>());

  useEffect(() => {
    if (name === null || !fetchCommands) return undefined;
    const ctrl = new AbortController();
    const read = async () => {
      const known = rowsRef.current;
      if (!known.has(name)) {
        const rows = await fetchCommands(name, ctrl.signal);
        const found = rows.find(row => row.id === name);
        if (found) known.set(name, found);
      }
      if (!ctrl.signal.aborted) setCommand(known.get(name) ?? null);
    };
    read().catch((err: unknown) => {
      if ((err as Error)?.name !== 'AbortError') console.warn('[chat] command lookup failed:', err);
    });
    return () => ctrl.abort();
  }, [name, fetchCommands]);

  const dismiss = useCallback(() => setDismissed(name), [name]);
  // A record already picked is its link: there is nothing left to choose.
  const open =
    command !== null &&
    command.id === name &&
    !!command.recordSource &&
    dismissed !== name &&
    extractRecordLinks(typed).length === 0;
  return { open: open ? { command, typed } : null, dismiss };
}
