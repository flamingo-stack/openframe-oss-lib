/**
 * What a turn is doing before its first words: the named stages a server reports while it works, and the line a client
 * shows for each.
 *
 * A retrieval chat spends seconds before any text exists (searching, reading what it found). Each stage is reported as a
 * transient chunk (`chatProgressChunk`), held on the message being built and never stored. The chat shows the newest one
 * as its ONE working line, changed in place and gone when the first words arrive.
 *
 * A line says something this turn's reader could not have guessed: how many sources, which ones, how many results. A
 * stage with nothing like that to say ("understanding your question") is not a stage: the chat's own working mark is
 * already there. The stages are a FIXED vocabulary and the sources are named by the chat's own labels, never by model
 * text or a rewritten query, so a line is safe on a public chat. The wording lives here only (`chatProgressLabel`).
 *
 * Server-safe: no React, no browser APIs.
 */

import type { ChatProgressChunk } from './ui-chunks';

export const CHAT_PROGRESS_STAGES = ['searching', 'searching_again', 'reading'] as const;

export type ChatProgressStage = (typeof CHAT_PROGRESS_STAGES)[number];

export interface ChatProgress {
  stage: ChatProgressStage;
  /** How many of the thing the stage works on: sources searched, results read. */
  count?: number;
  /** The sources it works on, by the names the chat gives them, the most important first. */
  sources?: string[];
}

/** Sources a line names; the rest are counted. */
const NAMED_SOURCES = 2;

/** "Design Docs", "Design Docs and Product Releases", "Design Docs, Product Releases and 3 more". */
function namesOf(sources: readonly string[]): string {
  const named = sources.slice(0, NAMED_SOURCES);
  const more = sources.length - named.length;
  if (more > 0) return `${named.join(', ')} and ${more} more`;
  return named.join(' and ');
}

const counted = (count: number, one: string): string => `${count} ${count === 1 ? one : `${one}s`}`;

const PROGRESS_LABEL: Record<ChatProgressStage, (progress: ChatProgress) => string> = {
  searching: ({ count, sources }) => {
    if (sources?.length) return `Searching ${namesOf(sources)}`;
    return count ? `Searching ${counted(count, 'source')}` : 'Searching';
  },
  searching_again: () => 'Nothing close yet, searching more broadly',
  reading: ({ count, sources }) => {
    const results = count ? counted(count, 'result') : 'the results';
    return sources?.length ? `Reading ${results} from ${namesOf(sources)}` : `Reading ${results}`;
  },
};

/** The one line shown for a stage. Specific when the server gave a real count, never an invented one. */
export function chatProgressLabel(progress: ChatProgress): string {
  return PROGRESS_LABEL[progress.stage](progress);
}

/**
 * The chunk for a stage of one turn: `running` when it starts, `done` or `failed` when it ends. Transient: the client
 * holds it beside the message it is building, never stored. `turnId` keeps the stage's id unique to the turn.
 */
export function chatProgressChunk(
  progress: ChatProgress,
  state: 'running' | 'done' | 'failed',
  turnId: string,
): ChatProgressChunk {
  return {
    type: 'data-chat-progress',
    id: `${turnId}:${progress.stage}`,
    transient: true,
    data: {
      stage: progress.stage,
      ...(progress.count !== undefined ? { count: progress.count } : {}),
      ...(progress.sources?.length ? { sources: progress.sources } : {}),
      state,
    },
  };
}
