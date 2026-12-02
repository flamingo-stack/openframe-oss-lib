/**
 * The OpenFrame composer tray's transitions, as pure functions over the tray's items: a file staged from its check, a
 * patch, a refusal, the server's status applied. `useOpenFrameAttachmentUploads` keeps the timers, the requests and the
 * React state, and calls these for every change, so the state machine is tested without rendering.
 *
 *   picked → checks → uploading (%, then none while the server checks it) → [scanning] → ready
 *                 ↘ error (TOO_LARGE, EMPTY_FILE, TYPE_NOT_ALLOWED, ARCHIVE_NOT_ALLOWED, MESSAGE_LIMIT, CHAT_LIMIT,
 *                          UNREADABLE, BLOCKED, UPLOAD_FAILED)
 *
 * `scanning` only when the server says a scan is running: the tile must not claim a scan nobody ran.
 */

import {
  OPENFRAME_UNKNOWN_MEDIA_TYPE,
  type OpenFrameAttachmentErrorCode,
  type OpenFrameAttachmentItem,
  type OpenFrameMessageAttachment,
} from '../../../chat-protocol/attachment-profiles';
import {
  type OpenFrameAttachmentServerStatus,
  OpenFrameAttachmentUploadError,
} from '../../../chat-protocol/attachment-uploader';
import type { OpenFrameAttachmentCheck } from './openframe-attachment-validation';

/** Status reads that may fail in a row before the files waiting on them fail. */
export const OPENFRAME_STATUS_FAILURES_ALLOWED = 3;

/** What the uploads hook keeps per staged file beside its tray item. */
export interface OpenFrameTrayEntry {
  file: File;
  mediaType?: string;
  attachmentId?: string;
  controller?: AbortController;
  /** When the bytes finished going up: the start of the wait for `ready`. */
  uploadedAt?: number;
  /** Back from a failed send: the thread still shows it on that send's row, though the server never took it. */
  restored?: boolean;
}

/** A file whose bytes are up and that waits for the server's `ready`. */
export interface OpenFrameWaitingFile {
  id: string;
  attachmentId: string;
  uploadedAt: number;
}

/** A ready file, as the message carries it: the server's id and the tray's view of it. */
export interface OpenFrameReadyAttachment {
  attachmentId: string;
  item: OpenFrameAttachmentItem;
}

/**
 * A ready file as the sent message carries it (`OpenFrameChatAttachments.onMessageSend`): the server's id, name, type
 * and size. Not the tile's picture: a local preview dies with the tray, the message lives on.
 */
export function openFrameSentAttachmentOf({
  attachmentId,
  item,
}: OpenFrameReadyAttachment): OpenFrameMessageAttachment {
  return {
    id: attachmentId,
    name: item.name,
    mediaType: item.mediaType ?? OPENFRAME_UNKNOWN_MEDIA_TYPE,
    size: item.size,
  };
}

/** A pick's checks turned into tray items, the entries to keep and the files to upload, in pick order. */
export interface OpenFrameStagedPick {
  additions: OpenFrameAttachmentItem[];
  entries: [string, OpenFrameTrayEntry][];
  queued: string[];
}

export function openFrameUploadErrorCode(err: unknown): OpenFrameAttachmentErrorCode {
  return err instanceof OpenFrameAttachmentUploadError ? err.code : 'UPLOAD_FAILED';
}

/** Upload progress as whole percents, never 100 before the server answered. */
export function openFrameUploadPercent(fraction: number): number {
  return Math.min(99, Math.floor(fraction * 100));
}

/** Files that count against the limits: every staged file that is not refused. */
export function openFrameStagedCount(items: readonly OpenFrameAttachmentItem[]): number {
  return items.filter(item => item.state !== 'error').length;
}

/** Turn a pick's checks into tray items. `makeId` names each file; `previewOf` makes an accepted image's picture. */
export function stageOpenFrameChecks(
  checks: readonly OpenFrameAttachmentCheck[],
  makeId: () => string,
  previewOf: (file: File, mediaType: string) => string | undefined,
): OpenFrameStagedPick {
  const staged: OpenFrameStagedPick = { additions: [], entries: [], queued: [] };
  for (const check of checks) {
    const id = makeId();
    const { file } = check;
    if (!check.ok) {
      staged.entries.push([id, { file }]);
      staged.additions.push({ id, name: file.name, size: file.size, state: 'error', error: check.error });
      continue;
    }
    staged.entries.push([id, { file, mediaType: check.mediaType }]);
    staged.queued.push(id);
    staged.additions.push({
      id,
      name: file.name,
      size: file.size,
      mediaType: check.mediaType,
      state: 'uploading',
      progress: 0,
      thumbnailUrl: previewOf(file, check.mediaType),
    });
  }
  return staged;
}

export function patchOpenFrameItem(
  items: readonly OpenFrameAttachmentItem[],
  id: string,
  update: Partial<OpenFrameAttachmentItem>,
): OpenFrameAttachmentItem[] {
  return items.map(item => (item.id === id ? { ...item, ...update } : item));
}

/** What refuses a file with `error`. */
function refusalOf(error: OpenFrameAttachmentErrorCode): Partial<OpenFrameAttachmentItem> {
  return { state: 'error', error, progress: undefined };
}

/** Show a file as refused. */
export function failOpenFrameItem(
  items: readonly OpenFrameAttachmentItem[],
  id: string,
  error: OpenFrameAttachmentErrorCode,
): OpenFrameAttachmentItem[] {
  return patchOpenFrameItem(items, id, refusalOf(error));
}

/** Whether a server status ends the wait for a file (ready, blocked or failed). */
export function isFinalOpenFrameStatus(status: OpenFrameAttachmentServerStatus): boolean {
  return status.state === 'ready' || status.state === 'blocked' || status.state === 'failed';
}

/**
 * Apply the server's status to a file. Ready keeps the local picture over the server's thumbnail, and the token estimate
 * an earlier status gave when ready does not repeat it; blocked and failed refuse it; scanning shows the scan; a status
 * still uploading only updates the token estimate. Returns `items` itself when nothing changes.
 */
export function applyOpenFrameServerStatus(
  items: readonly OpenFrameAttachmentItem[],
  id: string,
  status: OpenFrameAttachmentServerStatus,
): readonly OpenFrameAttachmentItem[] {
  if (status.state === 'ready') {
    const current = items.find(item => item.id === id);
    return patchOpenFrameItem(items, id, {
      state: 'ready',
      progress: undefined,
      tokenEstimate: status.tokenEstimate ?? current?.tokenEstimate,
      thumbnailUrl: current?.thumbnailUrl ?? status.thumbnailUrl,
    });
  }
  if (status.state === 'blocked') return failOpenFrameItem(items, id, 'BLOCKED');
  if (status.state === 'failed') return failOpenFrameItem(items, id, status.error ?? 'UPLOAD_FAILED');
  const tokens = status.tokenEstimate !== undefined ? { tokenEstimate: status.tokenEstimate } : {};
  if (status.state === 'scanning') return patchOpenFrameItem(items, id, { state: 'scanning', ...tokens });
  if (status.tokenEstimate !== undefined) return patchOpenFrameItem(items, id, tokens);
  return items;
}

/**
 * Files a send took, back in the tray after it failed. A file the refusal named (`refused`, by server id) comes back
 * refused with that code; the rest come back as they were, ready.
 */
export function restoredOpenFrameItems(
  back: readonly { attachmentId: string; item: OpenFrameAttachmentItem }[],
  refused: ReadonlyMap<string, OpenFrameAttachmentErrorCode> | undefined,
): OpenFrameAttachmentItem[] {
  return back.map(({ attachmentId, item }) => {
    const error = refused?.get(attachmentId);
    return error ? { ...item, ...refusalOf(error) } : item;
  });
}

/** The server ids of the files in the tray: a file back from a failed send is the tray's, not the thread's, to count. */
export function openFrameStagedAttachmentIds(entries: ReadonlyMap<string, OpenFrameTrayEntry>): ReadonlySet<string> {
  return new Set([...entries.values()].flatMap(({ attachmentId }) => (attachmentId ? [attachmentId] : [])));
}

/**
 * The files the chat holds beside the tray: the thread's, less `uncounted` (those back in the tray after a failed send,
 * and those of a failed send the user then let go, which the server never took).
 */
export function openFrameChatFileCount(chatAttachmentIds: readonly string[], uncounted: ReadonlySet<string>): number {
  return chatAttachmentIds.filter(id => !uncounted.has(id)).length;
}

/** The files whose bytes are up and that wait for the server's `ready`. */
export function openFrameWaitingFiles(entries: ReadonlyMap<string, OpenFrameTrayEntry>): OpenFrameWaitingFile[] {
  return [...entries].flatMap(([id, { attachmentId, uploadedAt }]) =>
    attachmentId && uploadedAt !== undefined ? [{ id, attachmentId, uploadedAt }] : [],
  );
}

/** The waiting files that have waited longer than `maxWaitMs`. */
export function overdueOpenFrameFiles(
  waiting: readonly OpenFrameWaitingFile[],
  now: number,
  maxWaitMs: number,
): string[] {
  return waiting.filter(file => now - file.uploadedAt > maxWaitMs).map(file => file.id);
}

/** One more failed status read: the new count, and whether the waiting files fail now (the count then restarts). */
export function countOpenFrameStatusFailure(failures: number): { failures: number; failWaiting: boolean } {
  const next = failures + 1;
  return next >= OPENFRAME_STATUS_FAILURES_ALLOWED
    ? { failures: 0, failWaiting: true }
    : { failures: next, failWaiting: false };
}

/** The ready files of a tray, with their server ids, in tray order. */
export function openFrameReadyAttachments(
  items: readonly OpenFrameAttachmentItem[],
  entries: ReadonlyMap<string, OpenFrameTrayEntry>,
): OpenFrameReadyAttachment[] {
  return items.flatMap(item => {
    const attachmentId = item.state === 'ready' ? entries.get(item.id)?.attachmentId : undefined;
    return attachmentId ? [{ attachmentId, item }] : [];
  });
}
