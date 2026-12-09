import { fireEvent, render, renderHook, screen, within } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  actionColumn,
  DataTable,
  gridPrefsStorageKey,
  selectionColumn,
  multiSelectFilterFn,
  type ColumnDef,
  type ColumnFiltersState,
  type DataTableSettings,
} from '../components/ui/data-table';
import {
  buildGridLayout,
  GRID_SETTINGS_ID,
  mergeColumnOrder,
  type GridLayoutOptions,
} from '../components/ui/data-table/data-table-grid';
import { createGridPrefsStore } from '../components/ui/data-table/data-table-grid-prefs';
import { dropIndex, moveId } from '../components/ui/data-table/data-table-grid-settings-prefs';
import { useDataTable } from '../components/ui/data-table/use-data-table';

/**
 * The grid table's settings: the gear in the header of the last column, its menu of columns (hide, show, reorder),
 * and the layout kept in the browser. jsdom has no layout, so a drag is covered by its two pure steps (`dropIndex`,
 * `moveId`) and the keyboard move; the drag itself is checked in the browser on the Settings story.
 */

interface Item {
  id: string;
  name: string;
  owner: string;
  city: string;
}

const ITEMS: Item[] = [
  { id: 'a', name: 'Alpha', owner: 'Ada', city: 'Kyiv' },
  { id: 'b', name: 'Beta', owner: 'Bob', city: 'Lviv' },
];

const DATA_COLUMNS: ColumnDef<Item>[] = [
  { id: 'name', accessorKey: 'name', header: 'NAME', size: 280, meta: { label: 'Name' } },
  { id: 'owner', accessorKey: 'owner', header: 'Owner', size: 200 },
  { id: 'city', accessorKey: 'city', header: 'City', size: 160 },
];
const COLUMNS: ColumnDef<Item>[] = [
  selectionColumn<Item>(),
  ...DATA_COLUMNS,
  actionColumn<Item>({ id: 'more', cell: () => <button type="button">More</button> }),
  actionColumn<Item>({ id: 'open', cell: () => <button type="button">Open</button> }),
];

const STORAGE_KEY = 'settings-test';
const stored = () => JSON.parse(localStorage.getItem(gridPrefsStorageKey(STORAGE_KEY)) ?? 'null') as unknown;
const store = (layout: { order?: string[]; hidden?: string[]; shown?: string[]; sizing?: Record<string, number> }) =>
  localStorage.setItem(
    gridPrefsStorageKey(STORAGE_KEY),
    JSON.stringify({ version: 1, order: [], hidden: [], sizing: {}, ...layout }),
  );

function Grid({
  settings,
  columns = COLUMNS,
  enableHiding,
}: {
  settings?: DataTableSettings;
  columns?: ColumnDef<Item>[];
  /** The table-level TanStack option; the grid reads only each column's own flag. */
  enableHiding?: boolean;
}) {
  const table = useDataTable<Item>({ data: ITEMS, columns, getRowId: item => item.id, enableHiding });
  return (
    <DataTable table={table} layout="grid" settings={settings}>
      <DataTable.Header />
      <DataTable.Body<Item> />
    </DataTable>
  );
}

/** The grid header's data columns, in drawn order. */
function headerColumns(container: HTMLElement): string[] {
  return [...container.innerHTML.matchAll(/<[a-z]+[^>]*data-grid-header-cell[^>]*>/g)].map(
    match => /data-grid-col="(\w+)"/.exec(match[0])?.[1] ?? '',
  );
}

/** The markup of the grid form of the body (from its opening tag on). */
function gridBodyMarkup(container: HTMLElement): string {
  return container.innerHTML.slice(container.innerHTML.indexOf('data-grid-body'));
}

/** The menu's rows, top to bottom: `Name ✓` for a shown column, `Name` for a hidden one. */
function menuRows(): string[] {
  return screen
    .getAllByRole('menuitemcheckbox')
    .map(row => `${row.textContent}${row.getAttribute('aria-checked') === 'true' ? ' ✓' : ''}`);
}

/** The drag handle of a shown column's row in the menu. It is pointer-only, with no role or name: found by its marker. */
function dragger(name: string): HTMLElement {
  return within(screen.getByRole('menuitemcheckbox', { name })).getByText(
    (_text, element) => element?.hasAttribute('data-settings-dragger') === true,
  );
}

function openMenu() {
  fireEvent.pointerDown(screen.getByRole('button', { name: 'Table settings' }), { button: 0, pointerType: 'mouse' });
}

beforeEach(() => localStorage.clear());
afterEach(() => localStorage.clear());

describe('mergeColumnOrder', () => {
  it('keeps the designed order when nothing is saved', () => {
    expect(mergeColumnOrder(['a', 'b', 'c'], undefined)).toEqual(['a', 'b', 'c']);
    expect(mergeColumnOrder(['a', 'b', 'c'], [])).toEqual(['a', 'b', 'c']);
  });

  it('puts the saved columns in the saved order', () => {
    expect(mergeColumnOrder(['a', 'b', 'c'], ['c', 'a', 'b'])).toEqual(['c', 'a', 'b']);
  });

  it('drops ids the table no longer has, and repeats', () => {
    expect(mergeColumnOrder(['a', 'b'], ['gone', 'b', 'b', 'a'])).toEqual(['b', 'a']);
  });

  it('puts a column the saved order does not name after the column it follows by design', () => {
    // `b` was added to the table after the layout was saved: it goes after `a`, not to the end.
    expect(mergeColumnOrder(['a', 'b', 'c'], ['c', 'a'])).toEqual(['c', 'a', 'b']);
    // A new first column has nothing before it: it goes first.
    expect(mergeColumnOrder(['new', 'a', 'b'], ['b', 'a'])).toEqual(['new', 'b', 'a']);
  });
});

describe('buildGridLayout with the viewer’s layout', () => {
  function layoutOf(options: GridLayoutOptions, columns = COLUMNS) {
    return renderHook(() => {
      const table = useDataTable<Item>({ data: ITEMS, columns });
      return buildGridLayout(table.getVisibleFlatColumns(), options);
    }).result.current;
  }
  const ids = (options: GridLayoutOptions, columns = COLUMNS) => layoutOf(options, columns).columns.map(c => c.id);

  it('orders and hides the data columns only: selection stays first, actions last', () => {
    expect(ids({ order: ['city', 'name', 'owner'], hidden: ['owner', 'select', 'more'] })).toEqual([
      'select',
      'city',
      'name',
      'more',
      'open',
    ]);
  });

  it('pins whichever data column is first now', () => {
    const layout = layoutOf({ order: ['city', 'name', 'owner'] });
    const byId = Object.fromEntries(layout.columns.map(column => [column.id, column]));
    expect(byId.city).toMatchObject({ pin: 'left', offset: 48 });
    expect(byId.name?.pin).toBeUndefined();
    expect(layout.pinnedLeft).toBe(48 + 160);
  });

  it('does not apply a layout that hides every column the table has', () => {
    expect(ids({ hidden: ['name', 'owner', 'city'] })).toEqual(['select', 'name', 'owner', 'city', 'more', 'open']);
  });

  it('takes a resized width for a data column and never for a utility column', () => {
    const layout = layoutOf({ sizing: { owner: 320, more: 300, select: 300 } });
    const byId = Object.fromEntries(layout.columns.map(column => [column.id, column]));
    expect(byId.owner?.size).toBe(320);
    expect(byId.more?.size).toBe(56);
    expect(byId.select?.size).toBe(48);
  });

  it('marks the last action column as the one whose header is the gear', () => {
    const marked = (options: GridLayoutOptions) =>
      layoutOf(options)
        .columns.filter(column => column.settings)
        .map(column => column.id);
    expect(marked({ settings: true })).toEqual(['open']);
    expect(marked({})).toEqual([]);
  });

  it('adds a column for the gear to a table with settings and no action column', () => {
    const layout = layoutOf({ settings: true }, DATA_COLUMNS);
    const last = layout.columns[layout.columns.length - 1];
    expect(last).toMatchObject({ id: GRID_SETTINGS_ID, kind: 'action', pin: 'right', size: 56, settings: true });
    expect(layoutOf({}, DATA_COLUMNS).columns.map(column => column.id)).not.toContain(GRID_SETTINGS_ID);
  });
});

describe('the settings menu’s drag steps', () => {
  it('lands a dragged row after every row whose middle is above the pointer', () => {
    // The other rows' middles, top to bottom.
    const middles = [20, 60, 100];
    expect(dropIndex(middles, 5)).toBe(0);
    expect(dropIndex(middles, 61)).toBe(2);
    expect(dropIndex(middles, 500)).toBe(3);
  });

  it('moves one id and keeps the others in order', () => {
    expect(moveId(['a', 'b', 'c', 'd'], 'a', 2)).toEqual(['b', 'c', 'a', 'd']);
    expect(moveId(['a', 'b', 'c', 'd'], 'd', 0)).toEqual(['d', 'a', 'b', 'c']);
  });
});

describe('createGridPrefsStore', () => {
  it('reads the layout kept under the table’s key and writes every change back', () => {
    store({ hidden: ['owner'] });
    const prefs = createGridPrefsStore(STORAGE_KEY);
    expect(prefs.get().hidden).toEqual(['owner']);
    prefs.update(current => ({ ...current, order: ['city', 'name'] }));
    expect(stored()).toEqual({ version: 1, order: ['city', 'name'], hidden: ['owner'], sizing: {} });
  });

  it('keeps a drag’s steps out of storage until it is told to write', () => {
    const prefs = createGridPrefsStore(STORAGE_KEY);
    prefs.update(current => ({ ...current, sizing: { owner: 240 } }), { persist: false });
    expect(prefs.get().sizing).toEqual({ owner: 240 });
    expect(stored()).toBeNull();
    prefs.persist();
    expect(stored()).toMatchObject({ sizing: { owner: 240 } });
  });

  it('ignores a stored value of another shape', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    localStorage.setItem(gridPrefsStorageKey(STORAGE_KEY), JSON.stringify({ version: 1, order: 'name', hidden: [] }));
    expect(createGridPrefsStore(STORAGE_KEY).get()).toEqual({ order: [], hidden: [], sizing: {} });
    localStorage.setItem(gridPrefsStorageKey(STORAGE_KEY), '{not json');
    expect(createGridPrefsStore(STORAGE_KEY).get()).toEqual({ order: [], hidden: [], sizing: {} });
    warn.mockRestore();
  });

  it('holds the layout in memory when the table has no key', () => {
    const prefs = createGridPrefsStore();
    prefs.update(current => ({ ...current, hidden: ['owner'] }));
    expect(prefs.get().hidden).toEqual(['owner']);
    expect(localStorage.length).toBe(0);
  });

  it('tells its subscribers about a change, and not about a change to the same value', () => {
    const prefs = createGridPrefsStore();
    const listener = vi.fn();
    prefs.subscribe(listener);
    prefs.update(current => current);
    expect(listener).not.toHaveBeenCalled();
    prefs.update(current => ({ ...current, hidden: ['owner'] }));
    expect(listener).toHaveBeenCalledTimes(1);
  });
});

describe('<DataTable layout="grid" settings>', () => {
  it('has no gear without settings', () => {
    render(<Grid />);
    expect(screen.queryByRole('button', { name: 'Table settings' })).not.toBeInTheDocument();
  });

  it('lists the data columns by name, shown ones checked, and never the selection or action columns', () => {
    render(<Grid settings={{}} />);
    openMenu();
    // `meta.label` first ("Name", where the header reads "NAME"), then the header text.
    expect(menuRows()).toEqual(['Name ✓', 'Owner ✓', 'City ✓']);
  });

  it('hides a column from the table and lists it under the shown ones; a second click shows it again', () => {
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    expect(headerColumns(container)).toEqual(['name', 'city']);
    expect(menuRows()).toEqual(['Name ✓', 'City ✓', 'Owner']);
    // The menu stays open: it is a list of switches.
    expect(screen.getByRole('menu')).toBeInTheDocument();
    expect(stored()).toMatchObject({ hidden: ['owner'] });

    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    // Back in its own place, not at the end.
    expect(headerColumns(container)).toEqual(['name', 'owner', 'city']);
    expect(stored()).toMatchObject({ hidden: [] });
  });

  it('keeps the last shown column: a table needs one', () => {
    const { container } = render(<Grid settings={{}} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'City' }));
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Name' }));
    expect(headerColumns(container)).toEqual(['name']);
    expect(menuRows()).toEqual(['Name ✓', 'Owner', 'City']);
  });

  it('keeps a column the table never hides (`enableHiding: false`): its row hides nothing, a stored layout neither', () => {
    const kept = COLUMNS.map(column => (column.id === 'name' ? { ...column, enableHiding: false } : column));
    store({ hidden: ['name'] });
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} columns={kept} />);
    expect(headerColumns(container)).toEqual(['name', 'owner', 'city']);
    openMenu();
    expect(menuRows()).toEqual(['Name ✓', 'Owner ✓', 'City ✓']);
    const name = screen.getByRole('menuitemcheckbox', { name: 'Name' });
    expect(name).toHaveAttribute('aria-disabled', 'true');
    fireEvent.click(name);
    expect(headerColumns(container)).toEqual(['name', 'owner', 'city']);
    // It still moves: only hiding is off.
    fireEvent.keyDown(name, { key: 'ArrowDown', altKey: true });
    expect(headerColumns(container)).toEqual(['owner', 'name', 'city']);
  });

  it('moves a shown column with Alt + Arrow, in the table and in storage; a hidden column keeps its place', () => {
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    fireEvent.keyDown(screen.getByRole('menuitemcheckbox', { name: 'Name' }), { key: 'ArrowDown', altKey: true });
    expect(headerColumns(container)).toEqual(['city', 'name']);
    expect(menuRows()).toEqual(['City ✓', 'Name ✓', 'Owner']);
    // `owner` stays between the two it sat between.
    expect(stored()).toMatchObject({ order: ['city', 'owner', 'name'], hidden: ['owner'] });
    // The moved row keeps the focus, so the next press moves it again.
    expect(screen.getByRole('menuitemcheckbox', { name: 'Name' })).toHaveFocus();

    // Past the end: nothing moves.
    fireEvent.keyDown(screen.getByRole('menuitemcheckbox', { name: 'Name' }), { key: 'ArrowDown', altKey: true });
    expect(headerColumns(container)).toEqual(['city', 'name']);
  });

  it('lets go of the window when the menu goes away mid-drag: a later pointer-up moves nothing', () => {
    const { unmount } = render(<Grid settings={{ storageKey: STORAGE_KEY }} />);
    openMenu();
    fireEvent.pointerDown(dragger('City'), { button: 0 });
    unmount();
    // With the menu gone there are no rows to measure, so a move the drag still heard would put City first.
    fireEvent.pointerMove(window);
    fireEvent.pointerUp(window);
    expect(stored()).toBeNull();
  });

  it('draws the layout kept in the browser: order, hidden columns, widths', () => {
    store({ order: ['city', 'owner', 'name'], hidden: ['owner'], sizing: { city: 300 } });
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} />);
    expect(headerColumns(container)).toEqual(['city', 'name']);
    // select 48, then city at its saved width.
    expect(container.innerHTML).toContain('--dtc1-w: 300px');
    // The rows follow the header.
    const body = gridBodyMarkup(container);
    expect(body.indexOf('Kyiv')).toBeLessThan(body.indexOf('Alpha'));
    expect(body).not.toContain('Ada');
  });

  it('reads only the column’s own `enableHiding`: a table-level `enableHiding: false` changes neither the menu nor the layout', () => {
    store({ hidden: ['owner'] });
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} enableHiding={false} />);
    expect(headerColumns(container)).toEqual(['name', 'city']);
    openMenu();
    expect(menuRows()).toEqual(['Name ✓', 'City ✓', 'Owner']);
    const city = screen.getByRole('menuitemcheckbox', { name: 'City' });
    expect(city).not.toHaveAttribute('aria-disabled');
    fireEvent.click(city);
    expect(headerColumns(container)).toEqual(['name']);
  });

  it('keeps the session’s layout when the table turns its settings off (no key: the layout lives in the store alone)', () => {
    const { container, rerender } = render(<Grid settings={{}} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    expect(headerColumns(container)).toEqual(['name', 'city']);
    rerender(<Grid />);
    expect(headerColumns(container)).toEqual(['name', 'city']);
  });

  it('keeps a resized width in the browser', () => {
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} />);
    fireEvent.keyDown(screen.getByRole('separator', { name: 'Resize Owner column' }), { key: 'ArrowRight' });
    expect(container.innerHTML).toContain('--dtc2-w: 216px');
    expect(stored()).toMatchObject({ sizing: { owner: 216 } });
  });

  it('keeps nothing in the browser for a table without a key', () => {
    render(<Grid settings={{}} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    expect(localStorage.length).toBe(0);
  });

  it('leaves a cards table as designed: the stored layout is the grid’s', () => {
    store({ hidden: ['owner'] });
    function Cards() {
      const table = useDataTable<Item>({ data: ITEMS, columns: COLUMNS, getRowId: item => item.id });
      return (
        <DataTable table={table} settings={{ storageKey: STORAGE_KEY }}>
          <DataTable.Header />
          <DataTable.Body<Item> />
        </DataTable>
      );
    }
    render(<Cards />);
    expect(screen.getByText('Ada')).toBeInTheDocument();
  });

  it('offers auto-refresh only when the page does, and hands the switch to the page', () => {
    function WithAutoRefresh() {
      const [enabled, setEnabled] = useState(false);
      return <Grid settings={{ autoRefresh: { enabled, onChange: setEnabled } }} />;
    }
    render(<WithAutoRefresh />);
    openMenu();
    const row = screen.getByRole('menuitemcheckbox', { name: 'Enable auto-refresh' });
    expect(row).toHaveAttribute('aria-checked', 'false');
    fireEvent.click(row);
    expect(screen.getByRole('menuitemcheckbox', { name: 'Enable auto-refresh' })).toHaveAttribute(
      'aria-checked',
      'true',
    );
    expect(screen.getByRole('menu')).toBeInTheDocument();
  });

  it('resets the filter of a column it hides, and no other filter', () => {
    const FILTER_COLUMNS: ColumnDef<Item>[] = [
      { id: 'name', accessorKey: 'name', header: 'Name', size: 280 },
      {
        id: 'owner',
        accessorKey: 'owner',
        header: 'Owner',
        size: 200,
        // Typed for an erased row; the lib's own tables hand it to a typed column the same way.
        filterFn: multiSelectFilterFn as unknown as ColumnDef<Item>['filterFn'],
        meta: { filter: { options: [{ id: 'Ada', label: 'Ada', value: 'Ada' }] } },
      },
      { id: 'city', accessorKey: 'city', header: 'City', size: 160 },
    ];
    function FilteredGrid() {
      const [columnFilters, setColumnFilters] = useState<ColumnFiltersState>([{ id: 'owner', value: ['Ada'] }]);
      const table = useDataTable<Item>({
        data: ITEMS,
        columns: FILTER_COLUMNS,
        getRowId: item => item.id,
        clientSideFiltering: true,
        state: { columnFilters },
        onColumnFiltersChange: setColumnFilters,
      });
      return (
        <DataTable table={table} layout="grid" settings={{}}>
          <DataTable.Header />
          <DataTable.Body<Item> />
        </DataTable>
      );
    }
    const { container } = render(<FilteredGrid />);
    // Filtered to Ada's row: Beta (Bob's) is not in the table.
    expect(gridBodyMarkup(container)).not.toContain('Beta');
    openMenu();
    // Another column goes: the Owner filter stays.
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'City' }));
    expect(gridBodyMarkup(container)).not.toContain('Beta');
    // The filtered column goes: nothing on screen would show its filter, so the filter goes with it.
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    expect(gridBodyMarkup(container)).toContain('Beta');
  });

  it('does not render the header again for a resize: only the root restates the widths', () => {
    const renders = { name: 0 };
    const COUNTED: ColumnDef<Item>[] = [
      {
        id: 'name',
        accessorKey: 'name',
        size: 280,
        header: () => {
          renders.name += 1;
          return 'Name';
        },
      },
      { id: 'owner', accessorKey: 'owner', header: 'Owner', size: 200 },
    ];
    const { container } = render(<Grid settings={{}} columns={COUNTED} />);
    const before = renders.name;
    fireEvent.keyDown(screen.getByRole('separator', { name: 'Resize Owner column' }), { key: 'ArrowRight' });
    expect(container.innerHTML).toContain('--dtc1-w: 216px');
    expect(renders.name).toBe(before);
  });

  it('gives the gear a column of its own when the table has no action column', () => {
    render(<Grid settings={{}} columns={DATA_COLUMNS} />);
    expect(screen.getByRole('button', { name: 'Table settings' })).toBeInTheDocument();
  });
});

describe('columns hidden by default (`meta.defaultHidden`) and Reset to default', () => {
  /** City is hidden until the viewer shows it; Name is locked (`enableHiding: false`). */
  const DEFAULT_HIDDEN: ColumnDef<Item>[] = COLUMNS.map(column =>
    column.id === 'city'
      ? { ...column, meta: { ...column.meta, defaultHidden: true } }
      : column.id === 'name'
        ? { ...column, enableHiding: false }
        : column,
  );
  const resetRow = () => screen.getByRole('menuitem', { name: 'Reset to default' });

  it('starts a table with nothing kept without its hidden-by-default columns, listed unticked in the menu', () => {
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} columns={DEFAULT_HIDDEN} />);
    expect(headerColumns(container)).toEqual(['name', 'owner']);
    expect(gridBodyMarkup(container)).not.toContain('Kyiv');
    openMenu();
    expect(menuRows()).toEqual(['Name ✓', 'Owner ✓', 'City']);
    // Nothing is written until the viewer changes something.
    expect(stored()).toBeNull();
  });

  it('shows such a column from the menu, in its designed place, and keeps that choice', () => {
    const { container, unmount } = render(<Grid settings={{ storageKey: STORAGE_KEY }} columns={DEFAULT_HIDDEN} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'City' }));
    expect(headerColumns(container)).toEqual(['name', 'owner', 'city']);
    expect(stored()).toMatchObject({ hidden: [], shown: ['city'] });
    unmount();

    // The kept layout wins on the next visit.
    const { container: nextVisit } = render(<Grid settings={{ storageKey: STORAGE_KEY }} columns={DEFAULT_HIDDEN} />);
    expect(headerColumns(nextVisit)).toEqual(['name', 'owner', 'city']);
  });

  it('hides it again from its row, and forgets that it was shown', () => {
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} columns={DEFAULT_HIDDEN} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'City' }));
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'City' }));
    expect(headerColumns(container)).toEqual(['name', 'owner']);
    expect(stored()).toMatchObject({ hidden: ['city'] });
    expect(stored()).not.toHaveProperty('shown');
  });

  it('keeps such a column hidden under a layout the viewer kept before it was shown', () => {
    // A width kept for Owner: the layout says nothing about City, which stays as designed (hidden).
    store({ sizing: { owner: 240 } });
    const { container } = render(<Grid settings={{ storageKey: STORAGE_KEY }} columns={DEFAULT_HIDDEN} />);
    expect(headerColumns(container)).toEqual(['name', 'owner']);
  });

  it('never hides a column the table keeps, whatever its `defaultHidden`', () => {
    const locked = DEFAULT_HIDDEN.map(column =>
      column.id === 'name' ? { ...column, meta: { ...column.meta, defaultHidden: true } } : column,
    );
    const { container } = render(<Grid settings={{}} columns={locked} />);
    expect(headerColumns(container)).toEqual(['name', 'owner']);
  });

  it('leaves a cards table as designed', () => {
    function Cards() {
      const table = useDataTable<Item>({ data: ITEMS, columns: DEFAULT_HIDDEN, getRowId: item => item.id });
      return (
        <DataTable table={table} settings={{ storageKey: STORAGE_KEY }}>
          <DataTable.Header />
          <DataTable.Body<Item> />
        </DataTable>
      );
    }
    render(<Cards />);
    expect(screen.getByText('Kyiv')).toBeInTheDocument();
  });

  it('has no Reset to default unless the table offers it', () => {
    render(<Grid settings={{ storageKey: STORAGE_KEY }} columns={DEFAULT_HIDDEN} />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    expect(screen.queryByRole('menuitem', { name: 'Reset to default' })).not.toBeInTheDocument();
    // Nor the separator above it: the menu keeps only the one between its shown and hidden columns.
    expect(within(screen.getByRole('menu')).getAllByRole('separator')).toHaveLength(1);
  });

  it('offers Reset to default only once the layout differs from the design', () => {
    render(<Grid settings={{ storageKey: STORAGE_KEY, resetToDefault: true }} columns={DEFAULT_HIDDEN} />);
    openMenu();
    expect(resetRow()).toHaveAttribute('aria-disabled', 'true');
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'Owner' }));
    expect(resetRow()).not.toHaveAttribute('aria-disabled');
  });

  it('resets order, widths and visibility to the design and removes the kept layout', () => {
    const { container } = render(
      <Grid settings={{ storageKey: STORAGE_KEY, resetToDefault: true }} columns={DEFAULT_HIDDEN} />,
    );
    // Widen Owner, show City, move Owner after City, hide nothing else.
    fireEvent.keyDown(screen.getByRole('separator', { name: 'Resize Owner column' }), { key: 'ArrowRight' });
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'City' }));
    fireEvent.keyDown(screen.getByRole('menuitemcheckbox', { name: 'Owner' }), { key: 'ArrowDown', altKey: true });
    expect(headerColumns(container)).toEqual(['name', 'city', 'owner']);
    expect(container.innerHTML).toContain('--dtc3-w: 216px');
    expect(stored()).not.toBeNull();

    fireEvent.click(resetRow());
    expect(headerColumns(container)).toEqual(['name', 'owner']);
    // select 48, name, then owner at its designed 200px again.
    expect(container.innerHTML).toContain('--dtc2-w: 200px');
    expect(localStorage.getItem(gridPrefsStorageKey(STORAGE_KEY))).toBeNull();

    // The design is what the menu lists again.
    openMenu();
    expect(menuRows()).toEqual(['Name ✓', 'Owner ✓', 'City']);
  });

  it('resets the filter of a column the reset hides, and no other filter', () => {
    const FILTERED: ColumnDef<Item>[] = [
      { id: 'name', accessorKey: 'name', header: 'Name', size: 280 },
      {
        id: 'owner',
        accessorKey: 'owner',
        header: 'Owner',
        size: 200,
        filterFn: multiSelectFilterFn as unknown as ColumnDef<Item>['filterFn'],
        meta: { filter: { options: [{ id: 'Ada', label: 'Ada', value: 'Ada' }] } },
      },
      {
        id: 'city',
        accessorKey: 'city',
        header: 'City',
        size: 160,
        filterFn: multiSelectFilterFn as unknown as ColumnDef<Item>['filterFn'],
        meta: { defaultHidden: true, filter: { options: [{ id: 'Kyiv', label: 'Kyiv', value: 'Kyiv' }] } },
      },
    ];
    function FilteredGrid() {
      const [columnFilters, setColumnFilters] = useState<ColumnFiltersState>([]);
      const table = useDataTable<Item>({
        data: ITEMS,
        columns: FILTERED,
        getRowId: item => item.id,
        clientSideFiltering: true,
        state: { columnFilters },
        onColumnFiltersChange: setColumnFilters,
      });
      return (
        <>
          {/* The applied filters, as the page holds them. */}
          <output aria-label="Applied filters">
            {columnFilters.map(filter => `${filter.id}=${String(filter.value)}`).join(' ')}
          </output>
          <DataTable table={table} layout="grid" settings={{ resetToDefault: true }}>
            <DataTable.Header />
            <DataTable.Body<Item> />
          </DataTable>
        </>
      );
    }
    const applied = () => screen.getByRole('status', { name: 'Applied filters' });
    render(<FilteredGrid />);
    openMenu();
    fireEvent.click(screen.getByRole('menuitemcheckbox', { name: 'City' }));
    // Filter Owner and City from their headers.
    for (const [column, option] of [
      ['Owner', 'Ada'],
      ['City', 'Kyiv'],
    ]) {
      fireEvent.click(screen.getByRole('button', { name: `Filter by ${column}` }));
      // The panel closed before still fades out beside this one: act in this column's own.
      const panel = within(screen.getByRole('dialog', { name: column }));
      fireEvent.click(panel.getByRole('button', { name: new RegExp(option) }));
      fireEvent.click(panel.getByRole('button', { name: 'Apply' }));
    }
    expect(applied()).toHaveTextContent('owner=Ada city=Kyiv');

    openMenu();
    fireEvent.click(resetRow());
    // City went off screen with its filter; Owner stays filtered.
    expect(applied()).toHaveTextContent(/^owner=Ada$/);
  });
});

describe('createGridPrefsStore reset', () => {
  it('removes the kept layout and tells its subscribers, once', () => {
    store({ hidden: ['owner'], shown: ['city'] });
    const prefs = createGridPrefsStore(STORAGE_KEY);
    expect(prefs.get()).toEqual({ order: [], hidden: ['owner'], shown: ['city'], sizing: {} });
    const listener = vi.fn();
    prefs.subscribe(listener);
    prefs.reset();
    expect(prefs.get()).toEqual({ order: [], hidden: [], sizing: {} });
    expect(stored()).toBeNull();
    expect(listener).toHaveBeenCalledTimes(1);
    prefs.reset();
    expect(listener).toHaveBeenCalledTimes(1);
  });
});

describe('buildGridLayout with columns hidden by default', () => {
  it('leaves them out unless the viewer showed them', () => {
    const columns: ColumnDef<Item>[] = DATA_COLUMNS.map(column =>
      column.id === 'owner' ? { ...column, meta: { defaultHidden: true } } : column,
    );
    const ids = (options: GridLayoutOptions) =>
      renderHook(() => {
        const table = useDataTable<Item>({ data: ITEMS, columns });
        return buildGridLayout(table.getVisibleFlatColumns(), options).columns.map(column => column.id);
      }).result.current;
    expect(ids({})).toEqual(['name', 'city']);
    expect(ids({ shown: ['owner'] })).toEqual(['name', 'owner', 'city']);
    // The viewer's own hidden list still applies to a column shown from its default.
    expect(ids({ shown: ['owner'], hidden: ['owner'] })).toEqual(['name', 'city']);
  });
});
