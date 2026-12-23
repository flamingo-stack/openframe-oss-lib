'use client';

import { createContext, type ReactNode, useContext, useMemo } from 'react';
import { useStickyToolbar } from '../../../hooks/ui/use-sticky-toolbar';
import { cn } from '../../../utils/cn';
import { useDataTablePinningDefault } from './data-table-pinning';
import { TABLE_PIN_TOP_CLASS, TABLE_PIN_UNDER_TOOLBAR_CLASS } from './pin-classes';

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
  const byDefault = useDataTablePinningDefault();
  const frame = useContext(DataTableFrameContext);
  return {
    stickyHeader: stickyHeader ?? (frame != null || byDefault),
    stickyHeaderOffset: stickyHeaderOffset ?? (frame != null ? TABLE_PIN_UNDER_TOOLBAR_CLASS : TABLE_PIN_TOP_CLASS),
  };
}
