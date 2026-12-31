'use client';

import {
  createContext,
  type MouseEvent,
  type ReactNode,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
} from 'react';
import type { LeavePage } from '../navigation/crumb-click';

/**
 * A level between the column's module and the page (CU-17tkuw6dnq7): the device a remote shell belongs to, the
 * script a run belongs to. A level whose name failed to load is left out by the page, not passed.
 */
export interface ColumnParent {
  label: string;
  href: string;
  /** Its name is still being read: the header draws a bar in its place. */
  loading?: boolean;
  /**
   * A plain click on it, in place of the host's own (CU-17tkuw6e71m): where the level goes is the page's rule (the
   * audit event's "Audit log" goes back to whichever audit list is behind). Call `event.preventDefault()` to keep
   * the link from navigating. The latest one is called; a new function each render registers nothing again.
   */
  onClick?: (event: MouseEvent<HTMLAnchorElement>) => void;
}

/** The page's own first crumb, in place of its column's module (`useColumnParents` `section`). */
export interface ColumnSection {
  label: string;
  href: string;
}

/**
 * What the page on screen hands its column's header (`useColumnCrumbs()`): its title and the levels above it, for the
 * header's breadcrumbs.
 */
export interface ColumnCrumbs {
  /**
   * The page's own crumb: its title as its `TitleBlock` draws it, or the name the page gives instead
   * (`useColumnParents` `current`); undefined when it has none (yet).
   */
  title?: string;
  /** The title is still being read. */
  titleLoading: boolean;
  /** The levels between the module and the page, outermost first. Empty unless the page has a title. */
  parents: readonly ColumnParent[];
  /**
   * The first crumb, in place of the column's module (CU-17tkuw6e71m): a device Trash opened for a customer starts
   * at "Customers". Undefined: the host's module. Like `parents`, only with a title.
   */
  section?: ColumnSection;
  /** Runs before a crumb takes the user off the page (a session to end, unsaved changes to ask about). */
  onLeave?: LeavePage;
}

interface PageValue {
  title?: string;
  titleLoading: boolean;
  /** The levels the page's own `breadcrumbs` name. */
  parents: readonly ColumnParent[];
  onLeave?: LeavePage;
}

interface ParentsValue {
  parents: readonly ColumnParent[];
  onLeave?: LeavePage;
  current?: string;
  section?: ColumnSection;
}

type Entry = { id: number; kind: 'page'; value: PageValue } | { id: number; kind: 'parents'; value: ParentsValue };

/** One registration: kept in its place while the page is mounted, its value replaced in place. */
interface Registration<T> {
  update: (value: T) => void;
  remove: () => void;
}

interface SlotValue {
  registerPage: (value: PageValue) => Registration<PageValue>;
  registerParents: (value: ParentsValue) => Registration<ParentsValue>;
  enabled: boolean;
  /** `enabled` as the slot first rendered: what the server's HTML was drawn with. */
  initialEnabled: boolean;
}

const SlotContext = createContext<SlotValue | null>(null);
const CurrentContext = createContext<ColumnCrumbs | null>(null);

function lastOf<K extends Entry['kind']>(entries: readonly Entry[], kind: K) {
  for (let i = entries.length - 1; i >= 0; i--) {
    const entry = entries[i];
    if (entry?.kind === kind) return entry as Extract<Entry, { kind: K }>;
  }
  return undefined;
}

/**
 * The levels of the page on screen (`page`, the last one registered). A page's levels come after its title's entry:
 * the title is a child of the page, and a child's effects run first. Levels registered before `page` and after an
 * earlier page, still mounted while it leaves, are that page's: its trail and its `onLeave` (a session to end) are
 * not the next page's, which then has none. With no earlier page they are `page`'s own (its title registered again).
 */
function levelsOf(entries: readonly Entry[], page: Extract<Entry, { kind: 'page' }> | undefined) {
  const levels = lastOf(entries, 'parents');
  if (!levels || !page || levels.id > page.id) return levels;
  return entries.some(entry => entry.kind === 'page' && entry.id < levels.id) ? undefined : levels;
}

/**
 * A work-area column whose header draws the page's breadcrumbs (`AppColumnHeader`). While `enabled`, a page below it
 * (`TitleBlock`'s `breadcrumbs`, `PageTrail`) hands its title and its levels here instead of drawing the row above its
 * title, so the page has one trail at every width. Levels read deep in the page come from `useColumnParents()`. The host
 * reads them with `useColumnCrumbs()`.
 *
 * Always render it, toggling `enabled`: wrapping and unwrapping the subtree would remount the page.
 */
export function PageTrailSlot({ enabled = true, children }: { enabled?: boolean; children: ReactNode }) {
  const [entries, setEntries] = useState<readonly Entry[]>([]);
  const [initialEnabled] = useState(enabled);
  const nextId = useRef(0);
  const register = useCallback((entry: Omit<Entry, 'id'>) => {
    const id = nextId.current++;
    setEntries(current => [...current, { ...entry, id } as Entry]);
    return {
      update: (value: Entry['value']) =>
        setEntries(current => {
          const known = current.find(item => item.id === id);
          if (!known || known.value === value) return current;
          return current.map(item => (item.id === id ? ({ ...item, value } as Entry) : item));
        }),
      remove: () => setEntries(current => current.filter(item => item.id !== id)),
    };
  }, []);
  const registerPage = useCallback(
    (value: PageValue) => register({ kind: 'page', value }) as Registration<PageValue>,
    [register],
  );
  const registerParents = useCallback(
    (value: ParentsValue) => register({ kind: 'parents', value }) as Registration<ParentsValue>,
    [register],
  );
  const slot = useMemo<SlotValue>(
    () => ({ registerPage, registerParents, enabled, initialEnabled }),
    [registerPage, registerParents, enabled, initialEnabled],
  );
  // The last page registered is the one on screen (an earlier one is leaving), with its own levels.
  const pageEntry = enabled ? lastOf(entries, 'page') : undefined;
  const page = pageEntry?.value;
  const levels = enabled ? levelsOf(entries, pageEntry)?.value : undefined;
  const current = useMemo<ColumnCrumbs | null>(() => {
    if (!page) return null;
    // The page's own crumb: its title, or the name it gives instead (an edit page titled with its record's name).
    const title = levels?.current ?? page.title;
    const titleLoading = levels?.current ? false : page.titleLoading;
    // The levels sit between the module and the page's title: no title, no trail.
    const hasTitle = !!title || titleLoading;
    return {
      title,
      titleLoading,
      // One source: the levels the page's title block names, or those registered from inside the page.
      parents: hasTitle ? (page.parents.length > 0 ? page.parents : (levels?.parents ?? [])) : [],
      section: hasTitle ? levels?.section : undefined,
      onLeave: levels?.onLeave ?? page.onLeave,
    };
  }, [page, levels]);
  const namedTwice = !!page?.parents.length && !!levels?.parents.length;
  useEffect(() => {
    if (!namedTwice || process.env.NODE_ENV === 'production') return;
    console.error('A page names its levels twice: pass them as `breadcrumbs` or through `useColumnParents`, not both.');
  }, [namedTwice]);
  return (
    <SlotContext.Provider value={slot}>
      <CurrentContext.Provider value={current}>{children}</CurrentContext.Provider>
    </SlotContext.Provider>
  );
}

/** The page's title and levels handed to the enclosing `PageTrailSlot`, or `null` (a page with no trail, or no slot). */
export function useColumnCrumbs(): ColumnCrumbs | null {
  return useContext(CurrentContext);
}

/**
 * For window chrome opened from inside a column (a modal, a drawer): a page title in it
 * keeps its own trail. Context crosses a portal.
 */
export function PageTrailSlotReset({ children }: { children: ReactNode }) {
  return <SlotContext.Provider value={null}>{children}</SlotContext.Provider>;
}

const noSubscription = () => () => undefined;

/** What a page hands along with its levels. */
export interface HandedPage {
  title?: string;
  loading?: boolean;
  onLeave?: LeavePage;
}

/** The levels as one value: a new array with the same levels each render is the same value. */
function useStableLevels(levels: readonly ColumnParent[]): readonly ColumnParent[] {
  const latest = useRef(levels);
  useEffect(() => {
    latest.current = levels;
  });
  // The levels by what they draw (and whether they click their own way).
  const key = JSON.stringify(levels.map(level => [level.label, level.href, !!level.loading, !!level.onClick]));
  return useMemo(
    () =>
      (JSON.parse(key) as [string, string, boolean, boolean][]).map(([label, href, loading, clicks], i) => {
        const level: ColumnParent = loading ? { label, href, loading } : { label, href };
        // The latest click of the level at this place: a new function each render registers nothing again.
        if (clicks) level.onClick = event => latest.current[i]?.onClick?.(event);
        return level;
      }),
    [key],
  );
}

/** `onLeave` as one value that runs the latest function given. */
function useStableLeave(onLeave: LeavePage | undefined): LeavePage | undefined {
  const latest = useRef(onLeave);
  useEffect(() => {
    latest.current = onLeave;
  });
  const given = onLeave !== undefined;
  return useMemo(() => (given ? (href: string) => latest.current?.(href) : undefined), [given]);
}

const NO_LEVELS: readonly ColumnParent[] = [];

/**
 * The page's side: inside an enabled slot, registers its levels and title there and answers `true` (the caller draws no
 * trail); otherwise `false`. `levels` undefined: the page has no trail and registers nothing. Registered once per mount
 * and updated in place when a level or the title changes.
 *
 * While hydrating it answers as the server drew the page (the slot's first `enabled`): the host may turn the slot off
 * before a page under a later Suspense boundary hydrates (a phone, the compact layout, known only once the window is
 * read), and markup that differs from the server's would throw the boundary away. React renders again with the current
 * value right after.
 */
export function useHandPageTrail(levels: readonly ColumnParent[] | undefined, page?: HandedPage): boolean {
  const slot = useContext(SlotContext);
  const enabled = useSyncExternalStore(
    noSubscription,
    () => slot?.enabled ?? false,
    () => slot?.initialEnabled ?? false,
  );
  const registerPage = slot?.registerPage;
  const hasTrail = levels !== undefined;
  const parents = useStableLevels(levels ?? NO_LEVELS);
  const onLeave = useStableLeave(page?.onLeave);
  const title = page?.title || undefined;
  const titleLoading = !!page?.loading;
  const value = useMemo<PageValue>(
    () => ({ title, titleLoading, parents, onLeave }),
    [title, titleLoading, parents, onLeave],
  );
  // Read when registering: the latest value without registering again when it changes (an update does that).
  const valueRef = useRef(value);
  useEffect(() => {
    valueRef.current = value;
  });
  const registration = useRef<Registration<PageValue> | null>(null);
  useEffect(() => {
    if (!registerPage || !enabled || !hasTrail) return undefined;
    const handle = registerPage(valueRef.current);
    registration.current = handle;
    return () => {
      registration.current = null;
      handle.remove();
    };
  }, [registerPage, enabled, hasTrail]);
  useEffect(() => {
    registration.current?.update(value);
  }, [value]);
  return enabled && hasTrail;
}

/**
 * A page's levels between its column's module and itself, for the header's breadcrumbs (CU-17tkuw6dnq7): the
 * device a remote shell belongs to. Pass them outermost first; a level whose name is still read with
 * `loading: true`, one that failed to load not at all. `onLeave` runs before a crumb takes the user off the page
 * (a session to end); answering `false`, or a promise of it, keeps the user on the page (unsaved changes).
 *
 * `current` names the page's own crumb when its title would repeat a level: an edit page titled with its record's
 * name passes the record as its level and `current: 'Edit'` ("Policies / Disk check / Edit").
 *
 * `section` replaces the column's module as the first crumb, for a page reached from another module than its path's
 * (a device Trash opened for a customer: "Customers / Acme / Trash"). A level's `onClick` replaces the host's click.
 *
 * Inside an enabled `PageTrailSlot` only; elsewhere it does nothing. Registered once per mount and updated in
 * place; a new array with the same levels each render changes nothing.
 */
export function useColumnParents(
  parents: readonly ColumnParent[],
  options?: { onLeave?: LeavePage; current?: string; section?: ColumnSection },
): void {
  const slot = useContext(SlotContext);
  const registerParents = slot?.registerParents;
  const enabled = !!slot?.enabled;
  const levels = useStableLevels(parents);
  const onLeave = useStableLeave(options?.onLeave);
  const current = options?.current || undefined;
  const sectionLabel = options?.section?.label;
  const sectionHref = options?.section?.href;
  const value = useMemo<ParentsValue>(
    () => ({
      parents: levels,
      onLeave,
      current,
      section:
        sectionLabel !== undefined && sectionHref !== undefined
          ? { label: sectionLabel, href: sectionHref }
          : undefined,
    }),
    [levels, onLeave, current, sectionLabel, sectionHref],
  );
  const valueRef = useRef(value);
  useEffect(() => {
    valueRef.current = value;
  });
  const registration = useRef<Registration<ParentsValue> | null>(null);
  useEffect(() => {
    if (!registerParents || !enabled) return undefined;
    const handle = registerParents(valueRef.current);
    registration.current = handle;
    return () => {
      registration.current = null;
      handle.remove();
    };
  }, [registerParents, enabled]);
  useEffect(() => {
    registration.current?.update(value);
  }, [value]);
}
