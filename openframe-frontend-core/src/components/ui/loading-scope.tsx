'use client';

/**
 * A page's loading state, drawn by its own components. THE RULE: every component that shows read data has its own
 * `<Name>Skeleton` (the same layout, sharing the component's class constants, its static copy drawn for real and
 * every read part a skeleton shape), and decides in ONE place when it is loading:
 *
 *   if (useLoadingScope() || <its own data is not here yet>) return <NameSkeleton … />;
 *
 * Inside `LoadingScope` (which a page wraps around its loading state) every component is therefore its skeleton,
 * and the same skeleton shows while it fetches on the client. Nothing in a scope fetches, writes, or draws invented
 * words.
 */
import { createContext, type ElementType, Fragment, useContext, type ReactNode } from 'react';
import { cn } from '../../utils/cn';

const LoadingScopeContext = createContext(false);

/** A loading REGION: its children drawn as their own loading state, in an element of its own that is inert and hidden
 *  from assistive technology while it loads (the page's loading region announces it once). `loading` (default true)
 *  turns it on and off without changing the tree, so content that finishes loading is not remounted; a false never
 *  cancels an outer scope. `as` is the element (default `div`; a `contents` box keeps a flex parent's layout). The
 *  scope that starts a loading state (no outer one) is also busy (`aria-busy`). A component's own switch, with no
 *  element of its own, is `LoadingWhen`. */
export function LoadingScope({
  children,
  className,
  loading = true,
  as: Tag = 'div',
}: {
  children: ReactNode;
  className?: string;
  loading?: boolean;
  as?: ElementType;
}) {
  const outer = useContext(LoadingScopeContext);
  const on = outer || loading;
  return (
    <LoadingScopeContext.Provider value={on}>
      <Tag
        aria-busy={on && !outer ? 'true' : undefined}
        aria-hidden={on || undefined}
        inert={on || undefined}
        className={cn(on && 'pointer-events-none select-none', className)}
      >
        {children}
      </Tag>
    </LoadingScopeContext.Provider>
  );
}

/** Whether the component draws as its own loading state (its `<Name>Skeleton`). */
export function useLoadingScope(): boolean {
  return useContext(LoadingScopeContext);
}

/**
 * THE loading switch, named `loading` like every loading switch (Radix Themes' and Chakra's `Skeleton loading`): its
 * children drawn as their own loading state while `loading`, where each draws its own skeleton, else as they are. No
 * element of its own, so the markup does not change. Always rendered and only switched, so the children are never
 * remounted when the read answers, and an outer loading scope still holds. A component switches its OWN markup with
 * it, from its own `loading` prop; a component that takes `loading` is handed it rather than wrapped:
 *
 *   function Panel({ data, loading = false }) { return <LoadingWhen loading={loading}>…</LoadingWhen> }
 */
export function LoadingWhen({
  loading,
  label,
  as,
  className,
  children,
}: {
  loading: boolean;
  /**
   * The read is announced: with a label the component draws ONE region element (`as`, `className`), always mounted,
   * and a polite status reads the label while `loading` (silent inside an outer scope, which has said it), the same
   * region `LoadingFallback` draws. Without one it stays bare: no element of its own.
   */
  label?: string;
  /** The region's element when `label` is given (a `contents` box keeps a flex parent's layout). */
  as?: ElementType;
  className?: string;
  children: ReactNode;
}) {
  const outer = useLoadingScope();
  if (label === undefined)
    return <LoadingScopeContext.Provider value={outer || loading}>{children}</LoadingScopeContext.Provider>;
  return (
    <AnnouncedLoadingScope label={label} loading={loading} as={as} className={className}>
      {children}
    </AnnouncedLoadingScope>
  );
}

/**
 * THE announced loading region: a `LoadingScope` element (busy, inert, hidden from assistive technology while on)
 * with the one polite status beside it, outside the hidden region so it is still read, left out inside an outer scope
 * and while it is not loading. `LoadingFallback` (always on) and a labelled `LoadingWhen` (switched by its read) draw
 * it. `status={false}`: no announcement (an inline part).
 */
export function AnnouncedLoadingScope({
  label,
  status = true,
  loading = true,
  as,
  className,
  children,
}: {
  label: string;
  status?: boolean;
  loading?: boolean;
  as?: ElementType;
  className?: string;
  children: ReactNode;
}) {
  const outer = useLoadingScope();
  // The status follows the content, so in a `space-y-*` stack it never pushes the content down (see LoadingRegion).
  return (
    <>
      <LoadingScope loading={loading} as={as} className={className}>
        {children}
      </LoadingScope>
      {status && loading && !outer && <LoadingStatus label={label} />}
    </>
  );
}

/**
 * A static control (a button, a menu trigger, a toggle: copy the component owns, never read data) drawn for real while
 * its subject is read: wrapped inert and hidden from assistive technology, so it cannot act on data that is not there
 * yet. THE one wrapper for it. The wrapper is always rendered and only switched (`loading`), so the control is never
 * remounted when the read answers. `className` is the wrapper's box (default `inline-flex shrink-0`, the size of the
 * control; `contents` keeps a flex parent's layout).
 *
 *   <InertWhileLoading loading={loading}><Button onClick={onOpen}>Open</Button></InertWhileLoading>
 */
export function InertWhileLoading({
  loading = true,
  className = 'inline-flex shrink-0',
  children,
}: {
  loading?: boolean;
  className?: string;
  children: ReactNode;
}) {
  return (
    <span inert={loading || undefined} aria-hidden={loading || undefined} className={className}>
      {children}
    </span>
  );
}

/** The handler a control drawn inert while its subject is read is given: it is never called (the control is inert).
 *  THE one such handler, so a loading form never declares its own no-op. */
export const LOADING_NOOP = (): void => undefined;

/** The one polite status a loading state is read as (visually hidden): the region's, and a fallback's beside its hidden content. */
export function LoadingStatus({ label }: { label: string }) {
  return (
    <span role="status" aria-live="polite" className="sr-only">
      {label}
    </span>
  );
}

/**
 * The `data-*` attributes among a component's props, for its skeleton: a list item's skeleton carries the same
 * markers the loaded item carries (`data-loading-item` first), so the page's height gate counts both forms alike.
 * THE one way a component hands its markers to its own skeleton (`<RowSkeleton {...loadingItemProps(props)} />`).
 */
export function loadingItemProps(props: object): { [key: `data-${string}`]: unknown } {
  return Object.fromEntries(Object.entries(props).filter(([key]) => key.startsWith('data-')));
}

/**
 * A list's items while the list is read: `count` of them, each drawn by `children(index)` (keyed here, so the caller
 * writes no key). THE one way a skeleton draws N items: the count is the list's own page size, limit or declared
 * typical constant, never a literal typed here, and each item carries the list's markers (`data-loading-item`, through
 * `loadingItemProps`), like the loaded item.
 *
 *   <LoadingItems count={pageSize}>{() => <RowSkeleton data-loading-item />}</LoadingItems>
 */
export function LoadingItems({ count, children }: { count: number; children: (index: number) => ReactNode }) {
  return (
    <>
      {Array.from({ length: count }, (_, index) => (
        <Fragment key={index}>{children(index)}</Fragment>
      ))}
    </>
  );
}
