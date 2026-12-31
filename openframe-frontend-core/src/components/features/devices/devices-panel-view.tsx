'use client';

import type { ReactNode, RefObject } from 'react';
import { useStickyToolbar } from '../../../hooks/ui/use-sticky-toolbar';
import { cn } from '../../../utils/cn';
import { AlertTriangleIcon } from '../../icons-v2-generated';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';
import {
  Alert,
  type ColumnDef,
  type ColumnFiltersState,
  DataTable,
  type OnChangeFn,
  type PageActionButton,
  PageLayout,
  TabSelector,
  type DataTableLayout,
  type DataTableSettings,
} from '../../ui';
// The meta row's own module, not the data-table barrel: the barrel reaches `features/index` (the column filter), and a
// view of `features` importing it changes the order the ui barrel loads in, leaving its re-exports half-filled.
import { type TableMetaRow, tableMetaRowLayout } from '../../ui/data-table/data-table-meta-row';
import { TABLE_PIN_UNDER_PAGE_TOOLBAR_CLASS } from '../../ui/data-table/pin-classes';
import { useLoadingScope } from '../../ui/loading-scope';
import { type DeviceFilterColumn, getDeviceFilterColumns } from './device-filter-options';
import { useDeviceStatusDisplay } from './device-status-display';
import { DevicesFilterToolbar, type DevicesFilterToolbarProps } from './devices-filter-toolbar';
import { DevicesGrid } from './devices-grid';
import { DevicesGridFilters, type DevicesGridFiltersProps } from './devices-grid-filters';
import { DEVICE_VIEW_MODE_ITEMS } from './devices-panel-header';
import { DevicesTableBody } from './devices-table-body';
import type { DeviceFilters, DeviceRow } from './types';

export type DevicesViewMode = 'table' | 'grid';

const NO_FILTERS: Record<string, string[]> = {};
const NO_TAGS: never[] = [];
const NO_FILTER_GROUPS: never[] = [];
const noop = () => {};

/** A toolbar with nothing in it and nothing wired: what a loading panel and a picture draw. */
export const IDLE_DEVICES_TOOLBAR: DevicesFilterToolbarProps = {
  searchValue: '',
  onSearchChange: noop,
  tags: NO_TAGS,
  onTagRemove: noop,
  onClearAll: noop,
  onOpenFilterModal: noop,
  isFilterModalOpen: false,
  onCloseFilterModal: noop,
  filterGroups: NO_FILTER_GROUPS,
  onFilterChange: noop,
  tagFilterKeys: NO_TAGS,
  selectedTags: NO_TAGS,
  onTagsChange: noop,
};

export interface DevicesPanelViewProps<T extends DeviceRow = DeviceRow> {
  /** Page title shown in the PageLayout header. */
  title?: string;
  /** The line under the title (e.g. what the Trash holds). */
  subtitle?: string;
  /** The levels above the page, outermost first (`Home`): where it sits. In an app shell its header draws them. Omitted: no trail. */
  breadcrumbs?: readonly PageBreadcrumbParent[];
  /** The PageLayout wrapper's className, already resolved by the caller. */
  className?: string;
  /**
   * Drawn in place of the panel's own header (title, view switch, actions),
   * for a host that brings its own, such as a page hero.
   */
  headerSlot?: ReactNode;

  viewMode: DevicesViewMode;
  onViewModeChange?: (mode: DevicesViewMode) => void;
  /** Header buttons: see `buildDevicePanelActions`. */
  actions?: PageActionButton[];

  /** The rows to draw, already narrowed. The view never fetches and never filters. */
  devices: T[];
  /**
   * The request has not answered: the header, the view switch and the toolbar
   * are the real ones, locked, and only the rows are skeletons.
   */
  loading?: boolean;
  /**
   * The loading state announces itself, once ("Loading devices"; the table or grid inside it stays quiet).
   * `false` inside another loading region. Default `true`.
   */
  loadingRegion?: boolean;
  /** The rows on screen answer the previous narrowing while the next loads: dimmed, not replaced. */
  isNarrowing?: boolean;
  /** Server-side total for the current narrowing. */
  totalCount?: number;

  /** Facets behind the column funnels and the grid's filter row, from the server. */
  deviceFilters?: DeviceFilters | null;
  /** The filter columns the grid row offers. Defaults to every column of `deviceFilters` not in `hideFilters`. */
  filterColumns?: DeviceFilterColumn[];
  /** Search box, tag chips and the tags modal. Omit for an idle toolbar. */
  toolbar?: DevicesFilterToolbarProps;
  /** The table's column funnels. */
  columnFilters?: ColumnFiltersState;
  onColumnFiltersChange?: OnChangeFn<ColumnFiltersState>;
  /** The grid filter row's selection, keyed by column id, and its writer. */
  gridFilters?: Record<string, string[]>;
  onGridFiltersChange?: (filters: Record<string, string[]>) => void;

  /** The row-actions column: see `getDeviceActionsColumn`. */
  actionsColumn?: ColumnDef<T>;
  /** Column ids to drop from the table (e.g. 'organization' when scoped to one customer). */
  hideColumns?: string[];
  /** Filter keys to drop from the funnels and the grid row; the column itself stays. */
  hideFilters?: string[];
  /** The statuses the status filter offers. Default `DEFAULT_VISIBLE_STATUSES`; the Trash's `TRASH_STATUSES`. */
  statusOptions?: readonly string[];
  /** Adds the USER and SOURCES columns and funnels, for a tenant with directories. Default: neither. */
  directoryColumns?: boolean;
  /**
   * The table's layout: `grid` draws 48px one-line rows in one bordered block at every width (see `DevicesTableBody`).
   * Named apart from the view mode, whose own `grid` is the tile view. Default `cards`.
   */
  tableLayout?: DataTableLayout;
  /** Grid layout: the table's height; `'fill'` makes the table the scroll area (see `DevicesTableBody`). */
  tableMaxHeight?: number | string;
  /** Grid layout: the table's settings (the gear's menu of columns, the saved column layout). */
  tableSettings?: DataTableSettings;
  /** Message shown when the list is empty. */
  emptyMessage?: string;
  /** Drawn instead of the toolbar and the list: the pristine, genuinely empty panel. */
  emptyState?: ReactNode;
  /** The tenant has no customers yet: a banner says a device needs one. */
  noOrganizations?: boolean;

  /**
   * The row above the rows, in the table and in the tiles alike: on a paged list (`pager` given) the page's range
   * with First · Previous · Next in place of the count, and the host's controls (the auto-refresh picker) at its right
   * end. `pager: null` while a paged list's first page is read. A paged list draws no infinite footer and no grid
   * sentinel: `hasNextPage` / `onLoadMore` / `gridSentinelRef` are for a list read page after page.
   */
  metaRow?: TableMetaRow;
  hasNextPage?: boolean;
  isFetchingNextPage?: boolean;
  onLoadMore?: () => void;
  /** The grid's infinite-scroll sentinel. */
  gridSentinelRef?: RefObject<HTMLDivElement | null>;
  /**
   * The host query's page size: a loading table or grid draws one full page, and the next page's skeleton the same.
   * Omitted, the table falls back to its own page size (`DataTable.Body`, `InfiniteFooter`) and the grid to its
   * declared default.
   */
  pageSize?: number;
}

/** A list read page after page: the cards' next page and the sentinel that asks for it. */
interface DevicesTilesScroll {
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  sentinelRef?: RefObject<HTMLDivElement | null>;
}

interface DevicesTilesBodyProps<T extends DeviceRow> {
  devices: T[];
  loading: boolean;
  /** The filter row's columns, its current values and where a change goes. */
  filters: Pick<DevicesGridFiltersProps, 'filterColumns' | 'currentFilters' | 'onFilterChange'>;
  totalCount?: number;
  /** The panel's row above the rows, its `loading` already joined with the narrowing. */
  metaRow?: TableMetaRow;
  scroll: DevicesTilesScroll;
  emptyMessage: string;
  pageSize?: number;
}

/**
 * The tiles view: the filter row, the row above the cards (on a paged list the range and the pager, or the host's
 * controls beside the count), then the cards. With that row drawn the filter row leaves its own count out, so the
 * count is drawn once; a paged list draws no scroll sentinel and no next-page skeleton.
 */
function DevicesTilesBody<T extends DeviceRow>({
  devices,
  loading,
  filters,
  totalCount,
  metaRow,
  scroll,
  emptyMessage,
  pageSize,
}: DevicesTilesBodyProps<T>) {
  const paged = metaRow?.pager !== undefined;
  const { paged: tilesPaged, drawn: showTilesMeta } = tableMetaRowLayout(metaRow, {
    rowCount: devices.length,
    loading,
  });
  return (
    <>
      {/* Loading: the labels are static, so the row holds its height; the
          count is the query's answer and its tail is absolutely positioned,
          so leaving it out moves nothing. */}
      <DevicesGridFilters
        {...filters}
        totalCount={loading || showTilesMeta ? undefined : totalCount}
        isLoading={loading}
      />
      {showTilesMeta && (
        <DataTable.MetaRow
          metaRow={metaRow}
          paged={tilesPaged}
          itemName="device"
          totalCount={loading ? undefined : totalCount}
          rowCount={devices.length}
          loading={loading}
          count={<DataTable.RowCount itemName="device" totalCount={totalCount} loading={loading} />}
        />
      )}
      <DevicesGrid
        devices={devices}
        isLoading={loading}
        loadingRegion={false}
        hasNextPage={!paged && scroll.hasNextPage}
        isFetchingNextPage={!paged && scroll.isFetchingNextPage}
        sentinelRef={paged ? undefined : scroll.sentinelRef}
        emptyMessage={loading ? '' : emptyMessage}
        pageSize={pageSize}
      />
    </>
  );
}

/**
 * The device list as a page: header with the table / grid switch and the
 * actions, the search and tag toolbar, and the rows as a table or as cards.
 *
 * Everything it shows is a prop. The product's container owns the queries and
 * the URL state and maps them here; a fixture passes plain rows. Its loading
 * state is the same component with `loading`: the chrome is the real one,
 * locked, so the page does not move when the rows land.
 */
export function DevicesPanelView<T extends DeviceRow = DeviceRow>({
  title = 'Devices',
  subtitle,
  breadcrumbs,
  className = '',
  headerSlot,
  viewMode,
  onViewModeChange,
  actions,
  devices,
  loading: loadingGiven = false,
  loadingRegion = true,
  isNarrowing = false,
  totalCount,
  deviceFilters = null,
  filterColumns,
  toolbar = IDLE_DEVICES_TOOLBAR,
  columnFilters,
  onColumnFiltersChange,
  gridFilters = NO_FILTERS,
  onGridFiltersChange = noop,
  actionsColumn,
  hideColumns,
  hideFilters,
  statusOptions,
  tableLayout,
  tableMaxHeight,
  tableSettings,
  directoryColumns = false,
  emptyMessage = 'No devices found. Try adjusting your search or filters.',
  emptyState,
  noOrganizations = false,
  metaRow: metaRowGiven,
  hasNextPage = false,
  isFetchingNextPage = false,
  onLoadMore = noop,
  gridSentinelRef,
  pageSize,
}: DevicesPanelViewProps<T>) {
  // One switch: a page's loading scope, or the host's request.
  const scoped = useLoadingScope();
  const loading = scoped || loadingGiven;
  // The view measures its toolbar for the headers pinned under it, unless the host
  // holds the toolbar's ref itself: then they keep the desktop toolbar's 96px.
  const { toolbarRef, containerStyle } = useStickyToolbar();
  const statusDisplay = useDeviceStatusDisplay();
  const measured = toolbar.toolbarRef === undefined;
  // A paged list: the pager replaces the infinite footer and the tiles' sentinel. While a filter or search change
  // resolves, the rows on screen are the last answer's, so the pager waits for the new one (the range stays).
  const paged = metaRowGiven?.pager !== undefined;
  const metaRow = metaRowGiven && { ...metaRowGiven, loading: !!metaRowGiven.loading || isNarrowing };
  const gridColumns =
    filterColumns ??
    getDeviceFilterColumns(deviceFilters, { directoryColumns, statusDisplay, statusOptions }).filter(
      column => !hideFilters?.includes(column.key),
    );

  const list = (
    // The table header and the grid's filters pin flush under the toolbar, whatever
    // its height (the spacing tokens shrink it below the desktop step).
    <div className="contents" style={measured ? containerStyle : undefined}>
      <DevicesFilterToolbar
        {...toolbar}
        toolbarRef={measured ? toolbarRef : toolbar.toolbarRef}
        // `devices(search)` also matches the primary user's name once directories are in play (Figma 865:55733).
        searchPlaceholder={directoryColumns ? 'Search for Devices and Users' : undefined}
        isLoading={loading}
      />
      {viewMode === 'table' ? (
        <DevicesTableBody
          devices={devices}
          isLoading={loading}
          loadingRegion={false}
          emptyMessage={loading ? '' : emptyMessage}
          skeletonRows={pageSize}
          stickyHeaderOffset={TABLE_PIN_UNDER_PAGE_TOOLBAR_CLASS}
          deviceFilters={deviceFilters}
          // Loading: the facets have not answered, which is not "this list has
          // no facets". Without it the empty options read as final and each
          // column's funnel is hidden, so the header grew them when the query
          // landed. Loaded: the facets arrive with the rows, nothing is pending.
          filtersPending={loading || undefined}
          columnFilters={columnFilters}
          onColumnFiltersChange={onColumnFiltersChange}
          actionsColumn={actionsColumn}
          hideColumns={hideColumns}
          layout={tableLayout}
          tableMaxHeight={tableMaxHeight}
          tableSettings={tableSettings}
          directoryColumns={directoryColumns}
          disableColumnFilters={hideFilters}
          statusOptions={statusOptions}
          totalCount={loading ? undefined : totalCount}
          metaRow={metaRow}
          footerSlot={
            loading || paged ? undefined : (
              <DataTable.InfiniteFooter
                hasNextPage={hasNextPage}
                isFetchingNextPage={isFetchingNextPage}
                onLoadMore={onLoadMore}
                skeletonRows={pageSize}
              />
            )
          }
        />
      ) : (
        <DevicesTilesBody
          devices={devices}
          loading={loading}
          filters={{ filterColumns: gridColumns, currentFilters: gridFilters, onFilterChange: onGridFiltersChange }}
          totalCount={totalCount}
          metaRow={metaRow}
          scroll={{ hasNextPage, isFetchingNextPage, sentinelRef: gridSentinelRef }}
          emptyMessage={emptyMessage}
          pageSize={pageSize}
        />
      )}
    </div>
  );

  return (
    <PageLayout
      title={title}
      subtitle={subtitle}
      breadcrumbs={breadcrumbs}
      showHeader={!headerSlot}
      actionsVariant="icon-buttons"
      className={className}
      selector={
        <TabSelector
          value={viewMode}
          onValueChange={value => onViewModeChange?.(value as DevicesViewMode)}
          items={DEVICE_VIEW_MODE_ITEMS}
          disabled={loading}
        />
      }
      actions={actions}
      contentClassName="flex flex-col"
    >
      {headerSlot}
      {/* Inside a page's loading scope the page has announced it already. */}
      {loading && loadingRegion && !scoped && (
        <span role="status" className="sr-only">
          Loading devices
        </span>
      )}
      {noOrganizations && !loading && (
        // Core Alert restyled to the ODS warning tokens. The icon is wrapped in a
        // span so Alert's `[&>svg]` absolute-positioning rules don't apply.
        <Alert className="mb-[var(--spacing-system-l)] flex items-start gap-[var(--spacing-system-m)] rounded-[6px] border-0 bg-ods-warning-secondary text-ods-warning">
          <span className="shrink-0">
            <AlertTriangleIcon className="h-6 w-6" />
          </span>
          <p className="text-h3">Add a customer to connect a new device</p>
        </Alert>
      )}
      {emptyState && !loading ? (
        emptyState
      ) : loading ? (
        // `inert` rather than per-control `disabled`: the toolbar's search field
        // and tag chips have no disabled state of their own, and a focusable
        // input that silently drops what is typed into it is worse than one
        // that cannot be reached at all.
        <div inert>{list}</div>
      ) : (
        // Dimmed, not skeletoned, while a filter or search change resolves: the
        // rows on screen are the previous answer and stay readable until the
        // next one arrives.
        <div className={cn(isNarrowing && 'opacity-60 transition-opacity')}>{list}</div>
      )}
    </PageLayout>
  );
}
