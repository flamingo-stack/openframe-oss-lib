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

/** A page's Back, as `PageLayout` / `TitleBlock` take it (`backButton`). */
export interface ColumnBack {
  label?: string;
  onClick: () => void;
}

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
 * What the page on screen hands its column's header (`useColumnCrumbs()`): its Back, its title and the levels
 * above it, for the header's breadcrumbs.
 */
export interface ColumnCrumbs {
  back: ColumnBack;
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
  /** Runs before a crumb takes the user off the page (a session to end). */
  onLeave?: () => void;
}

interface PageValue {
  back: ColumnBack;
  title?: string;
  titleLoading: boolean;
}

interface ParentsValue {
  parents: readonly ColumnParent[];
  onLeave?: () => void;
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
 * A work-area column whose header draws the page's Back (`AppColumnHeader`). While `enabled`, a `TitleBlock` below
 * it hands its `backButton` and its title here instead of drawing the Back above the title, so the page has one way
 * back at every width: the header's breadcrumbs (CU-17tkuw6dnq7). A page adds the levels above it with
 * `useColumnParents()`. The host reads them with `useColumnCrumbs()` (or only the Back, `useColumnBack()`).
 *
 * Always render it, toggling `enabled`: wrapping and unwrapping the subtree would remount the page.
 */
export function ColumnBackSlot({ enabled = true, children }: { enabled?: boolean; children: ReactNode }) {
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
      back: page.back,
      title,
      titleLoading,
      parents: hasTitle ? (levels?.parents ?? []) : [],
      section: hasTitle ? levels?.section : undefined,
      onLeave: levels?.onLeave,
    };
  }, [page, levels]);
  return (
    <SlotContext.Provider value={slot}>
      <CurrentContext.Provider value={current}>{children}</CurrentContext.Provider>
    </SlotContext.Provider>
  );
}

/** The page's Back, title and levels handed to the enclosing `ColumnBackSlot`, or `null` (no Back, or no slot). */
export function useColumnCrumbs(): ColumnCrumbs | null {
  return useContext(CurrentContext);
}

/** The page's Back handed to the enclosing `ColumnBackSlot`, or `null` (none, or no slot). */
export function useColumnBack(): ColumnBack | null {
  return useContext(CurrentContext)?.back ?? null;
}

/**
 * For window chrome opened from inside a column (a modal, a drawer): a page title in it
 * keeps its own Back. Context crosses a portal.
 */
export function ColumnBackSlotReset({ children }: { children: ReactNode }) {
  return <SlotContext.Provider value={null}>{children}</SlotContext.Provider>;
}

const noSubscription = () => () => undefined;

/** What `TitleBlock` hands along with its Back. */
export interface ColumnPageTitle {
  title?: string;
  loading?: boolean;
}

/**
 * `TitleBlock`'s side: inside an enabled slot, registers `back` (and the page's title) there and answers `true`
 * (the caller draws no Back); otherwise `false`. The entry is registered once per mount and updated in place when
 * the label or the title changes; it calls the latest `onClick`, so a caller passing a new function each render
 * does not register again on every render.
 *
 * While hydrating it answers as the server drew the page (the slot's first `enabled`): the
 * host may turn the slot off before a page under a later Suspense boundary hydrates (a
 * phone, the compact layout, known only once the window is read), and markup that differs
 * from the server's would throw the boundary away. React renders again with the current
 * value right after.
 */
export function useHandColumnBack(back: ColumnBack | undefined, page?: ColumnPageTitle): boolean {
  const slot = useContext(SlotContext);
  const enabled = useSyncExternalStore(
    noSubscription,
    () => slot?.enabled ?? false,
    () => slot?.initialEnabled ?? false,
  );
  const registerPage = slot?.registerPage;
  const latest = useRef(back);
  useEffect(() => {
    latest.current = back;
  });
  const hasBack = back !== undefined;
  const label = back?.label;
  const title = page?.title || undefined;
  const titleLoading = !!page?.loading;
  const entry = useMemo<ColumnBack>(() => ({ label, onClick: () => latest.current?.onClick() }), [label]);
  const value = useMemo<PageValue>(() => ({ back: entry, title, titleLoading }), [entry, title, titleLoading]);
  // Read when registering: the latest value without registering again when it changes (an update does that).
  const valueRef = useRef(value);
  useEffect(() => {
    valueRef.current = value;
  });
  const registration = useRef<Registration<PageValue> | null>(null);
  useEffect(() => {
    if (!registerPage || !enabled || !hasBack) return undefined;
    const handle = registerPage(valueRef.current);
    registration.current = handle;
    return () => {
      registration.current = null;
      handle.remove();
    };
  }, [registerPage, enabled, hasBack]);
  useEffect(() => {
    registration.current?.update(value);
  }, [value]);
  return enabled && hasBack;
}

/**
 * A page's levels between its column's module and itself, for the header's breadcrumbs (CU-17tkuw6dnq7): the
 * device a remote shell belongs to. Pass them outermost first; a level whose name is still read with
 * `loading: true`, one that failed to load not at all. `onLeave` runs before a crumb takes the user off the page
 * (what the page's own Back does on the way out, a session to end).
 *
 * `current` names the page's own crumb when its title would repeat a level: an edit page titled with its record's
 * name passes the record as its level and `current: 'Edit'` ("Policies / Disk check / Edit").
 *
 * `section` replaces the column's module as the first crumb, for a page reached from another module than its path's
 * (a device Trash opened for a customer: "Customers / Acme / Trash"). A level's `onClick` replaces the host's click.
 *
 * Inside an enabled `ColumnBackSlot` only; elsewhere it does nothing. Registered once per mount and updated in
 * place; a new array with the same levels each render changes nothing.
 */
export function useColumnParents(
  parents: readonly ColumnParent[],
  options?: { onLeave?: () => void; current?: string; section?: ColumnSection },
): void {
  const slot = useContext(SlotContext);
  const registerParents = slot?.registerParents;
  const enabled = !!slot?.enabled;
  const latestOnLeave = useRef(options?.onLeave);
  const latestParents = useRef(parents);
  useEffect(() => {
    latestOnLeave.current = options?.onLeave;
    latestParents.current = parents;
  });
  const hasOnLeave = options?.onLeave !== undefined;
  const current = options?.current || undefined;
  const sectionLabel = options?.section?.label;
  const sectionHref = options?.section?.href;
  // The levels by what they draw (and whether they click their own way), so a new array each render is the same value.
  const key = JSON.stringify(parents.map(parent => [parent.label, parent.href, !!parent.loading, !!parent.onClick]));
  const value = useMemo<ParentsValue>(
    () => ({
      parents: (JSON.parse(key) as [string, string, boolean, boolean][]).map(([label, href, loading, clicks], i) => {
        const level: ColumnParent = loading ? { label, href, loading } : { label, href };
        // The latest click of the level at this place: a new function each render registers nothing again.
        if (clicks) level.onClick = event => latestParents.current[i]?.onClick?.(event);
        return level;
      }),
      onLeave: hasOnLeave ? () => latestOnLeave.current?.() : undefined,
      current,
      section:
        sectionLabel !== undefined && sectionHref !== undefined
          ? { label: sectionLabel, href: sectionHref }
          : undefined,
    }),
    [key, hasOnLeave, current, sectionLabel, sectionHref],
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
