'use client';

import type { ReactNode } from 'react';
import { cn } from '../../../../utils/cn';
import { DataTable } from '../../../ui';
import { useDataTablePinningDefault } from '../../../ui/data-table/data-table-pinning';
import { DevicesFilterToolbar, type DevicesFilterToolbarProps } from '../devices-filter-toolbar';

/** The card's search row and table: a frame where the app pins its headers, so the two pin together; else a plain box. */
export function PickerTableFrame({ children }: { children: ReactNode }) {
  const className = 'flex flex-col gap-[var(--spacing-system-m)] p-[var(--spacing-system-m)]';
  if (!useDataTablePinningDefault()) return <div className={className}>{children}</div>;
  return <DataTable.Frame className={className}>{children}</DataTable.Frame>;
}

/**
 * The picker's search row. Pinned, it is drawn over the card's own padding and the gap to the table (the negative
 * margins give both back), so it stands where the unpinned row does and no row shows around it.
 */
export function PickerToolbar({
  roundTop,
  ...props
}: Omit<DevicesFilterToolbarProps, 'sticky' | 'toolbarRef'> & {
  /** Nothing above it in the card: its ground follows the card's top corners. */
  roundTop: boolean;
}) {
  const toolbar = <DevicesFilterToolbar {...props} sticky={false} />;
  if (!useDataTablePinningDefault()) return toolbar;
  return (
    <DataTable.Frame.Toolbar
      className={cn('-m-[var(--spacing-system-m)] p-[var(--spacing-system-m)]', roundTop && 'rounded-t-[5px]')}
    >
      {toolbar}
    </DataTable.Frame.Toolbar>
  );
}
