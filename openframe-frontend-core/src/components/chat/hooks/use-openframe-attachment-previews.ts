'use client';

/**
 * The pictures of sent images that carry none of their own (no `thumbnailUrl`, no `previewUrl`): the host resolves an
 * address for each (`resolveAttachmentPreview`, its short-lived preview link) and the thread draws it. Internal to
 * `OpenFrameMessageAttachments`.
 *
 * One module store, read through `useSyncExternalStore` and keyed by attachment id:
 *   - A call in flight is shared: the same image shown twice, or a thread that remounts, asks once.
 *   - A resolved address is fresh for `OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS`, under the 15 minutes the backend's links
 *     live, measured on the wall clock: timers stop while a laptop sleeps, the link's life does not. A thread still
 *     showing a stale one keeps it (its thumbnail is loaded); the first thread to mount after every one showing it let
 *     go asks again.
 *   - A stale address is never handed to the lightbox. Opening the image in it, or stepping to it
 *     (`viewOpenFrameAttachmentPreview`), asks again first: the lightbox draws its box and the thumbnails keep the
 *     address they drew until the answer (`renewal: 'asking'`). A rejection leaves the thumbnails as they are
 *     (`renewal: 'failed'`); the next view asks again. An entry asking again is kept while every thread lets go of
 *     it, as a pending one is, so its answer is not lost.
 *   - A picture that does not load at a stale address (a thumbnail that loads late, a second thread joining) is asked
 *     for again, each time (`retryOpenFrameAttachmentPreview`). One that does not load at a fresh address is asked for
 *     once per address asked for at a stale one; a second failure, the same address again or a rejection is `failed`
 *     (the image is drawn as a file).
 *   - A rejection of the first ask is `failed` until every thread showing it lets go; the next mount asks again.
 *   - Nothing is asked on a timer: every ask follows a mount, a view or a picture that did not load.
 */

import { useEffect, useMemo, useRef, useSyncExternalStore } from 'react';
import type { OpenFrameMessageAttachment } from '../../../chat-protocol/attachment-profiles';

/**
 * How long a resolved address stays fresh, in ms: reused by a thread that mounts while nothing shows it, and drawn by
 * the lightbox without asking again.
 */
export const OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS = 10 * 60_000;

/**
 * A sent image's picture, as the store holds it. `renewal` is a stale address being asked for again (`asking`) or one
 * the host gave no new address for (`failed`): the thumbnails keep drawing `url`, a lightbox does not.
 */
export type OpenFrameAttachmentPreview =
  | { readonly status: 'pending' }
  | { readonly status: 'ready'; readonly url: string; readonly renewal?: 'asking' | 'failed' }
  | { readonly status: 'failed' };

interface Entry {
  state: OpenFrameAttachmentPreview;
  load: () => Promise<string>;
  /** The threads showing it now. */
  refs: number;
  /** When `state`'s address was resolved, on the wall clock. */
  resolvedAt: number;
  /** A fresh address already failed to load once and was asked for again, since the last ask at a stale one. */
  retried: boolean;
  /** The address a picture failed to load while the current one is in place: the same answer again is a failure. */
  failedUrl: string | undefined;
  /** Drops the entry once it is stale and nothing shows it. */
  timer: ReturnType<typeof setTimeout> | undefined;
}

const PENDING: OpenFrameAttachmentPreview = { status: 'pending' };
const FAILED: OpenFrameAttachmentPreview = { status: 'failed' };

const entries = new Map<string, Entry>();
const listeners = new Set<() => void>();

function notify(): void {
  for (const listener of [...listeners]) listener();
}

function isStale(entry: Entry): boolean {
  return Date.now() - entry.resolvedAt >= OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS;
}

function drop(id: string, entry: Entry): void {
  clearTimeout(entry.timer);
  if (entries.get(id) === entry) entries.delete(id);
}

/** Settle `id` with an answer, unless its entry was dropped while the host was asked. */
function settle(id: string, entry: Entry, state: OpenFrameAttachmentPreview): void {
  const current = entries.get(id);
  if (current !== entry) return;
  current.state = state;
  if (state.status === 'ready' && !state.renewal) {
    current.resolvedAt = Date.now();
    current.failedUrl = undefined;
    clearTimeout(current.timer);
    // An entry asking again by then is kept, as release() keeps it: this timer runs on the browser's clock, which lags the
    // wall clock after a sleep, so it can still be due while the lightbox asks for the lapsed address again.
    current.timer = setTimeout(() => {
      if (current.refs === 0 && current.state.status === 'ready' && current.state.renewal !== 'asking') {
        drop(id, current);
      }
    }, OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS);
  } else if (
    (state.status === 'failed' || (state.status === 'ready' && state.renewal === 'failed')) &&
    current.refs === 0
  ) {
    drop(id, current);
  }
  notify();
}

/** Ask the host for `id`, whose entry was just made (pending). */
function ask(id: string, entry: Entry): void {
  notify();
  // A resolver that throws instead of rejecting takes the same path.
  Promise.resolve()
    .then(() => entry.load())
    .then(
      url => settle(id, entry, url ? { status: 'ready', url } : FAILED),
      () => settle(id, entry, FAILED),
    );
}

/** Ask the host again for `id`, whose address `url` stays drawn until the answer. */
function renew(id: string, entry: Entry, url: string): void {
  settle(id, entry, { status: 'ready', url, renewal: 'asking' });
  const noNewAddress = () => {
    // A picture that did not load at the old address is drawn as a file; otherwise the thumbnails keep it.
    settle(id, entry, entry.failedUrl ? FAILED : { status: 'ready', url, renewal: 'failed' });
  };
  Promise.resolve()
    .then(() => entry.load())
    .then(next => {
      if (next && next !== entry.failedUrl) settle(id, entry, { status: 'ready', url: next });
      else noNewAddress();
    }, noNewAddress);
}

/** An entry nothing shows, whose stale address no answer is on its way for: the next mount asks anew. */
function isLapsed(entry: Entry): boolean {
  return entry.refs === 0 && entry.state.status === 'ready' && entry.state.renewal !== 'asking' && isStale(entry);
}

function acquire(id: string, load: () => Promise<string>): void {
  const held = entries.get(id);
  // An entry nothing shows any more is reused while its address is fresh, or while it is asked for again.
  if (held && !isLapsed(held)) {
    held.refs++;
    return;
  }
  if (held) drop(id, held);
  const entry: Entry = {
    state: PENDING,
    load,
    refs: 1,
    resolvedAt: 0,
    retried: false,
    failedUrl: undefined,
    timer: undefined,
  };
  entries.set(id, entry);
  ask(id, entry);
}

function release(id: string): void {
  const entry = entries.get(id);
  if (!entry) return;
  entry.refs = Math.max(0, entry.refs - 1);
  if (entry.refs > 0) return;
  if (entry.state.status === 'failed' || isLapsed(entry)) drop(id, entry);
}

/**
 * The lightbox is about to show `id` (opened on it, or stepped to it): a stale address is asked for again first, so the
 * lightbox never loads a link that may have lapsed. Called from the user's event, before the lightbox renders.
 */
export function viewOpenFrameAttachmentPreview(id: string): void {
  const entry = entries.get(id);
  if (entry?.state.status !== 'ready' || entry.state.renewal === 'asking' || !isStale(entry)) return;
  entry.retried = false;
  renew(id, entry, entry.state.url);
}

/**
 * `id`'s picture at `failedUrl` did not load. A stale address (a link that lapsed under a thread left open) is asked for
 * again, each time; a fresh one once, and after that the image is drawn as a file.
 */
export function retryOpenFrameAttachmentPreview(id: string, failedUrl: string): void {
  const entry = entries.get(id);
  if (entry?.state.status !== 'ready' || entry.state.url !== failedUrl) return;
  entry.failedUrl = failedUrl;
  // The answer on its way is the one this picture waits for.
  if (entry.state.renewal === 'asking') return;
  if (isStale(entry)) {
    entry.retried = false;
  } else if (entry.retried) {
    settle(id, entry, FAILED);
    return;
  } else {
    entry.retried = true;
  }
  renew(id, entry, failedUrl);
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** Nothing to resolve: the many messages without such an image stay off the store. */
function subscribeNothing(): () => void {
  return () => {};
}

type EncodedPreview = [
  id: string,
  status: OpenFrameAttachmentPreview['status'],
  url?: string,
  renewal?: 'asking' | 'failed',
];

/** The answers for `ids` as one string: `useSyncExternalStore` compares snapshots by identity. */
function encode(ids: readonly string[], read: (id: string) => OpenFrameAttachmentPreview): string {
  return JSON.stringify(
    ids.map((id): EncodedPreview => {
      const state = read(id);
      if (state.status !== 'ready') return [id, state.status];
      return state.renewal ? [id, state.status, state.url, state.renewal] : [id, state.status, state.url];
    }),
  );
}

function decode(snapshot: string): ReadonlyMap<string, OpenFrameAttachmentPreview> {
  const answers = JSON.parse(snapshot) as EncodedPreview[];
  return new Map(
    answers.map(([id, status, url, renewal]): [string, OpenFrameAttachmentPreview] => {
      if (url === undefined) return [id, status === 'failed' ? FAILED : PENDING];
      return [id, renewal ? { status: 'ready', url, renewal } : { status: 'ready', url }];
    }),
  );
}

const readEntry = (id: string): OpenFrameAttachmentPreview => entries.get(id)?.state ?? PENDING;
// The server resolves nothing: every picture is pending there, and the client takes over after hydration.
const readPending = (): OpenFrameAttachmentPreview => PENDING;

/**
 * The pictures of `attachments` (sent images with none of their own), resolved through `resolve`, by attachment id.
 * Without `resolve`, nothing is asked and the map is empty.
 */
export function useOpenFrameAttachmentPreviews(
  attachments: readonly OpenFrameMessageAttachment[],
  resolve: ((attachment: OpenFrameMessageAttachment) => Promise<string>) | undefined,
): ReadonlyMap<string, OpenFrameAttachmentPreview> {
  const ids = resolve ? attachments.map(attachment => attachment.id) : [];
  const snapshot = useSyncExternalStore(
    ids.length > 0 ? subscribe : subscribeNothing,
    () => encode(ids, readEntry),
    () => encode(ids, readPending),
  );

  // The entries are held while these ids are shown, keyed on the ids alone: a host's inline resolver, or a thread re-read
  // into new objects, neither lets go of them nor asks again. A later ask (a retry) goes to the newest resolver.
  const latest = useRef({ attachments, resolve });
  useEffect(() => {
    latest.current = { attachments, resolve };
  });
  const idsKey = ids.join('\n');
  useEffect(() => {
    const { attachments: shown, resolve: first } = latest.current;
    if (!first) return undefined;
    for (const attachment of shown) acquire(attachment.id, () => (latest.current.resolve ?? first)(attachment));
    return () => {
      for (const attachment of shown) release(attachment.id);
    };
  }, [idsKey]);

  // One map per answer, so what the thread derives from it holds across renders.
  return useMemo(() => decode(snapshot), [snapshot]);
}
