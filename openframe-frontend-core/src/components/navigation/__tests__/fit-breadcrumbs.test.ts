import { describe, expect, it } from 'vitest';
import { type CrumbFit, fitBreadcrumbs } from '../fit-breadcrumbs';

/** 10px a character, 4px a dot: "Kn.." is narrower than "Know". */
const measure = (text: string) => Array.from(text).reduce((sum, char) => sum + (char === '.' ? 4 : 10), 0);

const GAP = 8;
/** Two parents: two separators (10px each) and four gaps. */
const FIXED_TWO = 2 * 10 + 4 * GAP;

/** "Knowledge Base" (140px) / "Docs" (40px) / "Printer offline guide" (210px), with `budget` px for the labels. */
function trail(budget: number) {
  return fitBreadcrumbs(inputs(budget));
}

const full: CrumbFit = { kind: 'full' };
const text = (value: string): CrumbFit => ({ kind: 'text', text: value });

function clipWidth(fit: CrumbFit): number {
  if (fit.kind !== 'clip') throw new Error(`expected a clip, got ${JSON.stringify(fit)}`);
  return fit.width;
}

/** The page header's breadcrumb ladder (CU-17tkuw6dnq7, Figma `nav/dashboard-header` states). */
describe('fitBreadcrumbs', () => {
  it('draws every crumb whole when the trail fits', () => {
    expect(trail(390)).toEqual({ parents: [full, full], current: full, step: 0 });
  });

  it('1. shrinks the parents first, the current page whole, down to 4 letters', () => {
    const start = trail(389);
    expect(start.step).toBe(1);
    expect(clipWidth(start.parents[0])).toBeCloseTo(139, 1);
    // A label no longer than the floor stays whole.
    expect(start.parents[1]).toEqual(full);
    expect(start.current).toEqual(full);

    expect(trail(300)).toEqual({ parents: [text('Know…'), full], current: full, step: 1 });
  });

  it('1. takes the longest parent down to the next one, then both together', () => {
    const fit = (budget: number) =>
      fitBreadcrumbs({
        parents: ['Knowledge Base', 'Automation'],
        current: 'Run',
        available: budget + 30 + FIXED_TWO,
        gap: GAP,
        separator: '/',
        measure,
      });
    const equal = fit(200);
    expect(clipWidth(equal.parents[0])).toBeCloseTo(100, 1);
    expect(equal.parents[1]).toEqual(full);
    const together = fit(180);
    expect(clipWidth(together.parents[0])).toBeCloseTo(90, 1);
    expect(clipWidth(together.parents[1])).toBeCloseTo(90, 1);
  });

  it('2. then the current page, down to 10 characters', () => {
    const start = trail(299);
    expect(start.step).toBe(2);
    expect(start.parents).toEqual([text('Know…'), full]);
    expect(clipWidth(start.current)).toBeCloseTo(209, 1);

    expect(trail(200)).toEqual({ parents: [text('Know…'), full], current: text('Printer of…'), step: 2 });
  });

  it('3. then the parents, down to 3 letters', () => {
    const between = trail(199);
    expect(between.step).toBe(3);
    expect(clipWidth(between.parents[0])).toBeCloseTo(49, 1);
    expect(between.parents[1]).toEqual(full);
    expect(between.current).toEqual(text('Printer of…'));

    expect(trail(190)).toEqual({ parents: [text('Kno…'), full], current: text('Printer of…'), step: 3 });
  });

  it('4. then the current page, down to 5 characters', () => {
    const start = trail(189);
    expect(start.step).toBe(4);
    expect(start.parents).toEqual([text('Kno…'), full]);
    expect(clipWidth(start.current)).toBeCloseTo(109, 1);

    expect(trail(140)).toEqual({ parents: [text('Kno…'), full], current: text('Print…'), step: 4 });
  });

  it('5. then the parents become their first 2 letters + ".."', () => {
    expect(trail(139)).toEqual({ parents: [text('Kn..'), text('Do..')], current: text('Print…'), step: 5 });
  });

  // CU-17tkuw6egnh: below step 5 a trail of two parents folds the page's own parent, so the page keeps 5 characters.
  // The module never folds. One "…" (10px) stands for the folded run, with its separator and gaps (26px).
  it("6. past step 5 folds the page's own parent, never the module, the page at 5 characters", () => {
    const folded: CrumbFit = { kind: 'folded' };
    expect(trail(116).step).toBe(5);
    expect(trail(115)).toEqual({ parents: [text('Kn..'), folded], current: text('Print…'), step: 6 });
    expect(trail(98)).toEqual({ parents: [text('Kn..'), folded], current: text('Print…'), step: 6 });
  });

  it('6. with nothing left to fold the page shrinks to its first letter + "…", then is not drawn', () => {
    const narrow = trail(97);
    expect(narrow.parents).toEqual([text('Kn..'), { kind: 'folded' }]);
    expect(clipWidth(narrow.current)).toBeCloseTo(59, 1);
    // "Kn.." (28) + "…" (10) + two crumbs' separators and gaps (52) = 90 of the 52 + budget px.
    expect(trail(58).current).toEqual(text('P…'));
    expect(trail(57)).toEqual({ parents: [text('Kn..'), { kind: 'folded' }], current: { kind: 'hidden' }, step: 6 });
    expect(trail(0).current).toEqual({ kind: 'hidden' });
  });

  it('6. never folds a single parent, and leaves a trail without parents to its page alone', () => {
    const one = (available: number) =>
      fitBreadcrumbs({ parents: ['Scripts'], current: 'Run Script', available, gap: GAP, separator: '/', measure });
    // Step 5: "Sc.." (28) + 26 + "Run S…" (60) = 114.
    expect(one(114).step).toBe(5);
    expect(one(113)).toEqual({ parents: [text('Sc..')], current: { kind: 'clip', width: 59 }, step: 5 });
    expect(one(74).current).toEqual(text('R…'));
    expect(one(73)).toEqual({ parents: [text('Sc..')], current: { kind: 'hidden' }, step: 5 });
    const none = (available: number) =>
      fitBreadcrumbs({ parents: [], current: 'Run Script', available, gap: GAP, separator: '/', measure });
    expect(none(59)).toEqual({ parents: [], current: { kind: 'clip', width: 59 }, step: 5 });
    expect(none(19).current).toEqual({ kind: 'hidden' });
  });

  it('6. the squeezed column of CU-17tkuw6egnh: a 91px row draws "Sc.. / …", a 133px one "Sc.. / … / Run S…"', () => {
    // DM Sans Medium 16px, measured on QA; other labels 9px a character.
    const dmSans: Record<string, number> = {
      '/': 6.4,
      '…': 9.7,
      'Sc..': 25.6,
      'Li..': 19.5,
      'Run S…': 51.6,
      'Run Script': 77.7,
    };
    const fit = (row: number) =>
      fitBreadcrumbs({
        parents: ['Scripts', 'List pending macOS updates'],
        current: 'Run Script',
        available: row - 1,
        gap: GAP,
        separator: '/',
        measure: label => dmSans[label] ?? Array.from(label).length * 9,
      });
    // The module never folds: "Sc.." (25.6) + "…" (9.7) + two crumbs' "/" and gaps (44.8) leave 9.9px, under "R…".
    expect(fit(91)).toEqual({ parents: [text('Sc..'), { kind: 'folded' }], current: { kind: 'hidden' }, step: 6 });
    // 80.1 + "Run S…" (51.6) = 131.7.
    expect(fit(133)).toEqual({ parents: [text('Sc..'), { kind: 'folded' }], current: text('Run S…'), step: 6 });
  });

  it('runs the same ladder over six levels', () => {
    const fit = fitBreadcrumbs({
      parents: ['Knowledge Base', 'Engineering', 'Platform', 'Runbooks', 'Printers', 'Office'],
      current: 'Printer offline guide',
      available: 400,
      gap: GAP,
      separator: '/',
      measure,
    });
    expect(fit.step).toBe(5);
    expect(fit.parents).toEqual(['Kn..', 'En..', 'Pl..', 'Ru..', 'Pr..', 'Of..'].map(text));
    expect(fit.current).toEqual(text('Print…'));
  });

  it('cuts at the letters, without a space before the ellipsis', () => {
    const fit = fitBreadcrumbs({
      parents: ['Abc defgh'],
      current: 'Run',
      // "Abc…" (40px) + "Run" (30px), one separator, two gaps.
      available: 40 + 30 + 10 + 2 * GAP,
      gap: GAP,
      separator: '/',
      measure,
    });
    expect(fit.parents).toEqual([text('Abc…')]);
  });

  it('counts the px other items take (a loading bar)', () => {
    expect(trail(390).step).toBe(0);
    expect(fitBreadcrumbs({ ...inputs(390), reserved: 1 }).step).toBe(1);
  });

  it('with no parents only the current page shrinks', () => {
    const fit = fitBreadcrumbs({
      parents: [],
      current: 'Printer offline guide',
      available: 150,
      gap: GAP,
      separator: '/',
      measure,
    });
    expect(fit.parents).toEqual([]);
    expect(clipWidth(fit.current)).toBeCloseTo(150, 1);
  });
  describe('6. folds the middle parents into one "…" when the page would go below 5 characters (CU-17tkuw6e71m)', () => {
    const SEVEN = ['Knowledge Base', 'Engineering', 'Platform', 'Runbooks', 'Printers', 'Office', 'Floor 2'];
    const folded: CrumbFit = { kind: 'folded' };

    it('folds the outermost middle parents first, only as many as it takes', () => {
      // At step 5: seven "Xx.." (28px) + seven separators and 14 gaps (182px) + "Print…" (60px) = 438px.
      const fit = fitBreadcrumbs({
        parents: SEVEN,
        current: 'Printer offline guide',
        available: 400,
        gap: GAP,
        separator: '/',
        measure,
      });
      expect(fit.step).toBe(6);
      expect(fit.parents).toEqual([
        text('Kn..'),
        folded,
        folded,
        text('Ru..'),
        text('Pr..'),
        text('Of..'),
        text('Fl..'),
      ]);
      expect(fit.current).toEqual(text('Print…'));
    });

    it("with every middle parent folded folds the page's own parent, never the module (CU-17tkuw6egnh)", () => {
      const fit = (available: number) =>
        fitBreadcrumbs({
          parents: SEVEN,
          current: 'Printer offline guide',
          available,
          gap: GAP,
          separator: '/',
          measure,
        });
      // "…" + "Kn.." + "Fl..": 3 crumbs (78px) + 10 + 56 + "Print…" (60) = 204.
      expect(fit(204).parents[0]).toEqual(text('Kn..'));
      expect(fit(204).parents.slice(1, 6)).toEqual([folded, folded, folded, folded, folded]);
      // "Kn.." + "…": 2 crumbs (52px) + 28 + 10 + "Print…" (60) = 150.
      const own = fit(203);
      expect(own.parents).toEqual([text('Kn..'), folded, folded, folded, folded, folded, folded]);
      expect(own.current).toEqual(text('Print…'));
      expect(fit(150).current).toEqual(text('Print…'));
      expect(fit(149).current.kind).toBe('clip');
      expect(fit(110).current).toEqual(text('P…'));
      expect(fit(109).current).toEqual({ kind: 'hidden' });
      expect(fit(109).parents[0]).toEqual(text('Kn..'));
    });

    it('stays at step 5 while the page keeps its 5 characters', () => {
      const six = ['Knowledge Base', 'Engineering', 'Platform', 'Runbooks', 'Printers', 'Office'];
      expect(
        fitBreadcrumbs({
          parents: six,
          current: 'Printer offline guide',
          available: 400,
          gap: GAP,
          separator: '/',
          measure,
        }).step,
      ).toBe(5);
    });
  });
});

function inputs(budget: number) {
  return {
    parents: ['Knowledge Base', 'Docs'],
    current: 'Printer offline guide',
    available: budget + FIXED_TWO,
    gap: GAP,
    separator: '/',
    measure,
  };
}
