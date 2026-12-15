/**
 * The page header's breadcrumb ladder (CU-17tkuw6dnq7, Figma open-design-system `nav/dashboard-header` and its
 * "states" frame): how wide each crumb may be when the trail does not fit its row. The spec counts letters; the
 * widths here are px, measured in the trail's own font:
 *
 *   1. the longest parent shrinks first until the parents are equal, then all of them together, down to 4 letters;
 *   2. the current page, down to 10 characters;
 *   3. the parents, down to 3 letters;
 *   4. the current page, down to 5 characters;
 *   5. the parents become their first 2 letters + "..";
 *   6. when the current page would still go below 5 characters, the parents fold into one "…" crumb until it does
 *      not: the middle parents first, the outermost first (CU-17tkuw6e71m, a deep Knowledge Base folder), then the
 *      first parent (the module), then the page's own parent (CU-17tkuw6egnh, a squeezed column). The parents
 *      still drawn keep step 5's width.
 *
 * With every parent folded the current page shrinks under its own ellipsis down to its first letter + "…"; in a
 * row narrower still it is not drawn, and the trail ends in the "…" crumb, never in a separator. The order of the
 * crumbs never changes, and the first crumb stays where it is until the module folds into the "…".
 */

/** The width, in px, of a text drawn in the trail's font. */
export type TextMeasurer = (text: string) => number;

/** How one crumb is drawn. */
export type CrumbFit =
  /** Its whole label. */
  | { kind: 'full' }
  /** Its label under an ellipsis, at most `width` px wide (between two ladder floors). */
  | { kind: 'clip'; width: number }
  /** Exactly `text`: a ladder floor ("Know…", "Printer of…", "Kn.."). */
  | { kind: 'text'; text: string }
  /** Step 6: folded into the trail's one "…" crumb, not drawn on its own. */
  | { kind: 'folded' }
  /** The current page only: not drawn, the row too narrow even for its first letter + "…" (step 6). */
  | { kind: 'hidden' };

export interface BreadcrumbFit {
  parents: CrumbFit[];
  current: CrumbFit;
  /** The ladder step the trail is on: 0 when everything fits. */
  step: 0 | 1 | 2 | 3 | 4 | 5 | 6;
}

export interface FitBreadcrumbsInput {
  /** The parents' labels, outermost first. */
  parents: readonly string[];
  /** The current page's label. */
  current: string;
  /** The px the whole trail may take. */
  available: number;
  /** The px between two items of the trail (a crumb and a separator). */
  gap: number;
  /** The separator drawn between two crumbs. */
  separator: string;
  /** Px already taken inside the trail by items outside the ladder (a parent's loading bar). */
  reserved?: number;
  measure: TextMeasurer;
}

export const CRUMB_ELLIPSIS = '…';
/** The crumb that stands for the parents folded at step 6, drawn in the trail's font. */
export const CRUMB_FOLDED = '…';
/** The suffix of a parent at the last step: its first 2 letters + "..". */
export const CRUMB_LAST_STEP_SUFFIX = '..';

/** The ladder's floors, in letters. */
export const CRUMB_LADDER = {
  parentsFirst: 4,
  currentFirst: 10,
  parentsSecond: 3,
  currentSecond: 5,
  parentsLast: 2,
  /** With every parent folded: the current page's first letter + "…", then not drawn. */
  currentLast: 1,
} as const;

const FOLDED: CrumbFit = { kind: 'folded' };
const HIDDEN: CrumbFit = { kind: 'hidden' };

/** Px below which two widths are the same. */
const EPSILON = 0.01;

interface Floor {
  width: number;
  /** The text drawn at the floor; null when the label is short enough to stay whole. */
  text: string | null;
}

/** A label cut to its first `letters` characters + `suffix`, or whole when that would not be narrower. */
function floorOf(label: string, full: number, letters: number, suffix: string, measure: TextMeasurer): Floor {
  const chars = Array.from(label);
  if (chars.length <= letters) return { width: full, text: null };
  const text = `${chars.slice(0, letters).join('').trimEnd()}${suffix}`;
  const width = measure(text);
  return width < full ? { width, text } : { width: full, text: null };
}

/** A parent's full width and its three floors. */
interface Level {
  full: number;
  /** Step 1's floor: 4 letters + "…". */
  first: Floor;
  /** Step 3's floor: 3 letters + "…". */
  second: Floor;
  /** Step 5: 2 letters + "..". */
  last: Floor;
}

/**
 * The widest cap `L` for which `sum(clamp(L, low_i, high_i)) <= budget`; `null` when even every parent at its `low`
 * does not fit. Bisection: px precision is enough.
 */
function capFor(bounds: readonly (readonly [low: number, high: number])[], budget: number): number | null {
  const total = (cap: number) => bounds.reduce((sum, [low, high]) => sum + Math.max(low, Math.min(high, cap)), 0);
  if (total(0) > budget) return null;
  let lo = 0;
  let hi = Math.max(0, ...bounds.map(([, high]) => high));
  if (total(hi) <= budget) return hi;
  for (let i = 0; i < 40 && hi - lo > EPSILON; i++) {
    const mid = (lo + hi) / 2;
    if (total(mid) <= budget) lo = mid;
    else hi = mid;
  }
  return lo;
}

/**
 * A parent between two floors (`upper` is the step's start, `lower` its end): whole, at either floor (its exact
 * text) or clipped in between.
 */
function parentFit(width: number, full: number, upper: Floor | null, lower: Floor): CrumbFit {
  if (width >= full - EPSILON) return { kind: 'full' };
  if (lower.text !== null && width <= lower.width + EPSILON) return { kind: 'text', text: lower.text };
  if (upper && upper.text !== null && width >= upper.width - EPSILON) return { kind: 'text', text: upper.text };
  return { kind: 'clip', width };
}

/** The current page, capped at `cap` px; at its floor it is the floor's exact text. */
function currentFit(cap: number, full: number, floor: Floor | null): CrumbFit {
  if (cap >= full) return { kind: 'full' };
  if (floor && floor.text !== null && Math.abs(cap - floor.width) < EPSILON) return { kind: 'text', text: floor.text };
  return { kind: 'clip', width: Math.max(0, cap) };
}

/** Where the trail sits on the ladder for the px it has. */
export function fitBreadcrumbs({
  parents,
  current,
  available,
  gap,
  separator,
  reserved = 0,
  measure,
}: FitBreadcrumbsInput): BreadcrumbFit {
  const count = parents.length;
  // Between `count` parents and the current page: `count` separators and `2 * count` gaps.
  const fixed = count * measure(separator) + 2 * count * gap + reserved;
  const budget = available - fixed;
  const levels: Level[] = parents.map(label => {
    const full = measure(label);
    return {
      full,
      first: floorOf(label, full, CRUMB_LADDER.parentsFirst, CRUMB_ELLIPSIS, measure),
      second: floorOf(label, full, CRUMB_LADDER.parentsSecond, CRUMB_ELLIPSIS, measure),
      last: floorOf(label, full, CRUMB_LADDER.parentsLast, CRUMB_LAST_STEP_SUFFIX, measure),
    };
  });
  const fullCurrent = measure(current);
  const whole = (): CrumbFit => ({ kind: 'full' });
  const sum = (pick: (level: Level) => number) => levels.reduce((total, level) => total + pick(level), 0);

  if (sum(level => level.full) + fullCurrent <= budget) {
    return { parents: levels.map(whole), current: whole(), step: 0 };
  }

  const current10 = floorOf(current, fullCurrent, CRUMB_LADDER.currentFirst, CRUMB_ELLIPSIS, measure);
  const current5 = floorOf(current, fullCurrent, CRUMB_LADDER.currentSecond, CRUMB_ELLIPSIS, measure);
  const atFloor = (pick: (level: Level) => Floor) =>
    levels.map(level => parentFit(pick(level).width, level.full, null, pick(level)));

  // 1. The parents, longest first, down to 4 letters; the current page whole.
  const cap1 = capFor(
    levels.map(level => [level.first.width, level.full] as const),
    budget - fullCurrent,
  );
  if (cap1 !== null) {
    return {
      parents: levels.map(level =>
        parentFit(Math.max(level.first.width, Math.min(level.full, cap1)), level.full, null, level.first),
      ),
      current: whole(),
      step: 1,
    };
  }

  // 2. The parents at 4 letters; the current page down to 10 characters.
  const room2 = budget - sum(level => level.first.width);
  if (room2 >= current10.width) {
    return { parents: atFloor(level => level.first), current: currentFit(room2, fullCurrent, current10), step: 2 };
  }

  // 3. The current page at 10 characters; the parents down to 3 letters, together.
  const cap3 = capFor(
    levels.map(level => [level.second.width, level.first.width] as const),
    budget - current10.width,
  );
  if (cap3 !== null) {
    return {
      parents: levels.map(level =>
        parentFit(
          Math.max(level.second.width, Math.min(level.first.width, cap3)),
          level.full,
          level.first,
          level.second,
        ),
      ),
      current: currentFit(current10.width, fullCurrent, current10),
      step: 3,
    };
  }

  // 4. The parents at 3 letters; the current page down to 5 characters.
  const room4 = budget - sum(level => level.second.width);
  if (room4 >= current5.width) {
    return { parents: atFloor(level => level.second), current: currentFit(room4, fullCurrent, current5), step: 4 };
  }

  // 5. The parents at 2 letters + ".."; the current page at 5 characters.
  const room5 = budget - sum(level => level.last.width);
  if (room5 >= current5.width) {
    return {
      parents: atFloor(level => level.last),
      current: currentFit(current5.width, fullCurrent, current5),
      step: 5,
    };
  }

  // 6. The parents fold into one "…" crumb, in `foldOrder`, until the current page keeps 5 characters; the ones
  // still drawn stay at step 5's width. With every parent folded the current page shrinks under its own ellipsis to
  // its first letter + "…", then is not drawn.
  const perCrumb = measure(separator) + 2 * gap;
  const foldedWidth = measure(CRUMB_FOLDED);
  const roomWith = (folded: ReadonlySet<number>) => {
    // The parents still drawn and, with any folded, the "…" crumb: each with its separator and gaps.
    const shown = levels.reduce((total, level, i) => (folded.has(i) ? total : total + level.last.width), 0);
    const crumbs = count - folded.size + (folded.size > 0 ? 1 : 0);
    return available - reserved - crumbs * perCrumb - (folded.size > 0 ? foldedWidth : 0) - shown;
  };
  const order = foldOrder(count);
  let folded = new Set<number>();
  let room = room5;
  while (folded.size < order.length && room < current5.width) {
    folded = new Set(order.slice(0, folded.size + 1));
    room = roomWith(folded);
  }
  return {
    parents: levels.map((level, i) =>
      folded.has(i) ? FOLDED : parentFit(level.last.width, level.full, null, level.last),
    ),
    current: shrunkCurrent(room, current, fullCurrent, current5, measure),
    step: folded.size > 0 ? 6 : 5,
  };
}

/**
 * The order parents fold in at step 6: the middle ones, the outermost first, then the first (the module), then the
 * page's own. Folded parents are always one run from the start or from the second parent: one "…" crumb.
 */
function foldOrder(count: number): number[] {
  if (count === 0) return [];
  if (count === 1) return [0];
  const middle = Array.from({ length: count - 2 }, (_, i) => i + 1);
  return [...middle, 0, count - 1];
}

/** The current page at step 6 with `room` px: its 5-character floor, then shrinking to its first letter, then not drawn. */
function shrunkCurrent(
  room: number,
  current: string,
  fullCurrent: number,
  current5: Floor,
  measure: TextMeasurer,
): CrumbFit {
  if (room >= current5.width) return currentFit(current5.width, fullCurrent, current5);
  const current1 = floorOf(current, fullCurrent, CRUMB_LADDER.currentLast, CRUMB_ELLIPSIS, measure);
  if (room < current1.width - EPSILON) return HIDDEN;
  return currentFit(Math.max(room, current1.width), fullCurrent, current1);
}
