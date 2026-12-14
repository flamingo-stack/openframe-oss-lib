'use client';

/**
 * The command in the draft that takes a record (`/release-email `), so the composer can open the record picker for it.
 * The command's own row (`recordSource`) says whether it takes one; a command written by a link or pasted is looked up
 * by its name, once.
 */

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { extractRecordLinks } from '../../../chat-protocol/record-link';
import type { SlashCommandSummary, SlashCommandsProp } from '../types/component.types';

/** A command, a space, then the record. The whole text after the command is the record. */
const COMMAND_WITH_RECORD = /^\/([a-z][a-z0-9-]*)\s([\s\S]*)$/;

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
  const match = useMemo(() => draft.match(COMMAND_WITH_RECORD), [draft]);
  const name = match?.[1] ?? null;
  const typed = match?.[2].trim() ?? '';
  const [command, setCommand] = useState<SlashCommandSummary | null>(null);
  /** Closed for this command: what is typed stays text until another command is written. */
  const [dismissed, setDismissed] = useState<string | null>(null);
  if (name === null && dismissed !== null) setDismissed(null);
  /** Each command looked up once: its row, or null for a name the chat does not have. */
  const rowsRef = useRef(new Map<string, SlashCommandSummary | null>());

  useEffect(() => {
    if (name === null || !fetchCommands) return undefined;
    const ctrl = new AbortController();
    const read = async () => {
      const known = rowsRef.current;
      if (!known.has(name)) {
        const rows = await fetchCommands(name, ctrl.signal);
        known.set(name, rows.find(row => row.id === name) ?? null);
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
