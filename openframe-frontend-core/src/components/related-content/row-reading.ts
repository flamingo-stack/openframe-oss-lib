/**
 * Row reading: the ONE place the rail inspects a runtime row, for every decoder of the card registry.
 */

/**
 * View an unvalidated row as a keyed bag. This claims nothing about the row's
 * SHAPE — every read below still checks the value's type — it only says "this
 * is an object I may look keys up on". A non-object row (null, a string, a
 * number) collapses to `{}`, so every decoder degrades to its defaults instead
 * of throwing.
 */
export function asRecord(value: unknown): Record<string, unknown> {
  return typeof value === 'object' && value !== null ? (value as Record<string, unknown>) : {};
}

/** A STRING field, or `undefined` when missing or wrong-typed. */
export function rowString(row: unknown, key: string): string | undefined {
  const value = asRecord(row)[key];
  return typeof value === 'string' ? value : undefined;
}

export function str(row: Record<string, unknown>, key: string): string {
  const value = row[key];
  return typeof value === 'string' ? value : '';
}

export function strOrNull(row: Record<string, unknown>, key: string): string | null {
  const value = row[key];
  return typeof value === 'string' ? value : null;
}

export function numOrNull(row: Record<string, unknown>, key: string): number | null {
  const value = row[key];
  return typeof value === 'number' ? value : null;
}

/** `Array.isArray` narrows `unknown` to `any[]`; annotating the result keeps
 *  the elements `unknown` so nothing downstream inherits `any`. Same guard the
 *  shared `extractItems` normalizer uses. */
export function arrayOf(value: unknown): unknown[] {
  const list: unknown[] = Array.isArray(value) ? value : [];
  return list;
}

export function stringList(value: unknown): string[] {
  return arrayOf(value).filter((entry): entry is string => typeof entry === 'string');
}
