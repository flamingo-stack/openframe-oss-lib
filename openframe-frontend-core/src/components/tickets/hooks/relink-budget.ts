const RELINK_DELAYS_MS = [2_000, 4_000, 8_000];

export interface RelinkBudget {
  /** Each file seen without a link, and whether a read brought its link since. */
  readonly files: ReadonlyMap<string, boolean>;
  /** The query's result count when the re-reads last started. */
  readonly since: number;
}

/**
 * The budget after a result of the ticket's timeline, and the wait before the next re-read (`undefined` once the run is
 * over), or `undefined` when every file has its link. `results` counts the query's results, failed reads included; the
 * rules are on `scheduleRelink` in `use-ticket-engagements.ts`.
 */
export function nextRelink(
  budget: RelinkBudget | undefined,
  unlinked: ReadonlySet<string>,
  results: number,
): { budget: RelinkBudget; delay: number | undefined } | undefined {
  if (unlinked.size === 0) return undefined;
  const previous = budget ?? { files: new Map<string, boolean>(), since: results };
  const runOver = results - previous.since > RELINK_DELAYS_MS.length;
  const startsOver = [...unlinked].some(file => {
    const linkedSince = previous.files.get(file);
    return linkedSince === undefined || (runOver && linkedSince);
  });
  const files = new Map<string, boolean>();
  for (const file of previous.files.keys()) files.set(file, !unlinked.has(file));
  for (const file of unlinked) files.set(file, false);
  const since = startsOver ? results : previous.since;
  return { budget: { files, since }, delay: RELINK_DELAYS_MS[results - since] };
}
