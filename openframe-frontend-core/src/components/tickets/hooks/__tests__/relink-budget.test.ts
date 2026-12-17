import { describe, expect, it } from 'vitest';
import { nextRelink, type RelinkBudget } from '../relink-budget';

const unlinked = (...ids: string[]) => new Set(ids);

// Feeds one result per entry (results 1, 2, …) and returns the wait each result schedules.
function delays(...results: ReadonlySet<string>[]) {
  let budget: RelinkBudget | undefined;
  return results.map((files, index) => {
    const next = nextRelink(budget, files, index + 1);
    budget = next?.budget;
    return next?.delay;
  });
}

describe('nextRelink', () => {
  it('waits 2, 4 and 8 s while a file has no link, then stops', () => {
    expect(delays(unlinked('a'), unlinked('a'), unlinked('a'), unlinked('a'), unlinked('a'))).toEqual([
      2_000,
      4_000,
      8_000,
      undefined,
      undefined,
    ]);
  });

  it('drops the budget once every file has its link', () => {
    expect(nextRelink(undefined, unlinked(), 1)).toBeUndefined();
    expect(delays(unlinked('a'), unlinked(), unlinked('a'))).toEqual([2_000, undefined, 2_000]);
  });

  it('starts over for a file not seen without a link before, during a run and after it', () => {
    expect(
      delays(
        unlinked('a'),
        unlinked('a'),
        unlinked('a', 'b'),
        unlinked('a', 'b'),
        unlinked('a', 'b'),
        unlinked('a', 'b'),
      ),
    ).toEqual([2_000, 4_000, 2_000, 4_000, 8_000, undefined]);
    expect(delays(unlinked('a'), unlinked('a'), unlinked('a'), unlinked('a'), unlinked('a', 'b'))).toEqual([
      2_000,
      4_000,
      8_000,
      undefined,
      2_000,
    ]);
  });

  it('does not start over for a file that lost its link again during the run, its last read included', () => {
    expect(delays(unlinked('a', 'b'), unlinked('a'), unlinked('a', 'b'))).toEqual([2_000, 4_000, 8_000]);
    expect(delays(unlinked('a', 'b'), unlinked('a'), unlinked('a'), unlinked('a', 'b'))).toEqual([
      2_000,
      4_000,
      8_000,
      undefined,
    ]);
  });

  it('does not start over after the run for a file that lost its link again during it', () => {
    expect(
      delays(unlinked('a', 'b'), unlinked('a'), unlinked('a', 'b'), unlinked('a', 'b'), unlinked('a', 'b')),
    ).toEqual([2_000, 4_000, 8_000, undefined, undefined]);
  });

  it('starts over for a file that lost its link again after the run was over', () => {
    expect(delays(unlinked('a', 'b'), unlinked('a'), unlinked('a'), unlinked('a'), unlinked('a', 'b'))).toEqual([
      2_000,
      4_000,
      8_000,
      undefined,
      2_000,
    ]);
  });

  it('picks the wait from the result count it is given, not from how often it is called', () => {
    const first = nextRelink(undefined, unlinked('a'), 1);
    expect(nextRelink(first?.budget, unlinked('a'), 3)?.delay).toBe(8_000);
  });

  it('gives the same answer for the same result twice, as two open drawers pass it', () => {
    const first = nextRelink(undefined, unlinked('a'), 1);
    const restarted = nextRelink(first?.budget, unlinked('a', 'b'), 2);
    expect(nextRelink(restarted?.budget, unlinked('a', 'b'), 2)).toEqual(restarted);
  });

  it('leaves the budget it was given as it was', () => {
    const first = nextRelink(undefined, unlinked('a'), 1);
    nextRelink(first?.budget, unlinked('b'), 2);
    expect(first?.budget).toEqual({ files: new Map([['a', false]]), since: 1 });
  });
});
