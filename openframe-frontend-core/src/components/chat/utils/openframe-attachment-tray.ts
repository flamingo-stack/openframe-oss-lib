/**
 * The OpenFrame composer tray's transitions, as pure functions over the tray's items: a file staged from its check, a
 * patch, a refusal, the server's status applied. `useOpenFrameAttachmentUploads` keeps the timers, the requests and the
 * React state, and calls these for every change, so the state machine is tested without rendering.
 *
 *   picked → checks → uploading (%, then none while the server checks it) → [scanning] → ready
 *                 ↘ error (TOO_LARGE, EMPTY_FILE, TYPE_NOT_ALLOWED, ARCHIVE_NOT_ALLOWED, MESSAGE_LIMIT, CHAT_LIMIT,
 *                          UNREADABLE, TEXT_TOO_LONG, NOT_FOUND, BLOCKED, UPLOAD_FAILED)
 *
 * `scanning` only when the server says a scan is running: the tile must not claim a scan nobody ran.
 *
 * A file the pick's own check refused only for MESSAGE_LIMIT or CHAT_LIMIT waits: when a slot frees (the server refuses
 * another file, one is removed, a failed send's file is let go) it goes to `uploading` (`openFrameLimitRefills`).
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
  /**
   * Refused by this client's own message or chat limit check, and fine otherwise (`mediaType` is set): it waits for a
   * slot (`openFrameLimitRefills`). Never set on a file the server refused with a limit code: that one stays refused.
   */
  limitRefused?: boolean;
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
      const waits = isOpenFrameLimitCode(check.error) && check.mediaType !== undefined;
      staged.entries.push([id, waits ? { file, mediaType: check.mediaType, limitRefused: true } : { file }]);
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

/** The refusals that only say the message or the chat is full. */
export type OpenFrameLimitCode = Extract<OpenFrameAttachmentErrorCode, 'CHAT_LIMIT' | 'MESSAGE_LIMIT'>;

export function isOpenFrameLimitCode(code: OpenFrameAttachmentErrorCode | undefined): code is OpenFrameLimitCode {
  return code === 'CHAT_LIMIT' || code === 'MESSAGE_LIMIT';
}

/** The slots left: in the message (its limit less the staged files) and in the chat (its limit less sent and staged). */
export interface OpenFrameFreeSlots {
  message: number;
  chat: number;
}

/** What a freed slot changes for the files waiting on a limit. */
export interface OpenFrameLimitRefill {
  /** The waiting files that fit now, in tray order: they go up as if just picked. */
  fit: string[];
  /** The waiting files that still do not fit, whose tile names another limit than the one that holds them now. */
  relabel: [string, OpenFrameLimitCode][];
}

/**
 * The files the client's own limit check refused (`waiting`, by tray id), checked again against the slots left: the
 * first ones in tray order take them, and each one left is labelled by the limit that holds it now, the chat's first,
 * as the pick's check does. A file the server refused is never in `waiting`.
 */
export function openFrameLimitRefills(
  items: readonly OpenFrameAttachmentItem[],
  waiting: ReadonlySet<string>,
  free: OpenFrameFreeSlots,
): OpenFrameLimitRefill {
  const refill: OpenFrameLimitRefill = { fit: [], relabel: [] };
  let { message, chat } = free;
  for (const item of items) {
    if (!waiting.has(item.id) || item.state !== 'error') continue;
    if (chat > 0 && message > 0) {
      refill.fit.push(item.id);
      chat -= 1;
      message -= 1;
      continue;
    }
    const code: OpenFrameLimitCode = chat > 0 ? 'MESSAGE_LIMIT' : 'CHAT_LIMIT';
    if (item.error !== code) refill.relabel.push([item.id, code]);
  }
  return refill;
}

/**
 * Apply a refill: a file that fits goes back to `uploading` at 0% with its checked type (and picture, from
 * `admitted`); a file still held shows its new limit. Returns `items` itself when the refill changes nothing.
 */
export function applyOpenFrameLimitRefill(
  items: readonly OpenFrameAttachmentItem[],
  refill: OpenFrameLimitRefill,
  admitted: ReadonlyMap<string, { mediaType: string; thumbnailUrl?: string }>,
): readonly OpenFrameAttachmentItem[] {
  if (refill.fit.length === 0 && refill.relabel.length === 0) return items;
  const relabel = new Map(refill.relabel);
  return items.map(item => {
    const fits = admitted.get(item.id);
    if (fits) {
      return {
        ...item,
        state: 'uploading',
        error: undefined,
        progress: 0,
        mediaType: fits.mediaType,
        thumbnailUrl: fits.thumbnailUrl,
      };
    }
    const code = relabel.get(item.id);
    return code ? { ...item, error: code } : item;
  });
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
 * The chat's files by the server's count (`DialogItem.attachmentCount`) and the sends this composer made since the count
 * last rose. `base`: the count, null while there is none (no record read yet, a new chat, the feature off). `inFlight`:
 * the server ids of files a send took that the count may not hold yet, oldest first, each once.
 */
export interface OpenFrameChatTally {
  base: number | null;
  inFlight: readonly string[];
}

export const OPENFRAME_EMPTY_CHAT_TALLY: OpenFrameChatTally = { base: null, inFlight: [] };

/**
 * The tally once the server's count reads `count`. No count empties it; the first one starts it; a rise of n is the n
 * oldest sends arriving (exact with one writer, and the next read corrects another's); a fall is another dialog's count
 * and starts over. A count it already holds returns `tally` itself.
 */
export function openFrameChatTallyAt(tally: OpenFrameChatTally, count: number | null | undefined): OpenFrameChatTally {
  if (count == null) return tally.base === null ? tally : OPENFRAME_EMPTY_CHAT_TALLY;
  if (tally.base === count) return tally;
  if (tally.base === null || count < tally.base) return { base: count, inFlight: [] };
  return { base: count, inFlight: tally.inFlight.slice(count - tally.base) };
}

/** A send took these files: they count beside the server's count until it rises. Nothing to add without a count. */
export function openFrameChatTallySent(tally: OpenFrameChatTally, ids: readonly string[]): OpenFrameChatTally {
  if (tally.base === null) return tally;
  const added = ids.filter(id => !tally.inFlight.includes(id));
  return added.length === 0 ? tally : { base: tally.base, inFlight: [...tally.inFlight, ...added] };
}

/** A failed send's files are the tray's again: a rise of the count is never theirs, and a resend adds them back. */
export function openFrameChatTallyRestored(tally: OpenFrameChatTally, ids: readonly string[]): OpenFrameChatTally {
  const inFlight = tally.inFlight.filter(id => !ids.includes(id));
  return inFlight.length === tally.inFlight.length ? tally : { base: tally.base, inFlight };
}

/**
 * The files the chat holds beside the tray: the thread's, less `uncounted` (those back in the tray after a failed send,
 * and those of a failed send the user then let go, which the server never took). With the server's count (`tally`),
 * that count plus the sends it may not hold yet, whenever the loaded thread shows fewer (its older pages unread).
 */
export function openFrameChatFileCount(
  chatAttachmentIds: readonly string[],
  uncounted: ReadonlySet<string>,
  tally: OpenFrameChatTally = OPENFRAME_EMPTY_CHAT_TALLY,
): number {
  const thread = chatAttachmentIds.filter(id => !uncounted.has(id)).length;
  if (tally.base === null) return thread;
  return Math.max(thread, tally.base + tally.inFlight.filter(id => !uncounted.has(id)).length);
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
