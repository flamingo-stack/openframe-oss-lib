'use client';

/**
 * The one record the page on screen is about (`record://device/<id>`), as the chat beside it needs to know it: the
 * chat's empty state asks for the playbooks that take this kind of record, with it filled in.
 *
 * The page sits deep in the tree and the chat at its root, so this is a small store and not a React context: the page
 * draws `<PageRecord uri="record://…" name="ACME-LT-042" />` (a server page can too), the chat reads the latest one. A page about no single
 * record states nothing.
 */

import { useEffect, useId, useSyncExternalStore } from 'react';
import { parseRecordHref, recordHref } from '../chat-protocol/record-link';

export interface StatedPageRecord {
  /** `record://<type>/<id>`. */
  uri: string;
  /** What the page calls it. Stays in the browser: the hub is asked with the address alone. */
  name: string | null;
}

/** Each mounted page's record, in mount order: the newest is the page in front. */
const stated = new Map<string, StatedPageRecord>();
const listeners = new Set<() => void>();

function changed(): void {
  for (const listener of listeners) listener();
}
function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
/** The record of the page on screen, read once (a send's own moment). */
export const currentPageRecord = (): StatedPageRecord | null => [...stated.values()].pop() ?? null;
const noRecordOnTheServer = (): null => null;

export interface PageRecordProps {
  /** `record://<type>/<id>`. Absent, or naming no record: the page states none. */
  uri: string | null | undefined;
  /** The record's name, for a command about it (`/disk-cleanup ACME-LT-042`). */
  name?: string | null;
}

/** States the record this page is about, for as long as it is mounted. Draws nothing. */
export function PageRecord({ uri, name = null }: PageRecordProps): null {
  const id = useId();
  const named = uri ? parseRecordHref(uri) : null;
  const record = named ? recordHref(named.type, named.id) : null;
  useEffect(() => {
    if (!record) return undefined;
    stated.set(id, { uri: record, name });
    changed();
    return () => {
      stated.delete(id);
      changed();
    };
  }, [id, record, name]);
  return null;
}

/** The record of the page on screen, or null. */
export function usePageRecord(): StatedPageRecord | null {
  return useSyncExternalStore(subscribe, currentPageRecord, noRecordOnTheServer);
}
