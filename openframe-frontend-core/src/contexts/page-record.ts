'use client';

/**
 * The one record the page on screen is about (`record://device/<id>`), as the chat beside it needs to know it: the
 * chat's empty state asks for the playbooks that take this kind of record, with it filled in.
 *
 * The page sits deep in the tree and the chat at its root, so this is a small store and not a React context: the page
 * draws `<PageRecord uri="record://…" name="ACME-LT-042" />` (a server page can too), the chat reads the latest one. A page about no single
 * record states nothing.
 */

import { useEffect, useId, useState, useSyncExternalStore } from 'react';
import { parseRecordHref, recordHref } from '../chat-protocol/record-link';

export interface StatedPageRecord {
  /** `record://<type>/<id>`. */
  uri: string;
  /** What the page calls it. Stays in the browser: the hub is asked with the address alone. */
  name: string | null;
}

/** Each mounted page's record with its place: the highest place is the page in front. */
const stated = new Map<string, { place: number; record: StatedPageRecord }>();
const listeners = new Set<() => void>();
/** Places are handed out at a PageRecord's first render, in render order: a page drawn after its layout, or mounted
 *  later, holds the higher place, and keeps it for as long as it is mounted. Insertion order cannot say this: an effect
 *  that runs again (a renamed record) states its record again, at the end. */
let lastPlace = 0;

function changed(): void {
  for (const listener of listeners) listener();
}
function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
/** The record of the page on screen, read once (a send's own moment). */
export const currentPageRecord = (): StatedPageRecord | null => {
  let front: { place: number; record: StatedPageRecord } | null = null;
  for (const entry of stated.values()) if (!front || entry.place > front.place) front = entry;
  return front?.record ?? null;
};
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
  const [place] = useState(() => ++lastPlace);
  const named = uri ? parseRecordHref(uri) : null;
  const record = named ? recordHref(named.type, named.id) : null;
  useEffect(() => {
    if (!record) return undefined;
    stated.set(id, { place, record: { uri: record, name } });
    changed();
    return () => {
      stated.delete(id);
      changed();
    };
  }, [id, place, record, name]);
  return null;
}

/** The record of the page on screen, or null. */
export function usePageRecord(): StatedPageRecord | null {
  return useSyncExternalStore(subscribe, currentPageRecord, noRecordOnTheServer);
}
