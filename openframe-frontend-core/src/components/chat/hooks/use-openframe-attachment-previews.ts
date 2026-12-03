'use client';

/**
 * The pictures of sent images that carry none of their own (no `thumbnailUrl`, no `previewUrl`): the host resolves an
 * address for each (`resolveAttachmentPreview`, its short-lived preview link) and the thread draws it. Internal to
 * `OpenFrameMessageAttachments`.
 *
 * One module store, read through `useSyncExternalStore` and keyed by attachment id:
 *   - A call in flight is shared: the same image shown twice, or a thread that remounts, asks once.
 *   - A resolved address is handed out for `OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS`, under the 15 minutes the backend's
 *     links live. A thread still showing it keeps it (its picture is loaded); the first thread to mount after that,
 *     once every one showing it let go, asks again.
 *   - A rejection is `failed` (the image is drawn as a file) until every thread showing it lets go; the next mount
 *     asks again.
 *   - A resolved picture that does not load is asked for again, once (`retryOpenFrameAttachmentPreview`). A second
 *     failure, or the same address again, is `failed`.
 */

import { useEffect, useMemo, useRef, useSyncExternalStore } from 'react';
import type { OpenFrameMessageAttachment } from '../../../chat-protocol/attachment-profiles';

/** How long a resolved address is handed to a thread that mounts, in ms. */
export const OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS = 10 * 60_000;

/** A sent image's picture, as the store holds it. */
export type OpenFrameAttachmentPreview =
  { readonly status: 'pending' } | { readonly status: 'ready'; readonly url: string } | { readonly status: 'failed' };

interface Entry {
  state: OpenFrameAttachmentPreview;
  load: () => Promise<string>;
  /** The threads showing it now. */
  refs: number;
  /** Past the TTL while still shown: dropped when the last thread lets go. */
  expired: boolean;
  /** Its picture already failed to load once and was asked for again. */
  retried: boolean;
  timer: ReturnType<typeof setTimeout> | undefined;
}

const PENDING: OpenFrameAttachmentPreview = { status: 'pending' };
const FAILED: OpenFrameAttachmentPreview = { status: 'failed' };

const entries = new Map<string, Entry>();
const listeners = new Set<() => void>();

function notify(): void {
  for (const listener of [...listeners]) listener();
}

function drop(id: string, entry: Entry): void {
  clearTimeout(entry.timer);
  if (entries.get(id) === entry) entries.delete(id);
}

function expire(id: string, entry: Entry): void {
  const current = entries.get(id);
  if (current !== entry) return;
  if (current.refs === 0) drop(id, current);
  else current.expired = true;
}

/** Settle `id` with an answer, unless its entry was dropped while the host was asked. */
function settle(id: string, entry: Entry, state: OpenFrameAttachmentPreview): void {
  const current = entries.get(id);
  if (current !== entry) return;
  current.state = state;
  if (state.status === 'ready') {
    current.expired = false;
    clearTimeout(current.timer);
    current.timer = setTimeout(() => expire(id, current), OPENFRAME_ATTACHMENT_PREVIEW_TTL_MS);
  } else if (current.refs === 0) {
    drop(id, current);
  }
  notify();
}

/** Ask the host for `id`. `failedUrl`: the address that just did not load, so the same answer again is a failure. */
function ask(id: string, failedUrl?: string): void {
  const entry = entries.get(id);
  if (!entry) return;
  entry.state = PENDING;
  notify();
  // A resolver that throws instead of rejecting takes the same path.
  Promise.resolve()
    .then(() => entry.load())
    .then(
      url => settle(id, entry, url && url !== failedUrl ? { status: 'ready', url } : FAILED),
      () => settle(id, entry, FAILED),
    );
}

function acquire(id: string, load: () => Promise<string>): void {
  const held = entries.get(id);
  if (held) {
    held.refs++;
    return;
  }
  entries.set(id, { state: PENDING, load, refs: 1, expired: false, retried: false, timer: undefined });
  ask(id);
}

function release(id: string): void {
  const entry = entries.get(id);
  if (!entry) return;
  entry.refs = Math.max(0, entry.refs - 1);
  if (entry.refs === 0 && (entry.expired || entry.state.status === 'failed')) drop(id, entry);
}

/**
 * `id`'s picture at `failedUrl` did not load (an address that expired under a thread left open): ask the host again,
 * once. After that, the image is drawn as a file.
 */
export function retryOpenFrameAttachmentPreview(id: string, failedUrl: string): void {
  const entry = entries.get(id);
  if (entry?.state.status !== 'ready' || entry.state.url !== failedUrl) return;
  if (entry.retried) {
    settle(id, entry, FAILED);
    return;
  }
  entry.retried = true;
  ask(id, failedUrl);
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

/** The answers for `ids` as one string: `useSyncExternalStore` compares snapshots by identity. */
function encode(ids: readonly string[], read: (id: string) => OpenFrameAttachmentPreview): string {
  return JSON.stringify(
    ids.map(id => {
      const state = read(id);
      return state.status === 'ready' ? [id, state.status, state.url] : [id, state.status];
    }),
  );
}

function decode(snapshot: string): ReadonlyMap<string, OpenFrameAttachmentPreview> {
  const answers = JSON.parse(snapshot) as [string, OpenFrameAttachmentPreview['status'], string?][];
  return new Map(
    answers.map(([id, status, url]): [string, OpenFrameAttachmentPreview] => [
      id,
      url !== undefined ? { status: 'ready', url } : status === 'failed' ? FAILED : PENDING,
    ]),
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
