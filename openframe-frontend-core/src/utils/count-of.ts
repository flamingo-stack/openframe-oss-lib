/**
 * THE count-with-noun phrase ("1 device", "2,429 devices"): the number with thousands separators and the word that
 * agrees with it. Client-safe, zero imports. English only: `one` and `many` are the caller's words.
 */
export function countOf(count: number, one: string, many: string): string {
  return `${count.toLocaleString('en-US')} ${count === 1 ? one : many}`;
}
