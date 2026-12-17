'use client';

import { flexRender, type Header } from '@tanstack/react-table';
import type { ReactNode } from 'react';
import { cn } from '../../../utils/cn';
import { Arrow01DownIcon, Arrow01UpIcon, SwitchVrIcon } from '../../icons-v2-generated';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { InfoHint } from '../info-hint';
import { useDataTableContext } from './data-table';
import type { DataTableBulkActions } from './data-table-bulk-bar';
import { DataTableColumnFilter } from './data-table-column-filter';
import { useDataTableHeaderPinning } from './data-table-frame';
import { useDataTableLayout } from './data-table-grid';
import { DataTableGridHeader } from './data-table-grid-header';
import { useGridStructure } from './data-table-grid-prefs';
import { DataTableExpandAllToggle, rowTreeOf } from './data-table-row-tree';
import { DataTableSortButton } from './data-table-sort-button';
import { DataTableSortStatus } from './data-table-sort-status';
import type { DataTableSortDirection, TailwindBreakpoint } from './types';
import { alignJustify, BREAKPOINT_ORDER, getHideAtVisibility } from './utils';

/** Single-column sort descriptor consumed by the header. */
export interface DataTableSortState {
  id: string;
  desc: boolean;
}

export interface DataTableHeaderProps {
  className?: string;
  /**
   * Keep the header visible while scrolling. Leave it out to take the frame's (`DataTable.Frame`: pinned) or the app's
   * default (`DataTablePinning`); a wrapper with nothing to say forwards `undefined`, never its own `true` / `false`.
   */
  stickyHeader?: boolean;
  /**
   * Tailwind top class for sticky offset, e.g. `'top-[56px]'`. Leave it out to pin flush under the frame's toolbar, or
   * at the page's pinned chrome (`--table-pin-top`) outside a frame.
   */
  stickyHeaderOffset?: string;
  /**
   * Content rendered at the right edge of the header, on the same row as
   * column labels. Use for row-count, header-level toolbar buttons, etc.
   *
   * @example
   * <DataTable.Header rightSlot={<DataTable.RowCount itemName="device" />} />
   */
  rightSlot?: ReactNode;
  /**
   * Current sort descriptor. The header only renders the direction indicator
   * based on this value — it doesn't own the state. Pair with `onSortChange`
   * and let the consumer decide what a click means (server query, in-memory
   * sort, TanStack's row-model sort, …).
   */
  sort?: DataTableSortState | null;
  /**
   * Fires when a sortable column header is clicked. The consumer owns the
   * toggle cycle (e.g. none → asc → desc → none) and the actual data sort.
   */
  onSortChange?: (columnId: string) => void;
  /**
   * Grid layout: the table is loading (pass what the body gets; a page's loading scope counts too). A loading table
   * names no column: each data header cell draws a bar in its label's place and no control, because the columns a
   * loading table draws, and their order, are not always the ones it loads with (a column behind a flag still being
   * read, a layout the viewer saved). The card header does not use it.
   */
  loading?: boolean;
  /**
   * Grid layout: the table's bulk selection. While `count` is above zero, its bar ("N selected", the actions, Clear)
   * takes the header row's place after the select column, at the row's height, so selecting never moves the page.
   */
  bulk?: DataTableBulkActions;
}

export function DataTableHeader(props: DataTableHeaderProps) {
  const layout = useDataTableLayout();
  // Each field from the table, else the frame around it, else the app's default (`DataTablePinning`).
  const pinning = useDataTableHeaderPinning(props.stickyHeader, props.stickyHeaderOffset);
  if (layout === 'grid') return <DataTableGridHeaderSwitch {...props} {...pinning} />;
  return <DataTableCardsHeader {...props} {...pinning} />;
}

/**
 * A grid table's header: the grid header, at every width. `rightSlot` is a card-header slot: in the grid the results
 * count goes in `<DataTable.Meta>` above the table.
 */
function DataTableGridHeaderSwitch({
  className,
  stickyHeader,
  stickyHeaderOffset,
  sort = null,
  onSortChange,
  loading,
  bulk,
}: DataTableHeaderProps) {
  const table = useDataTableContext();
  const visibleColumns = table.getVisibleFlatColumns();
  const layout = useGridStructure(visibleColumns);
  return (
    <DataTableGridHeader
      layout={layout}
      loading={loading}
      className={className}
      stickyHeader={stickyHeader}
      stickyHeaderOffset={stickyHeaderOffset}
      sort={sort}
      onSortChange={onSortChange}
      bulk={bulk}
    />
  );
}

function DataTableCardsHeader({
  className,
  stickyHeader,
  stickyHeaderOffset,
  rightSlot,
  sort = null,
  onSortChange,
}: DataTableHeaderProps) {
  const table = useDataTableContext();

  // Flat header group (nested headers can be added later if needed).
  const headerGroup = table.getHeaderGroups()[0];
  if (!headerGroup) return null;

  // Below lg only the interactive columns are visible — the same
  // `keepsCellOnTablet` predicate the cells themselves use, so the two cannot drift.
  // If a table has none, every cell is hidden there, the flex row has no height, and
  // an absolutely-positioned rightSlot has nothing to sit in — so that slot goes
  // in-flow instead. Derived from column META, never from the viewport: the same
  // answer on the server, on the first client paint and after, which is the whole
  // point of this file no longer reading a media query.
  const hasTabletVisibleCell = headerGroup.headers.some(
    header => !header.isPlaceholder && keepsCellOnTablet(header.column.columnDef.meta),
  );
  const sortedHeader = sort ? headerGroup.headers.find(header => header.column.id === sort.id) : undefined;

  return (
    <div
      className={cn(
        'hidden content-md:flex content-md:flex-col',
        stickyHeader && `sticky z-10 bg-ods-bg ${stickyHeaderOffset ?? 'top-0'}`,
        className,
      )}
    >
      <div className="relative flex items-stretch gap-[var(--spacing-system-mf)] px-[var(--spacing-system-mf)]">
        {headerGroup.headers.map((header, index) => (
          <HeaderCell key={header.id} header={header} sort={sort} onSortChange={onSortChange} leading={index === 0} />
        ))}
        {rightSlot && (
          <div
            className={cn(
              'flex items-center',
              hasTabletVisibleCell
                ? 'absolute inset-y-0 right-[var(--spacing-system-mf)]'
                : // No cell is visible below lg, so there this slot is the only thing
                  // giving the row height and carries the same fixed 48 rather than
                  // padding out to 44. From lg the cells are back and it returns to
                  // the absolute placement. Safe as a `max-lg:` override: nothing
                  // else in this string sets margin or height, so it competes only
                  // with unprefixed defaults, never with a `md:`/`lg:` class.
                  'content-max-lg:ml-auto content-max-lg:h-12 content-lg:absolute content-lg:inset-y-0 content-lg:right-[var(--spacing-system-mf)]',
            )}
          >
            {rightSlot}
          </div>
        )}
      </div>
      {/* Says a new sort out loud; mounted with the header, so the region is there before its first message. */}
      {onSortChange && (
        <DataTableSortStatus sort={sort} label={sortedHeader ? resolveHeaderLabel(sortedHeader) : null} />
      )}
    </div>
  );
}

/* ─────────────────────────────── internals ─────────────────────────────── */

type AnyHeader = Header<unknown, unknown>;

interface HeaderCellProps {
  header: AnyHeader;
  sort: DataTableSortState | null;
  onSortChange?: (columnId: string) => void;
  /** The first column: it leads with Expand all / Collapse all when the table's rows open (`rowTree`). */
  leading?: boolean;
}

type ColumnMeta = AnyHeader['column']['columnDef']['meta'];

/**
 * Whether a column's header stays visible below `lg`, where the row is narrow
 * enough that only the controls a user can act on earn their space: the filter
 * dropdowns, the sort toggles, plus anything explicitly opted in via
 * `meta.alwaysShowHeader`.
 *
 * `meta.sortable` counts for the same reason `meta.filter` does, and used not
 * to: the sort arrow lives INSIDE the header cell, so hiding the cell below `lg`
 * did not merely hide a label — it removed the only way to reorder the table on
 * every screen narrower than a desktop. A consumer wanting it back had no legal
 * move: `meta.width` is neutralized here by a doubled-class rule, so the escape
 * was a specificity fight, and the one consumer who tried it ended up
 * re-implementing this whole decision in `content-max-lg:[&&&]:` classes.
 *
 * A sortable column whose CELLS are hidden below `lg` (`meta.hideAt`) still
 * keeps its toggle, exactly as a filterable one does: reordering by a column
 * this width has no room to print is as useful as filtering by one, and the two
 * rules staying identical is what keeps this predicate a single sentence.
 */
function keepsCellOnTablet(meta: ColumnMeta): boolean {
  return Boolean(meta?.filter) || meta?.sortable === true || meta?.alwaysShowHeader === true;
}

// Literal class maps — Tailwind's scanner needs the full class strings, which a
// `${bp}:flex` template would not give it.
const SHOW_FROM: Record<TailwindBreakpoint, string> = {
  md: 'content-md:flex',
  lg: 'content-lg:flex',
  xl: 'content-xl:flex',
  '2xl': 'content-2xl:flex',
};
const HIDE_FROM: Record<TailwindBreakpoint, string> = {
  md: 'content-md:hidden',
  lg: 'content-lg:hidden',
  xl: 'content-xl:hidden',
  '2xl': 'content-2xl:hidden',
};
/** Index of `lg` in the `[base, md, lg, xl, 2xl]` visibility array. */
const LG_STEP = BREAKPOINT_ORDER.indexOf('lg') + 1;

/**
 * Visibility classes for one header cell, as a plain min-width ladder.
 *
 * Two rules stack here: the column's own `hideAt`, and "below `lg` only the
 * cells a user can act on". Layering them as classes does not work — a
 * `max-lg:` override cannot cancel a `content-md:hidden` from `hideAt`, because Tailwind
 * emits the `max-lg` block BEFORE the `md` one and equal-specificity rules are
 * decided by source order. So both rules are resolved on booleans first, and only
 * the result is turned into classes: at most one utility per breakpoint, each a
 * `min-width` variant, no ordering left to chance.
 */
function getCellVisibilityClasses(
  keepOnTablet: boolean,
  hideAt: TailwindBreakpoint | TailwindBreakpoint[] | undefined,
): string {
  const fromHideAt = getHideAtVisibility(hideAt);
  const visible = fromHideAt.map((shown, step) =>
    keepOnTablet
      ? // Reachable below lg whatever `hideAt` says; from lg it governs again.
        step < LG_STEP || shown
      : // Otherwise lg is a floor `hideAt` can raise but never lower.
        shown && step >= LG_STEP,
  );

  const classes = [visible[0] ? 'flex' : 'hidden'];
  for (let step = 1; step < visible.length; step++) {
    if (visible[step] === visible[step - 1]) continue;
    const breakpoint = BREAKPOINT_ORDER[step - 1];
    classes.push(visible[step] ? SHOW_FROM[breakpoint] : HIDE_FROM[breakpoint]);
  }
  return classes.join(' ');
}

/**
 * One header cell.
 *
 * Everything responsive here is a CSS class, deliberately. This used to branch on
 * `useLgUp() ?? false`, which answers `undefined` until an effect has run — so the
 * FIRST render (server included) took the "not lg" path on every viewport: each
 * non-filterable cell returned `null`, and the survivors rendered with no width and
 * no alignment. One frame later the real values arrived, so the header visibly
 * filled in and the columns snapped into place — while `DataTableRow` and
 * its loading rows, which have always used plain `hideAt` classes, were correct
 * from the start. Header and body therefore disagreed about which columns exist and
 * how wide they are for exactly one frame, which is the flicker-and-jump on every
 * table's load.
 */
function HeaderCell({ header, sort, onSortChange, leading }: HeaderCellProps) {
  // The table's fresh handle (`useDataTable`), not the header's own instance: a filter stored under another key is read
  // through it, and a handle that never changes would let a compiled filter keep its first value.
  const table = useDataTableContext();
  if (header.isPlaceholder) return null;

  const column = header.column;
  const meta = column.columnDef.meta;
  // Bind the filter config once. Branching on the local (rather than on a
  // derived `Boolean(...)` flag) is what lets TypeScript narrow it to
  // non-undefined in the JSX below without non-null assertions.
  const filter = meta?.filter;
  const keepOnTablet = keepsCellOnTablet(meta);
  const align = meta?.align ?? 'left';
  // Sort is opt-in via `meta.sortable`. Direction is fully consumer-driven via
  // the `sort` prop; we do not consult TanStack's sort APIs here.
  const canSort = meta?.sortable === true;
  const sortDir: DataTableSortDirection = sort?.id === column.id ? (sort.desc ? 'desc' : 'asc') : false;
  // The label is the keyboard's way to sort: a button around it alone, so the hint (a button of its own) and the
  // arrows keep their places. Its press reaches the click handler below, which sorts.
  const label = canSort ? (
    <DataTableSortButton sorted={sortDir} align={align}>
      <HeaderLabel header={header} />
    </DataTableSortButton>
  ) : (
    <HeaderLabel header={header} />
  );
  // Built once: rendered bare, or beside the column's hint.
  const filterTrigger = filter ? (
    <DataTableColumnFilter
      column={column}
      storedAs={filter.id ? { table, id: filter.id } : undefined}
      title={filter.title}
      options={filter.options}
      extraSections={filter.sections}
      placement={filter.placement}
      pending={filter.pending}
      // Its panel fields (`loadOnOpen`, `loading`, `onOpenChange`, `search`, `single`) go as they are.
      panel={filter}
      label={resolveHeaderLabel(header)}
      align={align}
    />
  ) : null;

  return (
    <div
      className={cn(
        'items-stretch',
        leading && rowTreeOf(table) && 'gap-[var(--spacing-system-xsf)]',
        // Cells are hidden rather than dropped from the tree, so which columns
        // exist never depends on when an effect ran.
        getCellVisibilityClasses(keepOnTablet, meta?.hideAt),
        // Width applies from lg only. Stated as "always, neutralized below lg"
        // because `meta.width` is an opaque consumer string that cannot be
        // prefixed. Only `keepOnTablet` cells need the override — the rest are
        // hidden below lg anyway.
        //
        // `[&&]` doubles the class in the selector (`.cls.cls`, specificity 0-2-0),
        // and it is load-bearing: consumers routinely write a RESPONSIVE width
        // (`w-[80px] content-md:w-1/5` is the common shape), and between md and lg that
        // `md:` rule and this `max-lg:` one both match. At equal specificity source
        // order decides, and Tailwind emits the `max-lg` block BEFORE the `md` one
        // — the same ordering documented for visibility above — so the tablet would
        // keep a width the design drops there, leaving the cells spread across the
        // row instead of packed beside their filters. An opaque consumer string
        // cannot be outranked by ordering, so this wins on the cascade's other axis.
        // Specificity rather than `!important`: it stays a normal declaration, so a
        // consumer that genuinely needs a tablet width can still take it back with a
        // more specific rule — `!important` could only be answered with another one.
        meta?.width || 'min-w-0 flex-1',
        keepOnTablet && 'content-max-lg:[&&]:w-auto content-max-lg:[&&]:flex-none content-max-lg:[&&]:basis-auto',
        meta?.headerClassName,
      )}
    >
      {leading && rowTreeOf(table) && table.getCanSomeRowsExpand() ? (
        <div className="flex h-12 items-center">
          <DataTableExpandAllToggle table={table} />
        </div>
      ) : null}
      {filterTrigger ? (
        // Only a column that HAS a hint gets the extra row, so every existing
        // filter header keeps its exact structure — the trigger stays a direct
        // child of the cell.
        meta?.hint ? (
          <div className="flex items-start gap-[var(--spacing-system-xxs)]">
            {filterTrigger}
            <InfoHint label={resolveHeaderLabel(header)}>{meta.hint}</InfoHint>
          </div>
        ) : (
          filterTrigger
        )
      ) : (
        <div
          className={cn(
            // Fixed 48px header height per design (20px label centered inside)
            // instead of the padding-driven 44px.
            'flex h-12 w-full select-none items-center gap-[var(--spacing-system-xsf)] rounded-sm transition-colors duration-200',
            // Same "always, neutralized below lg" shape as the width above.
            alignJustify(align),
            keepOnTablet && 'content-max-lg:justify-start',
            canSort && 'group cursor-pointer',
          )}
          onClick={canSort ? () => onSortChange?.(column.id) : undefined}
        >
          {meta?.hint ? (
            // The hint shares a LABEL GROUP with the text, pinned to the FIRST
            // line (`items-start`): on a label that breaks onto a second line it
            // reads beside the opening word instead of floating in the gap
            // between the two. Only a column WITH a hint gets the group, so a
            // hint-less header keeps its DOM. The sort icon stays outside it,
            // centred on the row.
            <span className="flex min-w-0 items-start gap-[var(--spacing-system-xxs)]">
              {label}
              <InfoHint label={resolveHeaderLabel(header)}>{meta.hint}</InfoHint>
            </span>
          ) : (
            label
          )}
          {canSort && <SortIcon sorted={sortDir} />}
        </div>
      )}
    </div>
  );
}

/**
 * THE header label styling. Exported because a column may supply a NODE header
 * (an icon beside the text), and without this those headers rendered unstyled
 * beside the string ones — same row, two different type treatments.
 *
 * The label WRAPS inside its own cell (`min-w-0`, no `whitespace-nowrap`). A
 * nowrapped label longer than its column does not truncate — it paints straight
 * across the next column's header, which is how "Implementation owners" landed
 * on top of "Updated". `text-balance` makes the break a GOOD one: the lines come
 * out even ("IMPLEMENTATION / OWNERS") instead of one word stranded on its own.
 * Two lines of the 20px label still fit the fixed 48px header, and a label that
 * fits on one line looks exactly as it did.
 */
export const DATA_TABLE_HEADER_LABEL_CLASS =
  'min-w-0 text-balance uppercase text-ods-text-secondary transition-colors duration-200 text-h5 group-hover:text-ods-text-primary';

/** A header label's bar while its text is read (`meta.headerLoading`). */
const DATA_TABLE_HEADER_LABEL_BAR_CLASS = 'w-40 max-w-full';

function HeaderLabel({ header }: { header: AnyHeader }) {
  const headerDef = header.column.columnDef.header;
  // The label is read data (whose list the table is): its bar in the label's own box and type step.
  if (header.column.columnDef.meta?.headerLoading) {
    return (
      <span className={DATA_TABLE_HEADER_LABEL_CLASS}>
        <TextLineSkeleton type="inherit" as="span" className={DATA_TABLE_HEADER_LABEL_BAR_CLASS} />
      </span>
    );
  }
  if (headerDef === undefined) return null;
  if (typeof headerDef === 'string') {
    return <span className={DATA_TABLE_HEADER_LABEL_CLASS}>{headerDef}</span>;
  }
  // Render-function or ReactNode: caller is responsible for styling.
  return <>{flexRender(headerDef, header.getContext())}</>;
}

function SortIcon({ sorted }: { sorted: false | 'asc' | 'desc' }) {
  if (sorted === 'asc') return <Arrow01UpIcon className="h-4 w-4 text-ods-accent" />;
  if (sorted === 'desc') return <Arrow01DownIcon className="h-4 w-4 text-ods-accent" />;
  return (
    <SwitchVrIcon className="h-4 w-4 text-ods-text-secondary transition-colors duration-200 group-hover:text-ods-text-primary" />
  );
}

function resolveHeaderLabel(header: AnyHeader): string {
  const h = header.column.columnDef.header;
  return typeof h === 'string' ? h : header.column.id;
}
