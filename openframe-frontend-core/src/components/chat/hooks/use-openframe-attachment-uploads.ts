'use client';

/**
 * The OpenFrame (Mingo, Fae) composer's staged files, from the pick to "ready to send": the client's checks, the upload
 * URL from the host, the PUT with progress, the host's complete call, then the server's status until the file is ready,
 * blocked or failed.
 * Its `items` feed the composer's tray (`OpenFrameComposerAttachments`) as they are.
 *
 * After the bytes are up the file stays `uploading` (no percent) until the server answers; it shows `scanning` only while
 * the server says a malware scan is running. The host's `uploader` talks to its backend; this hook never adds a
 * credential.
 *
 * This hook is the React glue: the transitions are pure functions (`openframe-attachment-tray`), the uploads and their
 * queue live in `openframe-attachment-upload`, the status reads in `useOpenFrameAttachmentStatusPoll`.
 */

import { type RefObject, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  isOpenFrameImageType,
  type OpenFrameAttachmentErrorCode,
  type OpenFrameAttachmentItem,
  type OpenFrameAttachmentProfile,
  type OpenFrameMessageAttachment,
} from '../../../chat-protocol/attachment-profiles';
import type {
  OpenFrameAttachmentServerStatus,
  OpenFrameAttachmentUploader,
} from '../../../chat-protocol/attachment-uploader';
import { randomId } from '../../../utils/random-id';
import {
  applyOpenFrameLimitRefill,
  applyOpenFrameServerStatus,
  failOpenFrameItem,
  isFinalOpenFrameStatus,
  OPENFRAME_EMPTY_CHAT_TALLY,
  type OpenFrameChatTally,
  type OpenFrameReadyAttachment,
  type OpenFrameTrayEntry,
  openFrameChatFileCount,
  openFrameChatTallyAt,
  openFrameChatTallyRestored,
  openFrameChatTallySent,
  openFrameLimitRefills,
  openFrameReadyAttachments,
  openFrameStagedAttachmentIds,
  openFrameStagedCount,
  openFrameWaitingFiles,
  patchOpenFrameItem,
  restoredOpenFrameItems,
  stageOpenFrameChecks,
} from '../utils/openframe-attachment-tray';
import { OpenFrameUploadQueue, uploadOpenFrameAttachment } from '../utils/openframe-attachment-upload';
import { validateOpenFrameAttachments } from '../utils/openframe-attachment-validation';
import { isOpenFrameSendBlocked } from '../utils/openframe-attachment-view';
import { useOpenFrameAttachmentStatusPoll } from './use-openframe-attachment-status-poll';

/** How often the server is asked about the files being checked. */
const DEFAULT_STATUS_POLL_MS = 1500;
/** How long a file may stay unchecked before it is shown as failed. */
const DEFAULT_STATUS_MAX_WAIT_MS = 2 * 60 * 1000;
/** Files uploading at once; the rest wait their turn (still shown as uploading at 0%). */
const CONCURRENT_UPLOADS = 3;

export interface UseOpenFrameAttachmentUploadsOptions {
  profile: OpenFrameAttachmentProfile;
  /** The host's backend calls: the upload URL and the status. */
  uploader: OpenFrameAttachmentUploader;
  /**
   * The files the chat already holds, by server id (`openFrameThreadAttachmentIds` over the thread), for the chat limit.
   * A file back in the tray after a failed send is counted once, as the tray's.
   */
  chatAttachmentIds: readonly string[];
  /**
   * The files the server counts in the whole chat (`DialogItem.attachmentCount` of `UnifiedChatState.activeDialog`),
   * however little of the thread is loaded. The chat then holds at least that many, plus the files sent since the count
   * was read. Null while there is none (no record read yet, a new chat, the feature off): the thread alone counts.
   */
  dialogAttachmentCount?: number | null;
  /** Milliseconds between status reads. Default 1.5 s. */
  statusPollMs?: number;
  /** Milliseconds a file may wait for `ready` before it fails. Default 2 minutes. */
  statusMaxWaitMs?: number;
}

export interface OpenFrameAttachmentUploads {
  /** The tray, in pick order. */
  items: readonly OpenFrameAttachmentItem[];
  /** Files picked, dropped or pasted: checked, then uploaded. Calls run one after another, so limits hold across them. */
  addFiles: (files: File[]) => void;
  /** Cancel an upload, remove a ready file or dismiss a refused one. Its server draft, once made, is dropped too. */
  remove: (id: string) => void;
  /** The ready files, in tray order. */
  ready: readonly OpenFrameReadyAttachment[];
  /** Whether a file is still uploading or being checked (Send waits for it). */
  pending: boolean;
  /**
   * The message went out: hands back the ready files and empties the tray (refused files are dropped, uploads still
   * running are cancelled). The ready files' local pictures stay valid while a failed send can still bring them back.
   */
  takeForSend: () => OpenFrameReadyAttachment[];
  /**
   * A send failed on the composer it left (`OpenFrameChatAttachments.onMessageSendFailed`), whatever the box holds now:
   * its files, by server id, return to the tray as they were, also when a later send went out first. A file the server's
   * refusal named (`refused`, by server id) comes back refused with that code. Files it never took, or already back,
   * are ignored. `notice`: why the server refused the message when no returned file says it, kept as `notice` until the
   * next pick, removal, send or clear.
   */
  restore: (
    sent: readonly OpenFrameMessageAttachment[],
    refused?: ReadonlyMap<string, OpenFrameAttachmentErrorCode>,
    notice?: string,
  ) => void;
  /**
   * Empty the tray and cancel everything, dropping the server drafts (a new chat, a switched conversation:
   * `OpenFrameChatAttachments.onComposerReset`). A pick still being checked when it runs is dropped too.
   */
  clear: () => void;
  /** The files the chat holds beside the tray (`OpenFrameComposerAttachments.chatFileCount`). */
  chatFileCount: number;
  /** Why the server refused the last send when no tile says it (`restore`'s), for `OpenFrameComposerAttachments.notice`. */
  notice?: string;
}

/**
 * Sent files `restore` can still bring back. A send settles in seconds, so this only has to outlast the sends a person
 * makes before one of them fails: well past a chat's 20 files.
 */
const SENT_FILES_KEPT = 50;

interface View {
  items: readonly OpenFrameAttachmentItem[];
  ready: readonly OpenFrameReadyAttachment[];
  /** The thread's files the chat does not count (`openFrameChatFileCount`). */
  uncounted: ReadonlySet<string>;
}

const EMPTY_VIEW: View = { items: [], ready: [], uncounted: new Set() };

/** Runs the uploads, a few at once; the line is dropped on unmount. A ref, not state: nothing renders from it. */
function useUploadQueue(): RefObject<OpenFrameUploadQueue> {
  const queue = useRef(new OpenFrameUploadQueue(CONCURRENT_UPLOADS));
  useEffect(() => {
    const line = queue.current;
    return () => line.clear();
  }, []);
  return queue;
}

interface ImagePreviews {
  /** A local picture of an accepted image; nothing for other types. */
  make: (file: File, mediaType: string) => string | undefined;
  revoke: (url: string | undefined) => void;
}

/**
 * Local pictures of picked images. One is revoked when its file leaves for good (removed, dropped, or past the sent files
 * a failed send can bring back), and all of them on unmount.
 */
function useImagePreviews(): ImagePreviews {
  const urls = useRef(new Set<string>());
  const make = useCallback((file: File, mediaType: string) => {
    if (!isOpenFrameImageType(mediaType) || typeof URL.createObjectURL !== 'function') return undefined;
    const url = URL.createObjectURL(file);
    urls.current.add(url);
    return url;
  }, []);
  const revoke = useCallback((url: string | undefined) => {
    if (url && urls.current.delete(url)) URL.revokeObjectURL(url);
  }, []);
  useEffect(() => {
    const all = urls.current;
    return () => {
      for (const url of all) URL.revokeObjectURL(url);
      all.clear();
    };
  }, []);
  return useMemo(() => ({ make, revoke }), [make, revoke]);
}

type TrayChange = (prev: readonly OpenFrameAttachmentItem[]) => readonly OpenFrameAttachmentItem[];

export function useOpenFrameAttachmentUploads({
  profile,
  uploader,
  chatAttachmentIds,
  dialogAttachmentCount,
  statusPollMs = DEFAULT_STATUS_POLL_MS,
  statusMaxWaitMs = DEFAULT_STATUS_MAX_WAIT_MS,
}: UseOpenFrameAttachmentUploadsOptions): OpenFrameAttachmentUploads {
  const [view, setView] = useState<View>(EMPTY_VIEW);
  // The server's count and the sends it may not hold yet, brought up to each new count during render (React's "adjust
  // state on prop change"): a rise is matched against the sends made before it, before a later send can join them.
  const [heldTally, setTally] = useState<OpenFrameChatTally>(OPENFRAME_EMPTY_CHAT_TALLY);
  const tally = openFrameChatTallyAt(heldTally, dialogAttachmentCount);
  if (tally !== heldTally) setTally(tally);
  const [notice, setNotice] = useState<string>();
  // Bumped whenever a slot may have freed (the server refused a file, one was removed, a failed send's file let go): the
  // files the pick's own limit check refused are checked again (`refill`). Never bumped by a prop: the server's count can
  // dip for a moment, and a file let in during the dip would stay in.
  const [freed, setFreed] = useState(0);
  const slotFreed = useCallback(() => setFreed(count => count + 1), []);
  // The tray as of the last change, read synchronously by the async steps (React state lags a commit behind).
  const itemsRef = useRef<readonly OpenFrameAttachmentItem[]>([]);
  const entries = useRef(new Map<string, OpenFrameTrayEntry>());
  const intake = useRef<Promise<void>>(Promise.resolve());
  const mounted = useRef(true);
  // Bumped by `clear`: a pick checked under an older generation belongs to a conversation the composer left.
  const generation = useRef(0);
  // Files of a failed send the user let go: the thread still shows them on that send's row, the server never took them.
  const abandoned = useRef(new Set<string>());
  /** The thread's files the chat does not count: those back in the tray, and those of a failed send let go. */
  const uncountedIds = useCallback(
    (): ReadonlySet<string> => new Set([...openFrameStagedAttachmentIds(entries.current), ...abandoned.current]),
    [],
  );
  // The latest options, for the async steps started under older ones.
  const latest = useRef({ profile, uploader, chatAttachmentIds, tally });
  useEffect(() => {
    latest.current = { profile, uploader, chatAttachmentIds, tally };
  });

  /** Apply a change to the tray. Computed outside React's updater so it runs once, also under StrictMode. */
  const commit = useCallback(
    (change: TrayChange) => {
      const next = change(itemsRef.current);
      if (!mounted.current || next === itemsRef.current) return;
      itemsRef.current = next;
      setView({ items: next, ready: openFrameReadyAttachments(next, entries.current), uncounted: uncountedIds() });
    },
    [uncountedIds],
  );

  /** Show a file as refused and stop waiting on it. */
  const fail = useCallback(
    (id: string, error: OpenFrameAttachmentErrorCode) => {
      const entry = entries.current.get(id);
      if (entry) entry.uploadedAt = undefined;
      commit(prev => failOpenFrameItem(prev, id, error));
      slotFreed();
    },
    [commit, slotFreed],
  );

  const applyStatus = useCallback(
    (id: string, status: OpenFrameAttachmentServerStatus) => {
      const entry = entries.current.get(id);
      if (!entry) return;
      if (isFinalOpenFrameStatus(status)) entry.uploadedAt = undefined;
      commit(prev => applyOpenFrameServerStatus(prev, id, status));
      if (status.state === 'blocked' || status.state === 'failed') slotFreed();
    },
    [commit, slotFreed],
  );

  const waiting = useCallback(() => openFrameWaitingFiles(entries.current), []);
  const { schedule: schedulePoll, cancelRead } = useOpenFrameAttachmentStatusPoll({
    waiting,
    uploader,
    onStatus: applyStatus,
    onFail: fail,
    pollMs: statusPollMs,
    maxWaitMs: statusMaxWaitMs,
  });

  const upload = useCallback(
    async (id: string) => {
      const entry = entries.current.get(id);
      if (!entry?.mediaType) return;
      const controller = new AbortController();
      entry.controller = controller;
      try {
        await uploadOpenFrameAttachment(entry.file, entry.mediaType, latest.current.uploader, controller.signal, {
          onCreated: attachmentId => {
            entry.attachmentId = attachmentId;
          },
          onProgress: progress => commit(prev => patchOpenFrameItem(prev, id, { progress })),
          onUploaded: status => {
            entry.uploadedAt = Date.now();
            // Still `uploading`, without a percent, until the server answers: `scanning` is the server's word only.
            commit(prev => patchOpenFrameItem(prev, id, { progress: undefined }));
            if (status) applyStatus(id, status);
            if (!status || !isFinalOpenFrameStatus(status)) schedulePoll();
          },
          onFailed: error => fail(id, error),
        });
      } finally {
        if (entry.controller === controller) entry.controller = undefined;
      }
    },
    [applyStatus, commit, fail, schedulePoll],
  );
  const queue = useUploadQueue();
  const previews = useImagePreviews();

  const addFiles = useCallback(
    (files: File[]) => {
      if (files.length === 0) return;
      setNotice(undefined);
      // The pick belongs to the conversation it was made in, also when it waits behind an earlier one.
      const picked = generation.current;
      const run = async () => {
        if (!mounted.current || generation.current !== picked) return;
        const { profile: currentProfile, chatAttachmentIds: held, tally: counted } = latest.current;
        const sent = openFrameChatFileCount(held, uncountedIds(), counted);
        const staged = openFrameStagedCount(itemsRef.current);
        const counts = { messageFileCount: staged, chatFileCount: sent + staged };
        const checks = await validateOpenFrameAttachments(files, currentProfile, counts);
        if (!mounted.current || generation.current !== picked) return;
        const pick = stageOpenFrameChecks(checks, randomId, previews.make);
        for (const [id, entry] of pick.entries) entries.current.set(id, entry);
        commit(prev => [...prev, ...pick.additions]);
        for (const id of pick.queued) queue.current.add(id, () => upload(id));
      };
      // One call after another, so the second pick counts the first one's files. A check that throws must not stop
      // the picks after it.
      intake.current = intake.current.then(run).catch(() => undefined);
    },
    [commit, previews, queue, uncountedIds, upload],
  );

  /**
   * Check the files the pick's own limit check refused against the slots left now: the first ones in tray order go up as
   * if just picked, the rest show the limit that holds them now. In line with the picks, so a pick being checked and a
   * refill never take the same slot.
   */
  const refill = useCallback(() => {
    const run = () => {
      if (!mounted.current) return;
      const holding = new Set([...entries.current].flatMap(([id, entry]) => (entry.limitRefused ? [id] : [])));
      if (holding.size === 0) return;
      const { profile: currentProfile, chatAttachmentIds: held, tally: counted } = latest.current;
      const staged = openFrameStagedCount(itemsRef.current);
      const sent = openFrameChatFileCount(held, uncountedIds(), counted);
      const found = openFrameLimitRefills(itemsRef.current, holding, {
        message: currentProfile.maxFilesPerMessage - staged,
        chat: currentProfile.maxFilesPerChat - sent - staged,
      });
      const admitted = new Map<string, { mediaType: string; thumbnailUrl?: string }>();
      for (const id of found.fit) {
        const entry = entries.current.get(id);
        if (!entry?.mediaType) continue;
        entry.limitRefused = undefined;
        admitted.set(id, { mediaType: entry.mediaType, thumbnailUrl: previews.make(entry.file, entry.mediaType) });
      }
      commit(prev => applyOpenFrameLimitRefill(prev, found, admitted));
      for (const id of admitted.keys()) queue.current.add(id, () => upload(id));
    };
    intake.current = intake.current.then(run).catch(() => undefined);
  }, [commit, previews, queue, uncountedIds, upload]);

  useEffect(() => {
    if (freed > 0) refill();
  }, [freed, refill]);

  /** Forget a file: cancel its upload, take it out of the queue and the status reads. */
  const drop = useCallback(
    (id: string) => {
      entries.current.get(id)?.controller?.abort();
      entries.current.delete(id);
      queue.current.remove(id);
    },
    [queue],
  );

  /** A failed send's file the chat no longer counts: it has left the tray, and its row is all the thread shows of it. */
  const abandon = useCallback(
    (attachmentId: string) => {
      abandoned.current.add(attachmentId);
      const uncounted = uncountedIds();
      if (mounted.current) setView(current => ({ ...current, uncounted }));
      slotFreed();
    },
    [slotFreed, uncountedIds],
  );

  /**
   * A file leaves for good, unsent: its upload stops, the server drops its draft and any bytes now instead of at the
   * draft's expiry, and its picture goes. A file back from a failed send stops counting only once the server drops its
   * draft: a "failed" send can still have reached the server (its answer lost), and a sent file is not a draft.
   */
  const discard = useCallback(
    (id: string) => {
      const entry = entries.current.get(id);
      const attachmentId = entry?.attachmentId;
      if (attachmentId) {
        const { deleteUpload } = latest.current.uploader;
        if (!deleteUpload) {
          if (entry.restored) abandon(attachmentId);
        } else {
          void deleteUpload(attachmentId).then(
            () => {
              if (entry.restored) abandon(attachmentId);
            },
            () => undefined,
          );
        }
      }
      previews.revoke(itemsRef.current.find(candidate => candidate.id === id)?.thumbnailUrl);
      drop(id);
    },
    [abandon, drop, previews],
  );

  const remove = useCallback(
    (id: string) => {
      setNotice(undefined);
      discard(id);
      commit(prev => prev.filter(candidate => candidate.id !== id));
      slotFreed();
    },
    [commit, discard, slotFreed],
  );

  // The files of recent sends with what the tray kept for them, by server id, so a send that fails can put them back
  // (`restore`), also when a later send went out before it settled. The oldest go first past the cap.
  const sentFiles = useRef(new Map<string, { item: OpenFrameAttachmentItem; entry: OpenFrameTrayEntry }>());

  /** Empty the tray: a file a send took stays for `restore`, picture and all; every other one is discarded. */
  const emptyTray = useCallback(() => {
    const kept = new Set([...sentFiles.current.values()].map(({ item }) => item.id));
    for (const id of [...entries.current.keys()]) {
      if (kept.has(id)) drop(id);
      else discard(id);
    }
    cancelRead(); // nothing waits any more: a status read in flight is moot
    commit(prev => (prev.length > 0 ? [] : prev)); // an empty tray stays the same array, so React skips the render
  }, [cancelRead, commit, discard, drop]);

  const clear = useCallback(() => {
    generation.current += 1;
    setNotice(undefined);
    emptyTray();
  }, [emptyTray]);

  const takeForSend = useCallback(() => {
    const taken = openFrameReadyAttachments(itemsRef.current, entries.current);
    setNotice(undefined);
    setTally(current =>
      openFrameChatTallySent(
        current,
        taken.map(({ attachmentId }) => attachmentId),
      ),
    );
    for (const { attachmentId, item } of taken) {
      const entry = entries.current.get(item.id);
      if (entry) sentFiles.current.set(attachmentId, { item, entry });
    }
    for (const oldest of [...sentFiles.current.keys()].slice(
      0,
      Math.max(0, sentFiles.current.size - SENT_FILES_KEPT),
    )) {
      previews.revoke(sentFiles.current.get(oldest)?.item.thumbnailUrl);
      sentFiles.current.delete(oldest);
    }
    emptyTray();
    return taken;
  }, [emptyTray, previews]);

  /**
   * A send failed: its files (by server id) go back into the tray ahead of newer ones, ready, or refused where the
   * server named them. The server's notice stands whether or not any file comes back.
   */
  const restore = useCallback(
    (
      sent: readonly OpenFrameMessageAttachment[],
      refused?: ReadonlyMap<string, OpenFrameAttachmentErrorCode>,
      serverNotice?: string,
    ) => {
      setNotice(serverNotice);
      setTally(current =>
        openFrameChatTallyRestored(
          current,
          sent.map(({ id }) => id),
        ),
      );
      const back = sent.flatMap(file => {
        const kept = sentFiles.current.get(file.id);
        if (!kept) return [];
        sentFiles.current.delete(file.id);
        return [{ attachmentId: file.id, ...kept }];
      });
      if (back.length === 0) return;
      for (const { item, entry } of back) entries.current.set(item.id, { ...entry, restored: true });
      const items = restoredOpenFrameItems(back, refused);
      commit(prev => [...items.filter(item => !prev.some(p => p.id === item.id)), ...prev]);
    },
    [commit],
  );

  useEffect(() => {
    mounted.current = true;
    const all = entries.current;
    return () => {
      mounted.current = false;
      for (const entry of all.values()) entry.controller?.abort();
      all.clear();
    };
  }, []);

  const { items, ready, uncounted } = view;
  return {
    items,
    addFiles,
    remove,
    ready,
    pending: isOpenFrameSendBlocked(items),
    takeForSend,
    restore,
    clear,
    chatFileCount: openFrameChatFileCount(chatAttachmentIds, uncounted, tally),
    notice,
  };
}
