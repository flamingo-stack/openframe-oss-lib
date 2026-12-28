'use client';

import { createContext, type ReactNode, useContext, useMemo } from 'react';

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
