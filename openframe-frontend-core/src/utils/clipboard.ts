/**
 * THE clipboard writer. Every copy in every app goes through `writeClipboard` (or the `useCopyToClipboard` hook on top
 * of it); nothing else calls `navigator.clipboard.write*` or `document.execCommand('copy')`, and the
 * `flamingo/no-direct-clipboard-write` lint rule holds every app to it.
 *
 * It takes a value that is already known, or one still being read (a password fetched on click): a browser accepts a
 * write only inside the click that asked for it, so a value still being read is handed to the clipboard at once, as a
 * pending item, and filled in when it arrives. When the value cannot be read, that error is what the caller gets, not
 * the browser's.
 */

/** What can be copied: text, or text still being read. */
export type ClipboardValue = string | Promise<string>;

/** The browser has no clipboard here (an insecure page, a server render): nothing was written. */
export class ClipboardUnavailableError extends Error {
  constructor() {
    super('This browser does not allow copying here.');
    this.name = 'ClipboardUnavailableError';
  }
}

/** Writes `value` to the clipboard; rejects when it was not written (the value's own error first). */
export async function writeClipboard(value: ClipboardValue): Promise<void> {
  const clipboard = typeof navigator === 'undefined' ? undefined : navigator.clipboard;
  if (!clipboard) {
    if (typeof value !== 'string') await value; // the value's error outranks the missing clipboard
    throw new ClipboardUnavailableError();
  }
  if (typeof value === 'string') {
    await clipboard.writeText(value);
    return;
  }
  if (typeof ClipboardItem === 'undefined' || typeof clipboard.write !== 'function') {
    await clipboard.writeText(await value);
    return;
  }
  try {
    await clipboard.write([
      new ClipboardItem({ 'text/plain': value.then(text => new Blob([text], { type: 'text/plain' })) }),
    ]);
  } catch (error) {
    // A value that could not be read explains the failure better than the browser's "not allowed".
    const unread = await value.then(
      () => null,
      (reason: unknown) => reason,
    );
    throw unread ?? error;
  }
}
