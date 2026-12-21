'use client';

import type { Column, Table } from '@tanstack/react-table';
import { useCallback, useMemo } from 'react';
import { cn } from '../../../utils/cn';
import { FiltersDropdown, type FilterSearch, type FilterSection } from '../../features';
import { Filter02Icon } from '../../icons-v2-generated';
import {
  type DataTableFilterOption,
  type DataTableFilterSection,
  filterSectionValue,
  splitFilterSectionValues,
} from './types';
import { alignJustify, getColumnFilterValueByKey, setColumnFilterValueByKey } from './utils';

// Stable reference for "no filter selected" — avoids creating a new `[]` per
// render when `column.getFilterValue()` is `undefined`, which would otherwise
// invalidate `currentFilters` useMemo every render.
const EMPTY_ARRAY: string[] = [];

/**
 * Where a filter stored under another key than its column's id lives (`meta.filter.id`): the key, and the table whose
 * column filters hold it. One object, so a key never comes without the table it is read and written through.
 */
export interface DataTableColumnFilterStore {
  table: Table<unknown>;
  id: string;
}

/**
 * How the dropdown reads, searches and picks the column's own options: the `meta.filter` fields that say so, as they
 * are. None set, the dropdown is the one it always was.
 */
export interface DataTableColumnFilterPanel {
  /** The options are read when the dropdown opens: see `meta.filter.loadOnOpen`. */
  loadOnOpen?: boolean;
  /** With `loadOnOpen`, the options are in flight: see `meta.filter.loading`. */
  loading?: boolean;
  /** The dropdown opened or closed: see `meta.filter.onOpenChange`. */
  onOpenChange?: (open: boolean) => void;
  /** A search field above the column's own options: see `meta.filter.search`. */
  search?: FilterSearch;
  /** The column's own options hold one pick: see `meta.filter.single`. */
  single?: boolean;
}

export interface DataTableColumnFilterProps {
  column: Column<unknown, unknown>;
  /**
   * A filter stored under another key than the column's id (`meta.filter.id`), read and written through that table;
   * the column's own API only reaches its own id. Omitted, or with the column's own id, the filter is the column's.
   */
  storedAs?: DataTableColumnFilterStore;
  /** The dropdown's title and the funnel's accessible name, "Filter by <title>" (`meta.filter.title`). Default `label`. */
  title?: string;
  options: DataTableFilterOption[];
  /** More groups in the same dropdown: see `meta.filter.sections`. */
  extraSections?: DataTableFilterSection[];
  placement?: 'bottom-start' | 'bottom-end' | 'bottom';
  label: string;
  align?: 'left' | 'center' | 'right';
  /** Options are still loading — see `meta.filter.pending`. */
  pending?: boolean;
  /** Read on opening, loading, the open callback, the search, the single pick: see `DataTableColumnFilterPanel`. */
  panel?: DataTableColumnFilterPanel;
  /**
   * The trigger's look. `grid` is the grid layout's header cell: the label stays on one line and stays grey on hover
   * (the cell's fill is what changes), and an applied filter turns the label primary and the glyph accent.
   */
  variant?: 'cards' | 'grid';
  /**
   * Grid only: the trigger is the funnel alone, for a column that also sorts. The header's label is its sort control,
   * drawn beside the funnel by the header; with no option to offer (and none pending) nothing is drawn.
   */
  funnelOnly?: boolean;
}

/** Filter dropdown wrapper that reads/writes TanStack column filter state. */
export function DataTableColumnFilter({
  column,
  storedAs,
  title: titleProp,
  options,
  extraSections,
  placement = 'bottom-start',
  label,
  align = 'left',
  pending = false,
  panel,
  variant = 'cards',
  funnelOnly = false,
}: DataTableColumnFilterProps) {
  // Field by field: a host that rebuilds its `meta.filter` every render rebuilds no sections.
  const { loadOnOpen = false, loading = false, onOpenChange, search, single = false } = panel ?? {};
  // A filter stored under another key than the column's id is read and written through the table, under that key
  // alone; one under the column's id through the column's own API, as always.
  const key = storedAs?.id ?? column.id;
  const keyedTable = storedAs && storedAs.id !== column.id ? storedAs.table : undefined;
  const currentValue = (keyedTable ? getColumnFilterValueByKey(keyedTable, key) : column.getFilterValue()) as
    string[] | undefined;
  const activeCount = currentValue?.length ?? 0;
  const title = titleProp ?? label;
  const setValue = useCallback(
    (value: string[] | undefined) => {
      if (keyedTable) setColumnFilterValueByKey(keyedTable, key, value);
      else column.setFilterValue(value);
    },
    [column, keyedTable, key],
  );

  const extraIds = useMemo(() => (extraSections ?? []).map(section => section.id), [extraSections]);

  // A group with nothing to offer is left out, the column's own one too: a facet counts its values under the other
  // groups' picks, so ticking one of them (Outdated, with no outdated device) can leave the own group empty while the
  // tick stays to be taken back. What is picked in a group left out stays picked: the dropdown applies every key of
  // `currentFilters`, shown or not.
  //
  // A column whose options are read on opening (`loadOnOpen`) keeps its own group however few it has: the dropdown
  // opens onto its loading rows, then its options, or the line that says there are none. The search, the loading
  // rows and the open callback are the own group's: the extra sections are the host's, drawn as given.
  const sections = useMemo<FilterSection[]>(() => {
    const own: FilterSection = {
      id: key,
      title,
      type: single ? 'radio' : 'checkbox',
      options,
      allowSelectAll: !single,
      ...(loadOnOpen && { loadOnOpen: true, loading }),
      ...(search && { search }),
    };
    return [own, ...(extraSections ?? [])]
      .filter(section => section.options.length > 0 || (section === own && loadOnOpen))
      .map(section =>
        section === own
          ? own
          : {
              id: section.id,
              title: section.title,
              type: 'checkbox' as const,
              options: section.options,
              allowSelectAll: true,
            },
      );
  }, [key, title, options, extraSections, loadOnOpen, loading, search, single]);

  const currentFilters = useMemo(() => {
    if (extraIds.length === 0) return { [key]: currentValue ?? EMPTY_ARRAY };
    const { own, sections: picked } = splitFilterSectionValues(currentValue, extraIds);
    return { [key]: own, ...picked };
  }, [key, currentValue, extraIds]);

  const handleApply = useCallback(
    (applied: Record<string, string[]>) => {
      const next = [
        ...(applied[key] ?? []),
        ...extraIds.flatMap(id => (applied[id] ?? []).map(value => filterSectionValue(id, value))),
      ];
      setValue(next.length > 0 ? next : undefined);
    },
    [key, setValue, extraIds],
  );

  const handleReset = useCallback(() => {
    setValue(undefined);
  }, [setValue]);

  // Nothing to choose from. Two ways to get here, and they look different (a column with `loadOnOpen` never gets
  // here: its own group is always drawn, so its funnel always opens):
  //
  //  - `pending`: the options are in flight. The funnel is drawn but inert, so
  //    it does not appear out of nowhere when the query answers — the state a
  //    skeleton, or a table whose facets load separately from its rows, asks for.
  //  - otherwise: no group has an option, and none will. No funnel: a
  //    control that cannot be opened reads as a broken one, and the design shows
  //    the bare label. `meta.filter` still being declared is what keeps the
  //    header cell alive on tablet (below `lg` only filterable cells show) and
  //    keeps its 48px box — only the glyph goes.
  const isEmpty = sections.length === 0;

  const applied = activeCount > 0;
  const gridBox = cn(
    'flex h-12 select-none items-center gap-[var(--spacing-system-xsf)]',
    funnelOnly ? 'shrink-0' : cn('w-full', alignJustify(align)),
    isEmpty ? 'cursor-default' : 'cursor-pointer',
  );
  const gridContent = (
    <>
      {!funnelOnly && (
        <span
          className={cn('whitespace-nowrap text-h5', applied ? 'text-ods-text-primary' : 'text-ods-text-secondary')}
        >
          {label}
        </span>
      )}
      {(!isEmpty || pending) && (
        // The same glyph as the card header's funnel; applied, it takes the accent.
        <Filter02Icon className={cn('h-4 w-4 shrink-0', applied ? 'text-ods-accent' : 'text-ods-text-secondary')} />
      )}
    </>
  );

  const cardsBox = cn(
    // Fixed 48px per design, same as the plain header cell next to it —
    // NOT padding around the label. The two were drifting: 12px+20px+12px
    // came out 44px here while the sibling was pinned to 48, so in a
    // header mixing filterable and plain columns the labels sat on
    // different centre lines and the filter's hit area was 4px short of
    // the row it belongs to.
    'group flex h-12 w-full select-none items-center gap-[var(--spacing-system-xsf)] rounded-sm transition-colors duration-200',
    alignJustify(align),
    isEmpty ? 'cursor-default' : 'cursor-pointer',
  );
  const cardsContent = (
    <>
      <span
        className={cn(
          'whitespace-nowrap text-ods-text-secondary transition-colors duration-200 text-h5',
          !isEmpty && 'group-hover:text-ods-text-primary',
        )}
      >
        {label}
      </span>
      {/* Kept while PENDING — it holds its own width, so the label does not
          shift sideways the moment the options resolve — and dropped once we
          know there are none. */}
      {(!isEmpty || pending) && (
        <Filter02Icon
          className={cn(
            'h-4 w-4 transition-colors',
            activeCount > 0 && 'text-ods-accent',
            activeCount === 0 && 'text-ods-text-secondary',
            activeCount === 0 && !isEmpty && 'group-hover:text-ods-text-primary',
          )}
        />
      )}
    </>
  );

  const box = variant === 'grid' ? gridBox : cardsBox;
  const content = variant === 'grid' ? gridContent : cardsContent;
  // The label is the header's (its sort control): a funnel alone draws nothing until it has something to offer.
  const bareFunnel = variant === 'grid' && funnelOnly;

  // Same box, no dropdown: opening onto an empty list would be a worse answer
  // than not opening at all. Only a real control announces itself as one: with
  // no options this box is the plain header label the non-filterable columns
  // beside it render, with no tab stop.
  if (isEmpty) {
    if (bareFunnel) return pending ? <div className={box}>{content}</div> : null;
    return (
      <div className="block w-full">
        <div className={box}>{content}</div>
      </div>
    );
  }

  return (
    <FiltersDropdown
      className={bareFunnel ? 'shrink-0' : '!block w-full'}
      triggerElement={
        // A real button, as the date header beside it is: Tab reaches it, Enter and Space open it (CU-17tkuw69x1n).
        // The ring is inset: the grid's header cell clips what is drawn outside it.
        <button
          type="button"
          className={cn(
            box,
            'outline-none focus-visible:ring-1 focus-visible:ring-inset focus-visible:ring-ods-accent',
          )}
          aria-label={`Filter by ${title}`}
        >
          {content}
        </button>
      }
      sections={sections}
      currentFilters={currentFilters}
      onApply={handleApply}
      onReset={handleReset}
      placement={placement}
      dropdownClassName="min-w-60"
      // The grid header is its own clipping viewport: the panel must leave it.
      floating={variant === 'grid'}
      onOpenChange={onOpenChange}
    />
  );
}
