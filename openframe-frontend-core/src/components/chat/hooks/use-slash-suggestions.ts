'use client';

/**
 * The `/` list of a draft: the commands found for what is typed after the slash, in the order drawn (best match, then
 * sections), and the highlighted row. The rows are arranged here from the LIVE draft, once, and both the list and the
 * keys read them: the list draws `rows`, Enter takes `rows[highlightedIdx]`. Arranged in two places (the fetch and the
 * list), the row drawn as highlighted and the one Enter took could differ while a fetch was still on its way.
 */

import { type Dispatch, type SetStateAction, useCallback, useEffect, useMemo, useState } from 'react';
import { PLAYBOOK_NAME_PATTERN } from '../../../chat-protocol/playbook-name';
import { type ArrangedSlashCommand, arrangeSlashCommands } from '../../../chat-protocol/slash-command-sections';
import type { SlashCommandSummary, SlashCommandsProp } from '../types/component.types';

/** A command being typed: a slash and the start of a playbook's name (`PLAYBOOK_NAME_PATTERN`, the one rule). */
const SLASH_INPUT_TRIGGER = new RegExp(`^/(${PLAYBOOK_NAME_PATTERN})?$`);

/** How long typing rests before the commands are asked for. */
const FETCH_DELAY_MS = 150;

export interface SlashSuggestions {
  /** What is typed after the slash, or null when the draft is not a command being typed. */
  prefix: string | null;
  /** The rows as drawn. */
  rows: ArrangedSlashCommand<SlashCommandSummary>[];
  /** Every command listed so far, by its name: one written after it was listed is known without asking again. */
  listed: ReadonlyMap<string, SlashCommandSummary>;
  highlightedIdx: number;
  setHighlightedIdx: Dispatch<SetStateAction<number>>;
  /** Empties the list (a command was taken). */
  clear: () => void;
}

export function useSlashSuggestions(draft: string, slashCommands: SlashCommandsProp | undefined): SlashSuggestions {
  const match = useMemo(() => (slashCommands ? draft.match(SLASH_INPUT_TRIGGER) : null), [draft, slashCommands]);
  const prefix = match ? (match[1] ?? '') : null;
  const [found, setFound] = useState<SlashCommandSummary[]>([]);
  const [listed, setListed] = useState<SlashSuggestions['listed']>(() => new Map());
  const [highlightedIdx, setHighlightedIdx] = useState(0);
  // No command typed any more: what was found goes, so the next `/` starts from an empty list.
  if (prefix === null && found.length > 0) setFound([]);

  useEffect(() => {
    if (prefix == null || !slashCommands) return undefined;
    let cancelled = false;
    const ctrl = new AbortController();
    // Named async function rather than an async timer callback: `setTimeout`
    // discards its callback's return value, so a rejection would escape as an
    // unhandled one instead of reaching the handler on the call site below.
    const runFetch = async () => {
      try {
        const next = await slashCommands.fetchCommands(prefix, ctrl.signal);
        if (!cancelled) {
          setFound(next);
          setListed(held => new Map([...held, ...next.map(command => [command.id, command] as const)]));
          setHighlightedIdx(0);
        }
      } catch (err) {
        if (!cancelled && (err as Error)?.name !== 'AbortError') {
          console.warn('[chat-input] slash-command fetch failed:', err);
        }
      }
    };
    const handle = setTimeout(() => {
      runFetch().catch((err: unknown) => {
        console.warn('[chat-input] slash-command fetch threw unexpectedly:', err);
      });
    }, FETCH_DELAY_MS);
    return () => {
      cancelled = true;
      ctrl.abort();
      clearTimeout(handle);
    };
  }, [prefix, slashCommands]);

  const rows = useMemo(() => (prefix === null ? [] : arrangeSlashCommands(found, prefix)), [found, prefix]);
  const clear = useCallback(() => setFound([]), []);
  return { prefix, rows, listed, highlightedIdx, setHighlightedIdx, clear };
}
