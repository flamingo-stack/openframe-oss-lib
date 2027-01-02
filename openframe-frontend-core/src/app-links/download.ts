/** The id of a desktop download: on the installer's link, on "Open the app" after it, and sent with the sign-up. */

const UUID = /^[0-9a-f]{8}-?(?:[0-9a-f]{4}-?){3}[0-9a-f]{12}$/i;

/** The lowercase hyphenated form the gateway records, or null for anything else. */
export function readDownloadId(raw: string | null | undefined): string | null {
  if (!raw || !UUID.test(raw)) return null;
  return raw
    .toLowerCase()
    .replace(/-/g, '')
    .replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5');
}
