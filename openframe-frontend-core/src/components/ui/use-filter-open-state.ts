'use client';

import { useRef, useState } from 'react';
import { useIsomorphicLayoutEffect } from '../../hooks/ui/use-isomorphic-layout-effect';

/** No query typed in any list: one object, so a closed panel holds no new one. */
const NO_QUERIES: Record<string, string> = Object.freeze({});

/**
 * The search fields' queries of a filter panel (the column dropdown's sections, the filter sheet's groups), by list id.
 * Each opening starts with the full lists: the queries are dropped on the opening edge rather than on closing, so a
 * panel fading out keeps the lists it was closed on.
 */
export function useFilterQueries(isOpen: boolean) {
  const [queries, setQueries] = useState<Record<string, string>>(NO_QUERIES);
  const [queriesOpen, setQueriesOpen] = useState(isOpen);
  if (queriesOpen !== isOpen) {
    setQueriesOpen(isOpen);
    if (isOpen && queries !== NO_QUERIES) setQueries(NO_QUERIES);
  }
  const setQuery = (id: string, query: string) => setQueries(prev => ({ ...prev, [id]: query }));
  return { queries, setQuery };
}

/**
 * `onOpenChange`, once per change: `true` when the panel opens, `false` when it closes, and when it unmounts open (the
 * header that held it went away). In a layout effect: a host that starts reading options on `true` renders again
 * before the opened panel is painted, so its first frame already has the loading rows. The latest callback is read
 * through a ref, so a host passing a new function every render is still told once.
 */
export function useOpenChangeCallback(isOpen: boolean, onOpenChange: ((open: boolean) => void) | undefined) {
  const onOpenChangeRef = useRef(onOpenChange);
  useIsomorphicLayoutEffect(() => {
    onOpenChangeRef.current = onOpenChange;
  });
  useIsomorphicLayoutEffect(() => {
    if (!isOpen) return undefined;
    onOpenChangeRef.current?.(true);
    return () => onOpenChangeRef.current?.(false);
  }, [isOpen]);
}

/** What `useGroupsOpenChange` reads of a filter sheet's group (`FilterGroup`). */
interface OpenChangeGroup {
  id: string;
  loadOnOpen?: boolean;
  onOpenChange?: (open: boolean) => void;
}

/**
 * The groups read on opening are told the sheet opened, and that it closed (or unmounted open): every one in ONE
 * synchronous pass, so a host that batches its state sends one request. In a layout effect, so their loading rows are
 * what the opened sheet first paints. The groups are read through a ref (a host rebuilds them every render); the ones
 * told `true` are the ones told `false`, each with its current callback when it is still there.
 */
export function useGroupsOpenChange(isOpen: boolean, groups: OpenChangeGroup[]) {
  const groupsRef = useRef(groups);
  useIsomorphicLayoutEffect(() => {
    groupsRef.current = groups;
  });
  useIsomorphicLayoutEffect(() => {
    if (!isOpen) return undefined;
    const told = groupsRef.current.filter(group => group.loadOnOpen && group.onOpenChange);
    for (const group of told) group.onOpenChange?.(true);
    return () => {
      for (const group of told) {
        (groupsRef.current.find(current => current.id === group.id)?.onOpenChange ?? group.onOpenChange)?.(false);
      }
    };
  }, [isOpen]);
}
