import type { CellContext, RowData } from '@tanstack/react-table';
import type { ReactNode } from 'react';
import type { DateFilterResult } from '../date-picker';

export type TailwindBreakpoint = 'md' | 'lg' | 'xl' | '2xl';

/** A header's sort as both layouts compute it: the column is not sorted, or sorted up or down. */
export type DataTableSortDirection = false | 'asc' | 'desc';

export interface DataTableFilterOption {
  id: string;
  label: string;
  value: string | number | boolean;
  /**
   * How many rows this option would match, rendered right-aligned beside the
   * label by `FiltersDropdown`. Optional: a list whose options come from a
   * plain enum rather than a server facet has no honest number to show, and
   * `undefined` draws nothing at all — which is the correct answer there.
   *
   * A facet is expected to be SELF-EXCLUDING (computed with every active
   * filter EXCEPT its own field), so the number reads "how many rows if you
   * pick this" and stays put as the user ticks options in the same dropdown.
   * A count narrowed by its own filter collapses every unpicked option to 0
   * the moment one is picked — do not feed one in.
   */
  count?: number;
}

/** An extra group in a column's filter dropdown: see `meta.filter.sections`. */
export interface DataTableFilterSection {
  id: string;
  title: string;
  options: DataTableFilterOption[];
}

/** A section option as the column's filter value holds it: `<section id>:<value>`. */
export function filterSectionValue(sectionId: string, value: string): string {
  return `${sectionId}:${value}`;
}

/**
 * A column's filter value split back into the column's own values and each section's, by the `<section id>:`
 * prefix of `filterSectionValue`. Values with no known prefix are the column's own.
 */
export function splitFilterSectionValues(
  values: readonly string[] | undefined,
  sectionIds: readonly string[],
): { own: string[]; sections: Record<string, string[]> } {
  const sections: Record<string, string[]> = Object.fromEntries(sectionIds.map(id => [id, [] as string[]]));
  const own: string[] = [];
  for (const value of values ?? []) {
    const id = sectionIds.find(sectionId => value.startsWith(`${sectionId}:`));
    if (id) sections[id].push(value.slice(id.length + 1));
    else own.push(value);
  }
  return { own, sections };
}

/**
 * A date column's applied sort and range, and how a new one is committed: see `meta.dateFilter`. The shape the hosts'
 * own date headers already hold (the applied values come from the URL), so one object feeds both.
 */
export interface DataTableDateFilter {
  /** The applied sort direction. */
  sortDirection: 'asc' | 'desc';
  /** The list's own order: what Reset goes back to, and the direction that does not count as applied. Default `desc`. */
  defaultSortDirection?: 'asc' | 'desc';
  /** The applied range. */
  range: DateFilterResult['range'];
  /** Fired on Apply with the drafted values, and on Reset with the defaults. */
  onApply: (result: DateFilterResult) => void;
}

/**
 * The options a filter UI has selected, per column: the option ids `FiltersDropdown` emits, keyed by column id. What
 * `FilterModal` and `ListPageLayout`'s mobile filters take and hand back.
 */
export interface DataTableFilters {
  [columnKey: string]: string[];
}

declare module '@tanstack/react-table' {
  interface ColumnMeta<TData extends RowData, TValue> {
    /** Tailwind width class, e.g. `'w-40'`, `'flex-1 min-w-0'`. */
    width?: string;
    /** Horizontal alignment inside the cell/header. */
    align?: 'left' | 'center' | 'right';
    /** Hide column at/below these Tailwind breakpoints. */
    hideAt?: TailwindBreakpoint | TailwindBreakpoint[];
    /**
     * Keep this header visible on tablet (md, below lg) even without
     * `meta.filter` — for custom headers hosting their own filter UI
     * (e.g. the date filter calendar trigger).
     */
    alwaysShowHeader?: boolean;
    /**
     * If present, the column filters: the header cell survives on tablet and,
     * when there is something to choose from, renders the funnel + dropdown.
     *
     * With nothing to choose from — `options` and every group of `sections`
     * empty — no funnel is drawn at all: a control that cannot be opened is
     * worse than no control, and every table in the design shows the bare
     * label there. An empty `options` beside a group that has some leaves only
     * its own group out. Set `pending` for the other empty case, "the options are
     * still loading": that one keeps the funnel, so it does not appear out of
     * nowhere the moment the query answers.
     */
    filter?: {
      options: DataTableFilterOption[];
      /**
       * The key the filter is stored under in the table's column filters, when it is not the column's own id: a column
       * that carries another column's filter (the devices DEVICE column's `status` filter, once STATUS is gone). The
       * host's `columnFilters` then see only this key, from a value and from a functional updater alike, and the
       * column's own id is never written. Default: the column's id.
       */
      id?: string;
      /**
       * The dropdown's title and the funnel's accessible name ("Filter by Status"), when they are not the header's
       * label: what the filter picks rather than what the column shows. Default: the header's label.
       */
      title?: string;
      /**
       * More groups in the same dropdown, under their own titles (the devices STATUS funnel's "Connectivity").
       * They share the column's filter value: a picked option of a section is stored as `<section id>:<value>`
       * (`filterSectionValue`), so the host splits them back out with `splitFilterSectionValues`.
       */
      sections?: DataTableFilterSection[];
      placement?: 'bottom-start' | 'bottom-end' | 'bottom';
      /** Options are in flight — draw the funnel, inert, instead of hiding it. */
      pending?: boolean;
      /**
       * The options are read when the dropdown opens, not with the table: the funnel is drawn and opens even while
       * `options` and every section are empty (`pending` is then not needed). The host reads them from `onOpenChange`
       * and sets `loading` meanwhile; with none to offer, the open dropdown says "No options". A filter sheet built
       * from the columns (`FilterModal`) takes the same three fields on its groups and asks every such group at once.
       */
      loadOnOpen?: boolean;
      /** With `loadOnOpen`: the options are in flight. The open dropdown draws loading rows in their place. */
      loading?: boolean;
      /**
       * The column's filter dropdown opened (`true`) or closed (`false`), in the grid header and the card header
       * alike: once per change, whatever closed it, and before the opened dropdown is painted, so a `loading` set from
       * it is the dropdown's first frame.
       */
      onOpenChange?: (open: boolean) => void;
      /**
       * A search field above the column's own options, with this placeholder. An option shows while every word of the
       * query begins a word of its label, case ignored ("edi" and "tic ed" find "Ticket edited", "dited" does not); a
       * ticked option always shows. The query is dropped when the dropdown closes.
       */
      search?: { placeholder: string };
      /**
       * The column's own options hold one pick, for a host whose server answers for one value: picking another replaces
       * it, there is no Select All, and Reset clears it. Extra `sections` still take several.
       */
      single?: boolean;
    };
    /**
     * The column sorts and filters by date. GRID layout only: the header draws its label and a calendar, and opens
     * the date menu (a sort direction and a range, committed on Apply). While a range is set or the direction is not
     * the default, the label is primary and the calendar takes the accent, as an applied filter's funnel does. The
     * menu owns the column's sort and filter, so the header draws neither `filter` nor the sort arrows beside it.
     * Card headers do not read it: a cards table passes its own control as the column's `header`.
     */
    dateFilter?: DataTableDateFilter;
    /**
     * Opt-in: header renders the sort indicator and clicks toggle column sort.
     * Default `false` — columns are not sortable from the UI even though
     * TanStack's `enableSorting` defaults to true.
     */
    sortable?: boolean;
    /** Extra class names applied to the body cell wrapper. */
    cellClassName?: string;
    /** Extra class names applied to the header cell wrapper. */
    headerClassName?: string;
    /**
     * A definition shown in an `InfoHint` beside the header label — for a
     * column whose NAME is a term of art a reader may not know. The header owns
     * the icon, its spacing and its accessible name (`About <label>`), so every
     * table explains a column the same way instead of each hand-rolling a node
     * header to fit one in.
     */
    hint?: ReactNode;
    /**
     * The header's text is still being read (it names whose data the table shows): the header draws an `h5` bar in
     * its label's own box, so the header row and the column keep their size. A flag, not an empty header: `''` is a
     * column with no label.
     */
    headerLoading?: boolean;
    /**
     * The cell's form in the GRID layout (`<DataTable layout="grid">`): one 48px line, normally a `DataTable.Cell`.
     * `cell` stays the card-row form, for the same table in the cards layout. A column without it draws `cell` in
     * both layouts (clipped to one line in the grid).
     */
    gridCell?: (context: CellContext<TData, TValue>) => ReactNode;
    /**
     * The column's grid cells have a second line (`DataTable.Cell`'s `secondary`): its loading rows draw a second,
     * shorter bar under the first, so the column is the same shape loading and loaded.
     */
    gridSecondLine?: boolean;
    /**
     * What a non-data column is in the grid layout: the selection column (always first, pinned left) or a row-action
     * column (always last, pinned right). Set by `selectionColumn()` / `actionColumn()`, not by hand.
     */
    gridKind?: 'select' | 'action';
    /**
     * GRID layout: the column starts hidden. Until the viewer changes the table's layout it is not drawn, and the
     * settings menu lists it unticked, to be shown from there; the viewer's choice is then kept with the layout. The
     * menu's "Reset to default" (`settings.resetToDefault`) hides it again. A column with `enableHiding: false` ignores
     * it. Cards ignore it.
     */
    defaultHidden?: boolean;
    /**
     * The column's name where columns are listed by name (the grid table's settings menu), in sentence case:
     * "Device", "Last login". Without it the list shows the header text, or the column id when the header is a node.
     */
    label?: string;
  }
}
