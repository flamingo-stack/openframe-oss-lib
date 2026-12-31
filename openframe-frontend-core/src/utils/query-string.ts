/**
 * A query string from named values, or from pairs when a name repeats. Each is encoded with `encodeURIComponent` (a space
 * is `%20`, never `+`, which an app that decodes with `decodeURIComponent` would keep). Values left undefined are not
 * sent; the order is the one given.
 */
export function queryString(params: Record<string, string | undefined> | [string, string][]): string {
  return (Array.isArray(params) ? params : Object.entries(params))
    .filter((entry): entry is [string, string] => entry[1] !== undefined)
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(value)}`)
    .join('&');
}
