/** Small helpers of what never mutates a message: a change is a new list or object, no change is the same one. */
import { isRecord } from './wire-narrow';

export function replaceAt<T>(list: readonly T[], index: number, item: T): T[] {
  const next = list.slice();
  next[index] = item;
  return next;
}

export function insertAt<T>(list: readonly T[], index: number, item: T): T[] {
  return [...list.slice(0, index), item, ...list.slice(index)];
}

/** JSON-shape equality: a part is JSON, so a redelivery that writes the same values is a no-op. */
export function sameValue(a: unknown, b: unknown): boolean {
  return a === b || JSON.stringify(a) === JSON.stringify(b);
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return isRecord(value) && !Array.isArray(value);
}

function mergeField(current: unknown, value: unknown): unknown {
  return isPlainObject(current) && isPlainObject(value) ? mergeDeep(current, value) : value;
}

/** Objects merge field by field (the SDK's rule for message metadata); anything else replaces. */
export function mergeDeep(base: Record<string, unknown>, over: Record<string, unknown>): Record<string, unknown> {
  const merged: Record<string, unknown> = { ...base };
  for (const [key, value] of Object.entries(over)) {
    if (value !== undefined) merged[key] = mergeField(merged[key], value);
  }
  return merged;
}
