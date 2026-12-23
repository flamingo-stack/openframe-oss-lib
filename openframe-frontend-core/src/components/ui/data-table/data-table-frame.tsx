'use client';

import { createContext, type ReactNode, useContext, useMemo } from 'react';
import { useStickyToolbar } from '../../../hooks/ui/use-sticky-toolbar';
import { cn } from '../../../utils/cn';

/**
 * Where the page's own pinned chrome ends: a pinned toolbar and a pinned column header stick this far below the top
 * of their scroll area. `0px` until the page pins something of its own above its tables (a fixed page header or tab
 * bar sets it), and reset to `0px` inside window chrome that scrolls on its own (`.ods-viewport-layer`: a modal).
 */
export const TABLE_PIN_TOP_VAR = '--table-pin-top';

/** A pinned toolbar's top: right under the page's pinned chrome. */
export const TABLE_PIN_TOP_CLASS = 'top-[var(--table-pin-top,0px)]';

/** A column header pinned under a frame's toolbar: the page's pinned chrome plus the toolbar's measured height. */
export const TABLE_PIN_UNDER_TOOLBAR_CLASS = 'top-[calc(var(--table-pin-top,0px)+var(--sticky-toolbar-h,0px))]';

/**
 * On the rows under a pinned header: a control the keyboard focuses stops below the pinned strip (the page's chrome,
 * the toolbar, the 48px header with its line, 3px for the focus ring), never under it (WCAG 2.2, 2.4.11). On the
 * controls themselves, because a scroll margin is not inherited.
 */
export const TABLE_PINNED_FOCUS_CLASS =
  '[&_:is(a,button,input,[tabindex])]:scroll-mt-[calc(var(--table-pin-top,0px)+var(--sticky-toolbar-h,0px)+3.25rem)]';

/** The same in a grid table with a height of its own: only its header is pinned over the rows. */
export const TABLE_FIXED_FOCUS_CLASS = '[&_:is(a,button,input,[tabindex])]:scroll-mt-[3.25rem]';

interface DataTablePinningValue {
  /** Column headers pin when the table does not say otherwise. */
  stickyHeader: boolean;
}

const DataTablePinningContext = createContext<DataTablePinningValue>({ stickyHeader: false });

export interface DataTablePinningProps {
  /** Pin every column header under it that does not pass `stickyHeader` itself. */
  stickyHeader?: boolean;
  children: ReactNode;
}

/**
 * The app's default for pinned column headers. Without it (the default) a header pins only where its table asks
 * (`stickyHeader`) or sits in a `DataTable.Frame`; under `<DataTablePinning stickyHeader>` every header pins, unless
 * its table passes `stickyHeader={false}`. Mount it once, around the app's pages.
 */
export function DataTablePinning({ stickyHeader = true, children }: DataTablePinningProps) {
  const value = useMemo(() => ({ stickyHeader }), [stickyHeader]);
  return <DataTablePinningContext.Provider value={value}>{children}</DataTablePinningContext.Provider>;
}

/** Whether the app pins column headers by default: a view of the lib then pins its own toolbar with them. */
export function useDataTablePinningDefault(): boolean {
  return useContext(DataTablePinningContext).stickyHeader;
}

interface DataTableFrameValue {
  /** For a toolbar drawn by its own component: attach it to the toolbar element, which then sets the header's offset. */
  toolbarRef: (node: HTMLDivElement | null) => void;
}

const DataTableFrameContext = createContext<DataTableFrameValue | null>(null);

/** The frame around this table, or `null`: a custom toolbar takes `toolbarRef` from it. */
export function useDataTableFrame(): DataTableFrameValue | null {
  return useContext(DataTableFrameContext);
}

export interface DataTableFrameProps {
  className?: string;
  children: ReactNode;
}

/**
 * A table and the toolbar above it, pinned together: the toolbar (`DataTable.Frame.Toolbar`, or a custom one with the
 * frame's `toolbarRef`) sticks at the top of the scroll area, and every column header inside pins flush under it.
 * The toolbar can sit in another component than the table; both only have to be inside the frame, and the toolbar a
 * direct child of it, because a sticky element sticks only while its parent box is in view.
 */
function DataTableFrameRoot({ className, children }: DataTableFrameProps) {
  const { toolbarRef, containerStyle } = useStickyToolbar();
  const value = useMemo(() => ({ toolbarRef }), [toolbarRef]);
  return (
    <DataTableFrameContext.Provider value={value}>
      <div data-table-frame className={className} style={containerStyle}>
        {children}
      </div>
    </DataTableFrameContext.Provider>
  );
}

export interface DataTableFrameToolbarProps {
  className?: string;
  children: ReactNode;
}

/** The frame's pinned toolbar: page-coloured, over the rows that scroll under it. Its height sets the header's offset. */
function DataTableFrameToolbar({ className, children }: DataTableFrameToolbarProps) {
  const frame = useDataTableFrame();
  return (
    <div
      ref={frame?.toolbarRef}
      data-table-frame-toolbar
      className={cn('sticky z-20 bg-ods-bg', TABLE_PIN_TOP_CLASS, className)}
    >
      {children}
    </div>
  );
}

/** Whether the headers around these rows pin (a frame, or the app's default): their focus then clears the strip. */
export function useDataTableRowsPinned(): boolean {
  const byDefault = useDataTablePinningDefault();
  return useDataTableFrame() != null || byDefault;
}

export const DataTableFrame = Object.assign(DataTableFrameRoot, { Toolbar: DataTableFrameToolbar });

/**
 * A column header's pinning, each field from the table when it passes one, otherwise from the frame around it, then
 * the app's default (`DataTablePinning`). A wrapper that has nothing to say forwards `undefined`, never its own
 * `true` / `false`: a value it sets wins over the frame and the default.
 */
export function useDataTableHeaderPinning(
  stickyHeader: boolean | undefined,
  stickyHeaderOffset: string | undefined,
): { stickyHeader: boolean; stickyHeaderOffset: string } {
  const pinning = useContext(DataTablePinningContext);
  const frame = useContext(DataTableFrameContext);
  return {
    stickyHeader: stickyHeader ?? (frame != null || pinning.stickyHeader),
    stickyHeaderOffset: stickyHeaderOffset ?? (frame != null ? TABLE_PIN_UNDER_TOOLBAR_CLASS : TABLE_PIN_TOP_CLASS),
  };
}
