/**
 * A query string from named values, each encoded with `encodeURIComponent` (a space is `%20`, never `+`, which an app
 * that decodes with `decodeURIComponent` would keep). Values left undefined are not sent; the order is the object's.
 */
export function queryString(params: Record<string, string | undefined>): string {
  return Object.entries(params)
    .filter((entry): entry is [string, string] => entry[1] !== undefined)
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(value)}`)
    .join('&');
}
