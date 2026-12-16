'use client';

/**
 * The files the pick's own message or chat limit check refused, checked again whenever a slot may have freed
 * (`useOpenFrameAttachmentUploads` bumps `freed`): the first ones in tray order go up as if just picked, the rest show the
 * limit that holds them now. The decisions are pure (`openFrameLimitRefills`, `applyOpenFrameLimitRefill`); this is the
 * React glue around them.
 */

import { type RefObject, useCallback, useEffect, useRef } from 'react';
import type { OpenFrameAttachmentItem, OpenFrameAttachmentProfile } from '../../../chat-protocol/attachment-profiles';
import {
  applyOpenFrameLimitRefill,
  type OpenFrameChatTally,
  type OpenFrameTrayEntry,
  openFrameChatFileCount,
  openFrameLimitRefills,
  openFrameStagedCount,
} from '../utils/openframe-attachment-tray';

export interface OpenFrameLimitRefillOptions {
  /** The tray's entries by tray id: a waiting file carries `limitRefused`. */
  entries: RefObject<Map<string, OpenFrameTrayEntry>>;
  /** The tray as of the last change. */
  itemsRef: RefObject<readonly OpenFrameAttachmentItem[]>;
  /** Run after the picks before it: a pick being checked and a refill never take the same slot. */
  runInLine: (run: () => void | Promise<void>) => void;
  mounted: RefObject<boolean>;
  /** The latest limits and what the chat holds. */
  latest: RefObject<{
    profile: OpenFrameAttachmentProfile;
    chatAttachmentIds: readonly string[];
    tally: OpenFrameChatTally;
  }>;
  /** The thread's files the chat does not count (`openFrameChatFileCount`). */
  uncountedIds: () => ReadonlySet<string>;
  /** Apply a change to the tray. */
  commit: (change: (prev: readonly OpenFrameAttachmentItem[]) => readonly OpenFrameAttachmentItem[]) => void;
  /** A local picture of an accepted image; nothing for other types. */
  makePreview: (file: File, mediaType: string) => string | undefined;
  /** Line up a file's upload, as a fresh pick's. */
  enqueue: (id: string) => void;
}

/** Refill on every bump of `freed` (never on its first value): the caller bumps it when a slot may have freed. */
export function useOpenFrameLimitRefill(freed: number, options: OpenFrameLimitRefillOptions): void {
  const { entries, itemsRef, runInLine, mounted, latest, uncountedIds, commit, makePreview, enqueue } = options;

  const refill = useCallback(() => {
    const run = () => {
      if (!mounted.current) return;
      const holding = new Set([...entries.current].flatMap(([id, entry]) => (entry.limitRefused ? [id] : [])));
      if (holding.size === 0) return;
      const { profile, chatAttachmentIds, tally } = latest.current;
      const staged = openFrameStagedCount(itemsRef.current);
      const sent = openFrameChatFileCount(chatAttachmentIds, uncountedIds(), tally);
      const found = openFrameLimitRefills(itemsRef.current, holding, {
        message: profile.maxFilesPerMessage - staged,
        chat: profile.maxFilesPerChat - sent - staged,
      });
      const admitted = new Map<string, { mediaType: string; thumbnailUrl?: string }>();
      for (const id of found.fit) {
        const entry = entries.current.get(id);
        if (!entry?.mediaType) continue;
        entry.limitRefused = undefined;
        admitted.set(id, { mediaType: entry.mediaType, thumbnailUrl: makePreview(entry.file, entry.mediaType) });
      }
      commit(prev => applyOpenFrameLimitRefill(prev, found, admitted));
      for (const id of admitted.keys()) enqueue(id);
    };
    runInLine(run);
  }, [commit, entries, enqueue, itemsRef, latest, makePreview, mounted, runInLine, uncountedIds]);

  // The bump last handled: a new `refill` (its options changed) must not run one more.
  const handled = useRef(0);
  useEffect(() => {
    if (freed === handled.current) return;
    handled.current = freed;
    refill();
  }, [freed, refill]);
}
