'use client';

import { useMemo } from 'react';
import { cn } from '../../../utils/cn';
import { openInNewTab } from '../../../utils/open-in-new-tab';
import { ArrowRightUpIcon } from '../../icons-v2-generated/arrows/arrow-right-up-icon';
import { Button } from '../../ui/button';
import {
  type ColumnDef,
  type ColumnFiltersState,
  DataTable,
  type DataTableFilterOption,
  dataTableLoadingRows,
  GRID_ACTION_COLUMN_SIZE,
  GRID_MIN_WIDTH,
  type Row,
  type TableMetaRow,
  tableMetaRowLayout,
  useDataTable,
} from '../../ui/data-table';
import { useLoadingScope } from '../../ui/loading-scope';
import { GRID_ACTION_BUTTON_CLASS } from '../feature-table-grid-cells';
import { dataTableLayoutProps, type FeatureTableLayoutProps } from '../feature-table-layout';
import {
  SingleCustomerTenantsTableView,
  type SingleCustomerTenantsTableViewProps,
} from './single-customer-tenants-table-view';
import { TenantAccessCell } from './tenant-access-cell';
import { TenantCell } from './tenant-cell';
import { TenantCustomerCell } from './tenant-customer-cell';
import {
  TenantAccessGridCell,
  TenantCustomersGridCell,
  TenantGridCell,
  TenantLicensesGridCell,
} from './tenant-grid-cells';
import { TenantLicensesCell } from './tenant-licenses-cell';
import type { MultiCustomerTenantRow } from './tenant-row';
import { TENANT_COLUMNS, type TenantsTableColumn } from './tenants-table-columns';

const getRowId = (row: MultiCustomerTenantRow) => row.id;

const columnMeta = ({ width, hideAt, align }: TenantsTableColumn) => ({ width, hideAt, align });

/** A tenant still being read: a row the table keys, every field a cell shows empty (each draws its loading form). */
const loadingTenant = (id: string): MultiCustomerTenantRow => ({
  id,
  name: '',
  provider: '',
  customers: [{ name: '' }],
  accessState: '',
});

/** The row's open-in-new-tab button: static chrome, drawn real and inert while the row is read. */
function OpenTenantButton({ href, name, grid = false }: { href: string; name: string; grid?: boolean }) {
  const loading = useLoadingScope();
  return (
    // The row itself is the details link; a nested `<a>` is invalid, so this opens the same href.
    <div data-no-row-click className="pointer-events-auto flex items-center justify-end">
      <Button
        onClick={loading ? undefined : openInNewTab(href)}
        disabled={loading}
        // In the grid the action is a bare 40px icon button: the cell is its frame.
        variant={grid ? 'transparent' : 'outline'}
        size="icon"
        leftIcon={<ArrowRightUpIcon className="h-5 w-5" />}
        aria-label={`Open ${name} in new tab`}
        className={grid ? GRID_ACTION_BUTTON_CLASS : 'bg-ods-card'}
      />
    </div>
  );
}

/** The columns whose header carries a funnel (Figma 3036-4860). */
export const TENANTS_TABLE_FILTER_COLUMNS = ['tenant', 'customer', 'licenses', 'access'] as const;

export type TenantsTableFilterColumn = (typeof TENANTS_TABLE_FILTER_COLUMNS)[number];

/** Each column's funnel: what it offers, what is ticked. The host narrows the rows; the view only draws. */
export interface TenantsTableFilters {
  /** A column the host leaves out has no funnel; one with no options draws its bare label. */
  options: Partial<Record<TenantsTableFilterColumn, DataTableFilterOption[]>>;
  selections: Readonly<Record<TenantsTableFilterColumn, readonly string[]>>;
  onChange: (next: Record<TenantsTableFilterColumn, string[]>) => void;
  /** The options are in flight: the funnels draw, inert. */
  pending?: boolean;
}

/**
 * Click handler that opens `href` in a new tab. The row is itself the details
 * link and an `<a>` cannot be nested in an `<a>`, so the button opens it by script.
 */
interface MultiCustomerTenantsTableViewProps extends FeatureTableLayoutProps {
  /** A directory per row that serves any number of customers, with its licences and the column funnels. */
  variant: 'multi-customer';
  rows: MultiCustomerTenantRow[];
  /** Where a row leads: the row is a link to it, and its last cell opens it in a new tab. */
  getHref: (row: MultiCustomerTenantRow) => string;
  /** The search the rows answer; named by the "no match" message. */
  search?: string;
  /** The funnels of the column headers. Absent: none, as on the product page. */
  filters?: TenantsTableFilters;
  /** The rows on screen are the previous result of a search still loading: they dim. */
  isPending?: boolean;
  /** All matching tenants, loaded or not. Default: the rows given. */
  totalCount?: number;
  stickyHeaderOffset?: string;
  skeletonRows?: number;
  hasNextPage?: boolean;
  isFetchingNextPage?: boolean;
  onLoadMore?: () => void;
  /**
   * The row above the table. A paged list passes its `pager` (`useCursorPager` `footerProps`: First · Previous · Next,
   * with the range "21–40 of 120 results"), which replaces the load-more footer; a list that refetches its page passes
   * the auto-refresh picker as `actions`. The pager waits while `isPending` on its own.
   */
  metaRow?: TableMetaRow;
  /** The clock "Last read" is relative to. Default: the moment of the render. */
  now?: Date;
}

/** The single-customer list unless `variant` is 'multi-customer', the one that takes funnels and needs its own rows. */
export type TenantsTableViewProps = SingleCustomerTenantsTableViewProps | MultiCustomerTenantsTableViewProps;

/** The tenants list, in the layout its `variant` names. */
export function TenantsTableView(props: TenantsTableViewProps) {
  return props.variant === 'multi-customer' ? (
    <MultiCustomerTenantsTableView {...props} />
  ) : (
    <SingleCustomerTenantsTableView {...props} />
  );
}

/** The rows a loading tenants table draws when the host states none (a typical page of tenants). */
const TENANTS_TABLE_SKELETON_ROWS = 20;

/** The tenants list: tenant, customers, licences, access state and a way into each tenant's details. */
function MultiCustomerTenantsTableView({
  rows,
  getHref,
  search = '',
  filters,
  isPending = false,
  totalCount,
  stickyHeaderOffset,
  skeletonRows = TENANTS_TABLE_SKELETON_ROWS,
  hasNextPage = false,
  isFetchingNextPage = false,
  onLoadMore,
  metaRow: metaRowGiven,
  now,
  layout = 'cards',
  tableMaxHeight,
  tableSettings,
}: MultiCustomerTenantsTableViewProps) {
  const filterOptions = filters?.options;
  const filtersPending = filters?.pending ?? false;
  const columns = useMemo<ColumnDef<MultiCustomerTenantRow>[]>(() => {
    /**
     * A column's funnel, while the host offers one. Declared with no options too: below lg only a filtered column keeps
     * its header, and the column filter draws the bare label when there is nothing to choose.
     */
    const funnel = (id: TenantsTableFilterColumn) => {
      const options = filterOptions?.[id];
      return options ? { filter: { options, pending: filtersPending } } : {};
    };
    // Each data column states what the grid layout reads beside the card layout's `meta.width`: a `size`, a `minSize`
    // where the cell holds more than text, a one-line `gridCell` and a `label` for the settings menu.
    return [
      {
        id: TENANT_COLUMNS.tenant.id,
        header: TENANT_COLUMNS.tenant.header,
        cell: ({ row }: { row: Row<MultiCustomerTenantRow> }) => (
          <TenantCell provider={row.original.provider} name={row.original.name} domain={row.original.domain} />
        ),
        enableSorting: false,
        size: 320,
        minSize: GRID_MIN_WIDTH.icon,
        meta: {
          ...columnMeta(TENANT_COLUMNS.tenant),
          ...funnel('tenant'),
          label: 'Tenant',
          gridCell: ({ row }) => (
            <TenantGridCell provider={row.original.provider} name={row.original.name} domain={row.original.domain} />
          ),
        },
      },
      {
        id: TENANT_COLUMNS.customer.id,
        header: TENANT_COLUMNS.customer.header,
        cell: ({ row }: { row: Row<MultiCustomerTenantRow> }) => (
          <TenantCustomerCell
            customers={row.original.customers}
            userCount={row.original.userCount}
            unattributedUserCount={row.original.unattributedUserCount}
            neverRead={row.original.lastReadAt == null && row.original.userCount == null}
          />
        ),
        enableSorting: false,
        size: 300,
        minSize: GRID_MIN_WIDTH.media,
        meta: {
          ...columnMeta(TENANT_COLUMNS.customer),
          ...funnel('customer'),
          label: 'Customers',
          gridSecondLine: true,
          gridCell: ({ row }) => (
            <TenantCustomersGridCell
              customers={row.original.customers}
              userCount={row.original.userCount}
              unattributedUserCount={row.original.unattributedUserCount}
              neverRead={row.original.lastReadAt == null && row.original.userCount == null}
            />
          ),
        },
      },
      {
        id: TENANT_COLUMNS.licenses.id,
        header: TENANT_COLUMNS.licenses.header,
        cell: ({ row }: { row: Row<MultiCustomerTenantRow> }) => (
          <TenantLicensesCell licenses={row.original.licenses} />
        ),
        enableSorting: false,
        size: 200,
        meta: {
          ...columnMeta(TENANT_COLUMNS.licenses),
          ...funnel('licenses'),
          label: 'Licences',
          gridSecondLine: true,
          gridCell: ({ row }) => <TenantLicensesGridCell licenses={row.original.licenses} />,
        },
      },
      {
        id: TENANT_COLUMNS.access.id,
        header: TENANT_COLUMNS.access.header,
        cell: ({ row }: { row: Row<MultiCustomerTenantRow> }) => (
          <TenantAccessCell
            accessState={row.original.accessState}
            lastReadAt={row.original.lastReadAt}
            syncPaused={row.original.syncPaused}
            now={now}
          />
        ),
        enableSorting: false,
        size: 260,
        meta: {
          ...columnMeta(TENANT_COLUMNS.access),
          ...funnel('access'),
          label: 'Access',
          gridSecondLine: true,
          gridCell: ({ row }) => (
            <TenantAccessGridCell
              accessState={row.original.accessState}
              lastReadAt={row.original.lastReadAt}
              syncPaused={row.original.syncPaused}
              now={now}
            />
          ),
        },
      },
      {
        id: TENANT_COLUMNS.open.id,
        cell: ({ row }: { row: Row<MultiCustomerTenantRow> }) => (
          <OpenTenantButton href={getHref(row.original)} name={row.original.name} />
        ),
        enableSorting: false,
        // An action column of the grid, kept by hand: `actionColumn()` would replace the card layout's `meta`.
        size: GRID_ACTION_COLUMN_SIZE,
        meta: {
          ...columnMeta(TENANT_COLUMNS.open),
          gridKind: 'action',
          gridCell: ({ row }) => <OpenTenantButton href={getHref(row.original)} name={row.original.name} grid />,
        },
      },
    ];
  }, [getHref, now, filterOptions, filtersPending]);

  // A page's loading scope: the table holds one page of placeholder rows, drawn with the real cells (`loadingCells`).
  const loading = useLoadingScope();
  const loadingRows = useMemo(
    () => (loading ? dataTableLoadingRows(skeletonRows, loadingTenant) : null),
    [loading, skeletonRows],
  );
  const selections = filters?.selections;
  const onFiltersChange = filters?.onChange;
  const columnFilters = useMemo<ColumnFiltersState>(
    () =>
      TENANTS_TABLE_FILTER_COLUMNS.flatMap(id =>
        selections && selections[id].length > 0 ? [{ id, value: selections[id] }] : [],
      ),
    [selections],
  );
  const table = useDataTable<MultiCustomerTenantRow>({
    data: loadingRows ?? rows,
    columns,
    getRowId,
    enableSorting: false,
    state: { columnFilters },
    onColumnFiltersChange: updater => {
      const next = typeof updater === 'function' ? updater(columnFilters) : updater;
      const picked = (id: TenantsTableFilterColumn) => {
        const value = next.find(filter => filter.id === id)?.value;
        return Array.isArray(value) ? (value as string[]) : [];
      };
      const selected = Object.fromEntries(TENANTS_TABLE_FILTER_COLUMNS.map(id => [id, picked(id)]));
      onFiltersChange?.(selected as Record<TenantsTableFilterColumn, string[]>);
    },
  });

  const rowCount = <DataTable.RowCount itemName="result" totalCount={totalCount ?? rows.length} loading={loading} />;
  // While the next page is read the rows on screen are the last page's: the pager's buttons wait (the range stays).
  const metaRow = metaRowGiven && { ...metaRowGiven, loading: !!metaRowGiven.loading || isPending };
  const { paged, drawn } = tableMetaRowLayout(metaRow, { rowCount: rows.length, loading, grid: layout === 'grid' });

  return (
    // Dim, don't unmount, the stale rows while a deferred search refetches.
    <div className={cn('transition-opacity duration-200', isPending && 'opacity-60')}>
      <DataTable table={table} {...dataTableLayoutProps({ layout, tableMaxHeight, tableSettings })}>
        {/* The row above the table: the grid's results count (the card header carries its own in `rightSlot`), or on a
            paged list the page's range with the pager, and the host's controls. */}
        {drawn && (
          <DataTable.MetaRow
            metaRow={metaRow}
            paged={paged}
            totalCount={totalCount}
            loading={loading}
            count={rowCount}
          />
        )}
        <DataTable.Header
          stickyHeader={stickyHeaderOffset !== undefined ? true : undefined}
          stickyHeaderOffset={stickyHeaderOffset}
          rightSlot={drawn ? undefined : rowCount}
        />
        <DataTable.Body
          loadingCells
          skeletonRows={skeletonRows}
          emptyState={{
            title: 'No tenants match',
            description: search
              ? `Nothing matches "${search}". Try a different name, domain or customer.`
              : 'Nothing matches the selected filters. Try adjusting them.',
          }}
          rowClassName="mb-[var(--spacing-system-xxs)]"
          rowHref={getHref}
        />
        {!paged && rows.length > 0 && onLoadMore && (
          <DataTable.InfiniteFooter
            hasNextPage={hasNextPage}
            isFetchingNextPage={isFetchingNextPage}
            onLoadMore={onLoadMore}
          />
        )}
      </DataTable>
    </div>
  );
}
