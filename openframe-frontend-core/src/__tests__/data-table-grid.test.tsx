import { fireEvent, render, renderHook, screen } from '@testing-library/react';
import { type UIEvent, useState } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ComposerDockHeightContext } from '../components/navigation/app-layout-context';
import {
  actionColumn,
  DataTable,
  selectionColumn,
  type ColumnDef,
  type DataTableSortState,
  type RowSelectionState,
} from '../components/ui/data-table';
import {
  buildGridLayout,
  createGridScrollController,
  GRID_FILLER_ID,
  gridCellClass,
  type GridColumn,
  type GridLayoutOptions,
} from '../components/ui/data-table/data-table-grid';
import { DATA_TABLE_ROW_FRAME_CLASS } from '../components/ui/data-table/data-table-row-classes';
import { useDataTable } from '../components/ui/data-table/use-data-table';
import { LoadingWhen } from '../components/ui/loading-scope';

/**
 * The grid layout (`<DataTable layout="grid">`). jsdom has no layout, so what is locked here is the structure and the
 * state: the column order and pinning rule, the grid being the one form of the body at every width, the classes that make a row 48px and one line, selection on memoised rows, and
 * a checkbox inside a row link. Sizes, sticky positions and gradients are measured in the browser on the stories.
 */

interface Item {
  id: string;
  name: string;
  owner: string;
}

const ITEMS: Item[] = [
  { id: 'a', name: 'Alpha', owner: 'Ada' },
  { id: 'b', name: 'Beta', owner: 'Bob' },
  { id: 'c', name: 'Gamma', owner: 'Cy' },
];

const COLUMNS: ColumnDef<Item>[] = [
  // Given LAST on purpose: the grid still draws it first.
  actionColumn<Item>({ id: 'more', cell: () => <button type="button">More</button> }),
  {
    id: 'name',
    accessorKey: 'name',
    header: 'Name',
    size: 280,
    meta: { sortable: true, gridCell: ({ row }) => <DataTable.Cell text={`grid:${row.original.name}`} /> },
  },
  {
    id: 'owner',
    accessorKey: 'owner',
    header: 'Owner',
    size: 200,
    meta: { gridCell: ({ row }) => `grid:${row.original.owner}` },
  },
  selectionColumn<Item>(),
];

function Grid({
  items = ITEMS,
  layout = 'grid',
  loading = false,
  maxHeight,
  minRows,
  header = true,
  columns = COLUMNS,
}: {
  items?: Item[];
  layout?: 'grid' | 'cards';
  loading?: boolean;
  maxHeight?: number | 'fill';
  minRows?: number;
  header?: boolean;
  columns?: ColumnDef<Item>[];
}) {
  const [rowSelection, setRowSelection] = useState<RowSelectionState>({});
  const [sort, setSort] = useState<DataTableSortState | null>(null);
  const table = useDataTable<Item>({
    data: loading ? [] : items,
    columns,
    getRowId: item => item.id,
    enableRowSelection: true,
    state: { rowSelection },
    onRowSelectionChange: setRowSelection,
  });
  return (
    <DataTable table={table} layout={layout} maxHeight={maxHeight}>
      <DataTable.Meta>
        <DataTable.RowCount />
      </DataTable.Meta>
      {header && (
        <DataTable.Header
          sort={sort}
          onSortChange={id => setSort({ id, desc: sort?.id === id ? !sort.desc : false })}
          loading={loading}
        />
      )}
      <DataTable.Body<Item>
        loading={loading}
        skeletonRows={2}
        minRows={minRows}
        rowHref={item => `/items/${item.id}`}
      />
    </DataTable>
  );
}

/** The opening tag of the element carrying `marker` (an attribute or a class), read off the markup. */
function openingTag(container: HTMLElement, marker: string): string {
  return new RegExp(`<[a-z]+[^>]*${marker}[^>]*>`).exec(container.innerHTML)?.[0] ?? '';
}

/** The markup of the grid form of the body (from its opening tag on). */
function gridHeaderMarkup(container: HTMLElement): string {
  const html = container.innerHTML;
  return html.slice(html.indexOf('data-grid-header="'), html.indexOf('data-grid-body'));
}

/** The markup of the grid form of the body (from its opening tag on). */
function gridBodyMarkup(container: HTMLElement): string {
  return container.innerHTML.slice(container.innerHTML.indexOf('data-grid-body'));
}

/** How many row slots the table draws: a loaded row and a loading row carry the same marker. */
function rowSlots(container: HTMLElement): number {
  return container.innerHTML.split('data-loading-item').length - 1;
}

/** A grid table with rows and an infinite footer that is reading the next page. */
function GridLoadingMore() {
  const table = useDataTable<Item>({ data: ITEMS, columns: COLUMNS, getRowId: item => item.id });
  return (
    <DataTable table={table} layout="grid">
      <DataTable.Header />
      <DataTable.Body<Item> />
      <DataTable.InfiniteFooter hasNextPage isFetchingNextPage onLoadMore={() => undefined} skeletonRows={2} />
    </DataTable>
  );
}

/** Which edges have a gradient, in document order. */
function gradientEdges(container: HTMLElement): string[] {
  return [...container.innerHTML.matchAll(/data-grid-gradient="(\w+)"/g)].map(match => match[1] ?? '');
}

/** Each gradient's inline style, in document order. */
function gradientStyles(container: HTMLElement): string[] {
  return [...container.innerHTML.matchAll(/data-grid-gradient="\w+"[^>]*style="([^"]*)"/g)].map(
    match => match[1] ?? '',
  );
}

/** A row's checkbox, by the row's place in the table. */
function gridRowCheckbox(index: number): HTMLElement {
  const all = screen.getAllByRole('checkbox', { name: 'Select row' });
  const checkbox = all[index];
  if (!checkbox) throw new Error(`no grid checkbox ${index}`);
  return checkbox;
}

describe('buildGridLayout', () => {
  function layoutOf(columns: ColumnDef<Item>[], options?: GridLayoutOptions) {
    return renderHook(() => {
      const table = useDataTable<Item>({ data: ITEMS, columns });
      return buildGridLayout(table.getVisibleFlatColumns(), options);
    }).result.current;
  }

  it('orders selection first and actions last, and gives the free width to the last data column', () => {
    const layout = layoutOf(COLUMNS);
    expect(layout.columns.map(column => column.id)).toEqual(['select', 'name', 'owner', 'more']);
    // No empty column before the actions: the last data column grows instead.
    expect(layout.columns.filter(column => column.grow).map(column => column.id)).toEqual(['owner']);
    const owner = layout.columns.find(column => column.id === 'owner') as GridColumn;
    expect(gridCellClass(owner, 'body').split(' ')).toEqual(expect.arrayContaining(['flex-auto', 'shrink-0']));
  });

  it('keeps a filler only for a table with no data column to grow', () => {
    const layout = layoutOf(COLUMNS.filter(column => column.id !== 'name' && column.id !== 'owner'));
    expect(layout.columns.map(column => column.id)).toEqual(['select', GRID_FILLER_ID, 'more']);
  });

  it('pins the selection and the first data column left and the actions right, with their offsets', () => {
    const layout = layoutOf([...COLUMNS, actionColumn<Item>({ id: 'open', cell: () => null })]);
    const byId = Object.fromEntries(layout.columns.map(column => [column.id, column]));
    expect(byId.select).toMatchObject({ pin: 'left', offset: 0, size: 48 });
    expect(byId.name).toMatchObject({ pin: 'left', offset: 48, size: 280 });
    expect(byId.owner?.pin).toBeUndefined();
    // Right offsets count from the right edge: the last action sits at 0.
    // Each action is a column of its own: the first opens the block with its divider, and every action but the last
    // carries the divider to the next one.
    expect(byId.open).toMatchObject({
      pin: 'right',
      offset: 0,
      size: 56,
      startsRightBlock: false,
      dividedRight: false,
    });
    expect(byId.more).toMatchObject({ pin: 'right', offset: 56, size: 56, startsRightBlock: true, dividedRight: true });
    expect(layout.pinnedLeft).toBe(328);
    expect(layout.pinnedRight).toBe(112);
  });

  it('draws a divider on each side of an action column that has another action after it', () => {
    const layout = layoutOf([...COLUMNS, actionColumn<Item>({ id: 'open', cell: () => null })]);
    const byId = Object.fromEntries(layout.columns.map(column => [column.id, column]));
    const classesOf = (id: string) => gridCellClass(byId[id], 'body').split(' ');
    expect(classesOf('more')).toEqual(expect.arrayContaining(['border-l', 'border-r']));
    expect(classesOf('open')).not.toContain('border-l');
    expect(classesOf('open')).not.toContain('border-r');
  });

  it('pins the action columns right, except in a product screen, where Safari misplaces a pin in a scaled box', () => {
    const more = layoutOf(COLUMNS).columns.find(column => column.id === 'more');
    if (!more) throw new Error('the action column is missing');
    for (const section of ['header', 'body'] as const) {
      expect(gridCellClass(more, section).split(' ')).toEqual(
        expect.arrayContaining(['sticky', '[.product-screen-frame_&]:static']),
      );
    }
  });

  it('pins only the first data column when there is no selection column', () => {
    const layout = layoutOf(COLUMNS.filter(column => column.id !== 'select'));
    expect(layout.columns[0]).toMatchObject({ id: 'name', pin: 'left', offset: 0 });
    expect(layout.pinnedLeft).toBe(280);
  });

  it('keeps a column that cannot be hidden, whatever the stored layout hides', () => {
    const kept = COLUMNS.map(column => (column.id === 'name' ? { ...column, enableHiding: false } : column));
    expect(layoutOf(kept, { hidden: ['name', 'owner'] }).columns.map(column => column.id)).toEqual([
      'select',
      'name',
      'more',
    ]);
  });
});

describe('createGridScrollController', () => {
  /** A scroll event's shape, as far as the controller reads it. */
  function scrollEventOn(element: HTMLDivElement) {
    return { currentTarget: element } as unknown as UIEvent<HTMLDivElement>;
  }

  it('keeps the header at the body position, and the body at the header position', () => {
    const controller = createGridScrollController(false);
    const header = document.createElement('div');
    const body = document.createElement('div');
    controller.setHeaderViewport(header);
    controller.setViewport(body);

    body.scrollLeft = 120;
    controller.onViewportScroll(scrollEventOn(body));
    expect(header.scrollLeft).toBe(120);

    // The header scrolled by itself: a control inside it was focused or scrolled into view.
    header.scrollLeft = 40;
    controller.onHeaderScroll(scrollEventOn(header));
    expect(body.scrollLeft).toBe(40);
  });

  it('reports the left edge once the body is scrolled away from its start', () => {
    const controller = createGridScrollController(false);
    const body = document.createElement('div');
    controller.setViewport(body);
    expect(controller.edges.get() & 1).toBe(0);
    body.scrollLeft = 10;
    controller.onViewportScroll(scrollEventOn(body));
    expect(controller.edges.get() & 1).toBe(1);
  });
});

describe('DataTable grid layout', () => {
  it('draws the next page’s loading rows once, as grid rows: the footer adds none of its own', () => {
    const { container } = render(<GridLoadingMore />);
    // The loaded rows and the two loading rows the body draws; the footer's own two would make it two more.
    expect(rowSlots(container)).toBe(ITEMS.length + 2);
  });

  it('is the grid at every width: no card form in the tree, nothing hidden by a breakpoint', () => {
    const { container } = render(<Grid />);
    for (const part of ['data-grid-body', 'data-grid-header', 'data-grid-meta']) {
      // `hidden` as a class of its own (not `overflow-hidden`), or anything switched at `md`.
      expect(openingTag(container, part)).not.toMatch(/[\s"]hidden[\s"]|content-md:/);
    }
    // Each row is drawn once, as grid cells: the card cell (`cell`) of a column with a `gridCell` is not drawn.
    expect(screen.getByText('grid:Alpha')).toBeTruthy();
    expect(screen.queryByText('Alpha')).toBeNull();
    expect(screen.getAllByRole('checkbox', { name: 'Select row' })).toHaveLength(ITEMS.length);
  });

  it('pins the action columns at every width, and the left block on a desktop with room for it only', () => {
    const { container } = render(<Grid />);
    const [row] = gridBodyMarkup(container).split('group/gridrow').slice(1);
    const cells = [...(row ?? '').matchAll(/class="([^"]*\bh-12\b[^"]*)"/g)].map(match => match[1] ?? '');
    // select, name, owner, more.
    expect(cells).toHaveLength(4);
    const pin = (cell: string | undefined) =>
      /(^| )sticky( |$)/.test(cell ?? '')
        ? 'always'
        : /(^| )lg:content-md:sticky( |$)/.test(cell ?? '')
          ? 'desktop with room'
          : 'none';
    expect(cells.map(pin)).toEqual(['desktop with room', 'desktop with room', 'none', 'always']);
    // Never by the window alone (a desktop's narrow content column lays out as a phone's and must not pin), and never
    // by the content area alone (a tablet's page is 720px of content too).
    for (const cell of cells) expect(cell).not.toMatch(/(^| )(lg|content-md|content-lg):(sticky|z-\[1\])( |$)/);
    // The left gradient starts at the pinned block's edge only where the block is pinned.
    const root = openingTag(container, 'data-grid-root');
    expect(root).toContain('[--dt-pin-l:0px]');
    // The same two conditions as the cells: the window's `lg` and the content area's `md`.
    expect(root).toMatch(/ lg:content-md:\[--dt-pin-l:var\(--dt-pin-l-wide\)\]/);
    expect(root).not.toMatch(/ lg:\[--dt-pin-l:|content-lg:/);
  });

  it('leaves a cards table untouched: no grid form at all', () => {
    const { container } = render(<Grid layout="cards" />);
    expect(container.innerHTML).not.toContain('data-grid-body');
    expect(container.innerHTML).not.toContain('data-grid-header');
    expect(screen.queryByText('grid:Alpha')).toBeNull();
  });

  it('draws every grid cell 48px high and the plain text cell on one line', () => {
    const { container } = render(<Grid />);
    const gridBody = gridBodyMarkup(container);
    const cellBoxes = [
      ...gridBody.matchAll(/class="(isolate flex h-12 items-center border-b border-ods-border[^"]*)"/g),
    ].map(match => match[1]);
    // 3 rows x (select, name, owner, more).
    expect(cellBoxes).toHaveLength(12);
    // A string cell (the owner column's grid form) is the default one-line text.
    expect(screen.getByText('grid:Ada').className).toContain('truncate');
  });

  it('keeps what a cell draws inside the cell: every cell is its own stacking context', () => {
    // An input at `z-10` in a scrolling cell painted over the pinned column (`z-[1]`). Each cell isolates its content.
    const { container } = render(<Grid />);
    const cells = [...gridBodyMarkup(container).matchAll(/class="([^"]*\bh-12 items-center[^"]*)"/g)].map(m => m[1]);
    expect(cells.length).toBeGreaterThan(0);
    for (const cell of cells) expect(cell.split(' ')).toContain('isolate');
    expect(DATA_TABLE_ROW_FRAME_CLASS.split(' ')).toContain('isolate');
  });

  it('keeps every row 48px high when a column has two-line cells', () => {
    const twoLine = COLUMNS.map(column =>
      column.id === 'owner' ? { ...column, meta: { ...column.meta, gridSecondLine: true } } : column,
    );
    const { container } = render(<Grid columns={twoLine} />);
    expect(gridBodyMarkup(container)).not.toContain('h-16');
    expect(gridBodyMarkup(container)).toContain('flex h-12 items-center border-b border-ods-border');
    expect(gridHeaderMarkup(container)).toContain('flex h-12 items-center border-b border-ods-border');
  });

  it('joins the body to the header: the body drops its top edge under a grid header', () => {
    const { container } = render(<Grid />);
    expect(openingTag(container, 'data-grid-header')).toContain('peer/gridheader');
    expect(openingTag(container, 'data-grid-body')).toContain('peer-data-[grid-header]/gridheader:border-t-0');
  });

  it('in fixed-height mode is one viewport: the body has no scroller of its own', () => {
    const { container } = render(<Grid maxHeight={360} />);
    expect(container.innerHTML).toContain('--data-table-max-height: 360px');
    expect(openingTag(container, 'data-grid-body')).not.toContain('border');
    expect(openingTag(container, 'data-grid-header')).toContain('sticky top-0');
    // Four gradients, one per edge, around the one viewport.
    expect(gradientEdges(container)).toEqual(['left', 'right', 'top', 'bottom']);
    // Each is the design's shade: into the page's colour, darker than the rows, never into the rows' own fill.
    const shades = gradientStyles(container);
    expect(shades).toHaveLength(4);
    expect(shades.every(shade => shade.includes('var(--color-bg) 100%'))).toBe(true);
  });

  // CU-17tkuw69x1m: an empty body only one viewport wide could not scroll, and the header (kept at the body's scroll
  // position) left the columns past the right edge, an applied filter included, out of reach.
  it.each([
    ['page', undefined],
    ['fixed-height', 360],
  ] as const)('keeps an empty body as wide as its columns, with the message in view (%s mode)', (_mode, maxHeight) => {
    const { container } = render(<Grid items={[]} maxHeight={maxHeight} />);
    const body = gridBodyMarkup(container);
    expect(screen.getByText('No results found')).toBeTruthy();
    // One box as wide as its widest child: a sticky message moves only inside its parent.
    expect(openingTag(container, 'data-grid-empty')).toMatch(/class="w-max min-w-full"/);
    // A zero-high row of every column, in the grid's order, each at its column's width.
    const start = body.indexOf('data-grid-blank-row');
    const blankRow = body.slice(start, body.indexOf('</div></div>', start));
    expect([...blankRow.matchAll(/width: var\(--dtc(\d)-w\)/g)].map(match => match[1])).toEqual(['0', '1', '2', '3']);
    expect(blankRow).not.toContain('h-12');
    // The message: one viewport wide, kept at the left edge, under the gradients (no z-index of its own).
    const message = openingTag(container, 'sticky left-0 w-0');
    expect(message).toContain('min-w-[min(100%,var(--dt-viewport-w,100%))]');
    expect(message).not.toMatch(/\bz-\[/);
  });

  // Hosts leave the header out of an empty table (LiveTable `showHeader`): with nothing past the edge to reach, the box
  // must not scroll or shade.
  it.each([
    ['page', undefined],
    ['fixed-height', 360],
  ] as const)('keeps an empty body one viewport wide when no header is drawn (%s mode)', (_mode, maxHeight) => {
    const { container } = render(<Grid items={[]} maxHeight={maxHeight} header={false} />);
    expect(screen.getByText('No results found')).toBeTruthy();
    expect(container.innerHTML).not.toContain('data-grid-header');
    expect(openingTag(container, 'data-grid-empty')).toMatch(/class="w-max min-w-full"/);
    expect(container.innerHTML).not.toContain('data-grid-blank-row');
  });

  // CU-17tkuw6af0q: `minRows` reserves a short page's height without drawing it. The grid drew the missing rows as
  // empty 48px rows with dividers, so a short page showed a block of blank rows under its real ones.
  it('reserves a short page’s missing rows as room under the block, drawing no row for them', () => {
    const { container } = render(<Grid minRows={5} />);
    expect(rowSlots(container)).toBe(3);
    // No blank row of cells: the only blank row the body may hold is the empty state's zero-high one.
    expect(container.innerHTML).not.toContain('data-grid-blank-row');
    // The block closes at the last real row; the two missing rows (2 × 48px) are room under it, on the bordered
    // element itself, so it stays the header's peer (a wrapper would bring back its top edge and corners).
    const body = openingTag(container, 'data-grid-body');
    expect(body).toContain('margin-bottom: 96px');
    expect(body).toContain('peer-data-[grid-header]/gridheader:border-t-0');
  });

  it('adds no room under a full page', () => {
    const { container } = render(<Grid minRows={3} />);
    expect(openingTag(container, 'data-grid-body')).not.toContain('margin-bottom');
  });

  it('pads nothing in fixed-height mode: the table’s height is the host’s', () => {
    const { container } = render(<Grid minRows={5} maxHeight={360} />);
    expect(rowSlots(container)).toBe(3);
    expect(container.innerHTML).not.toContain('data-grid-blank-row');
    expect(container.innerHTML).not.toContain('margin-bottom');
  });

  describe('an empty body with minRows', () => {
    const offsetHeight = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'offsetHeight');
    afterEach(() => {
      if (offsetHeight) Object.defineProperty(HTMLElement.prototype, 'offsetHeight', offsetHeight);
    });

    /** jsdom lays nothing out: the empty state's box measures `height`, everything else 0. */
    function measureEmptyBox(height: number) {
      Object.defineProperty(HTMLElement.prototype, 'offsetHeight', {
        configurable: true,
        get(this: HTMLElement) {
          return this.hasAttribute('data-grid-empty') ? height : 0;
        },
      });
    }

    it('draws the message at its own height and keeps the rest of the page as room under the block', () => {
      measureEmptyBox(100);
      const { container } = render(<Grid items={[]} minRows={5} />);
      expect(screen.getByText('No results found')).toBeTruthy();
      // No box the page's height around the message: it sits at the top of a block of its own height.
      expect(container.innerHTML).not.toContain('min-height');
      // 5 × 48px = 240px reserved in all: 100px of block, 140px of room under it.
      expect(openingTag(container, 'data-grid-body')).toContain('margin-bottom: 140px');
    });

    it('adds no room when the message is taller than the page', () => {
      measureEmptyBox(300);
      const { container } = render(<Grid items={[]} minRows={5} />);
      expect(openingTag(container, 'data-grid-body')).not.toContain('margin-bottom');
    });

    it('reserves nothing in fixed-height mode', () => {
      measureEmptyBox(100);
      const { container } = render(<Grid items={[]} minRows={5} maxHeight={360} />);
      expect(container.innerHTML).not.toContain('min-height');
      expect(container.innerHTML).not.toContain('margin-bottom');
    });
  });

  it('draws loading rows as grid rows: one bar per data cell, none in the utility cells', () => {
    const { container } = render(<Grid loading />);
    const gridBody = gridBodyMarkup(container);
    const rows = gridBody.split('aria-hidden="true" data-loading-item').slice(1);
    expect(rows).toHaveLength(2);
    // name + owner.
    expect((rows[0]?.match(/w-3\/4/g) ?? []).length).toBe(2);
    expect(rows[0]).not.toContain('w-1/2');
  });

  it('draws a second, shorter bar in the loading cells of a column whose cells have a second line', () => {
    const twoLine = COLUMNS.map(column =>
      column.id === 'owner' ? { ...column, meta: { ...column.meta, gridSecondLine: true } } : column,
    );
    const { container } = render(<Grid loading columns={twoLine} />);
    const rows = gridBodyMarkup(container).split('aria-hidden="true" data-loading-item').slice(1);
    expect((rows[0]?.match(/w-3\/4/g) ?? []).length).toBe(2);
    expect((rows[0]?.match(/w-1\/2/g) ?? []).length).toBe(1);
  });

  it('names no column while loading: a bar in each data header cell, no sort control, no resize handle', () => {
    const { container } = render(<Grid loading />);
    const header = gridHeaderMarkup(container);
    // name + owner.
    expect(header.match(/data-grid-header-loading/g)).toHaveLength(2);
    expect(header).not.toContain('>Name<');
    expect(header).not.toContain('>Owner<');
    expect(header).not.toContain('data-grid-resize-handle');
    expect(header).not.toContain('cursor-pointer');
    // "Select all" is no column name, and its place does not depend on the columns: it stays.
    expect(header).toContain('Select all rows');
  });

  it('names no column in a page loading scope either, with no loading prop of its own', () => {
    const { container } = render(
      <LoadingWhen loading>
        <Grid />
      </LoadingWhen>,
    );
    expect(gridHeaderMarkup(container).match(/data-grid-header-loading/g)).toHaveLength(2);
  });

  it('names its columns once loaded', () => {
    const { container } = render(<Grid />);
    const header = gridHeaderMarkup(container);
    expect(header).not.toContain('data-grid-header-loading');
    expect(header).toContain('>Name<');
    expect(header).toContain('>Owner<');
  });

  it('repaints a row checkbox when only the selection changes (rows are memoised)', () => {
    render(<Grid />);
    expect(gridRowCheckbox(1).getAttribute('aria-checked')).toBe('false');
    fireEvent.click(gridRowCheckbox(1));
    expect(gridRowCheckbox(1).getAttribute('aria-checked')).toBe('true');
    expect(gridRowCheckbox(0).getAttribute('aria-checked')).toBe('false');
  });

  it('checks "select all" only when every row is selected', () => {
    render(<Grid />);
    const selectAll = () => screen.getByRole('checkbox', { name: 'Select all rows' });
    fireEvent.click(gridRowCheckbox(0));
    fireEvent.click(gridRowCheckbox(1));
    expect(selectAll().getAttribute('aria-checked')).toBe('false');
    fireEvent.click(gridRowCheckbox(2));
    expect(selectAll().getAttribute('aria-checked')).toBe('true');
    fireEvent.click(selectAll());
    expect(gridRowCheckbox(0).getAttribute('aria-checked')).toBe('false');
  });

  it('a checkbox inside a row link toggles and does not follow the link', () => {
    render(<Grid />);
    const event = new MouseEvent('click', { bubbles: true, cancelable: true });
    fireEvent(gridRowCheckbox(0), event);
    expect(gridRowCheckbox(0).getAttribute('aria-checked')).toBe('true');
    expect(event.defaultPrevented).toBe(true);
  });

  it('an action button inside a row link does not follow the link; a plain cell does', () => {
    render(<Grid />);
    const onAction = new MouseEvent('click', { bubbles: true, cancelable: true });
    const buttons = screen.getAllByRole('button', { name: 'More' });
    expect(buttons).toHaveLength(ITEMS.length);
    const gridButton = buttons[0];
    if (!gridButton) throw new Error('no grid action button');
    fireEvent(gridButton, onAction);
    expect(onAction.defaultPrevented).toBe(true);

    const onCell = new MouseEvent('click', { bubbles: true, cancelable: true });
    fireEvent(screen.getByText('grid:Ada'), onCell);
    expect(onCell.defaultPrevented).toBe(false);
  });

  /** A column's width as the grid's root states it (its CSS variable), in px. */
  function columnWidth(container: HTMLElement, index: number): number {
    return Number(new RegExp(`--dtc${index}-w: (\\d+)px`).exec(container.innerHTML)?.[1]);
  }

  it('states every column width once, on the root, and reads it in the cells', () => {
    const { container } = render(<Grid />);
    // select 48, name 280, owner 200, more 56.
    expect([0, 1, 2, 3].map(index => columnWidth(container, index))).toEqual([48, 280, 200, 56]);
    expect(container.innerHTML).toContain('width: var(--dtc1-w)');
    expect(container.innerHTML).toContain('--dt-pin-l-wide: 328px');
  });

  it('resizes a column from its handle with the arrow keys, down to its minimum', () => {
    const { container } = render(<Grid />);
    const handle = screen.getByRole('separator', { name: 'Resize Owner column' });

    fireEvent.keyDown(handle, { key: 'ArrowRight' });
    expect(columnWidth(container, 2)).toBe(216);
    // No other column moves.
    expect(columnWidth(container, 1)).toBe(280);

    for (let press = 0; press < 20; press += 1) fireEvent.keyDown(handle, { key: 'ArrowLeft' });
    // A text column never goes under 120px.
    expect(columnWidth(container, 2)).toBe(120);
  });

  it('gives utility columns no resize handle', () => {
    render(<Grid />);
    // name and owner only: the selection and action columns keep their width.
    expect(screen.getAllByRole('separator')).toHaveLength(2);
  });

  it('places every resize handle against its own header cell at every width, the pinned first column included', () => {
    const { container } = render(<Grid />);
    // The header cells of the data columns, by column id: each one holds a resize handle.
    const cells = new Map(
      [
        ...gridHeaderMarkup(container).matchAll(
          /<div class="([^"]*)"[^>]*data-grid-header-cell="true"[^>]*data-grid-col="([^"]+)"/g,
        ),
      ].map(match => [match[2] ?? '', (match[1] ?? '').split(' ')] as const),
    );
    expect([...cells.keys()]).toEqual(['name', 'owner']);
    expect(screen.getAllByRole('separator')).toHaveLength(cells.size);
    // A positioned box with no breakpoint on it: the left pin's `lg:content-md:sticky` is not one on a tablet, a
    // phone or in a narrow content column, where the handle would be placed against the header's frame instead.
    for (const classes of cells.values()) {
      expect(classes.some(name => name === 'relative' || name === 'sticky')).toBe(true);
    }
    // The first data column is the pinned one, and it still pins where there is room.
    expect(cells.get('name')).toContain('lg:content-md:sticky');
  });

  it('marks the column being dragged, and clears the mark on release', () => {
    const { container } = render(<Grid />);
    const handle = screen.getByRole('separator', { name: 'Resize Owner column' });
    fireEvent.pointerDown(handle, { button: 0, clientX: 500, pointerId: 1 });
    expect(container.innerHTML).toContain('--dtc2-g: 1');
    fireEvent.pointerUp(handle, { pointerId: 1 });
    // Every cell reads the variable; only the root sets it, and only during the drag.
    expect(container.innerHTML).not.toContain('--dtc2-g: 1');
  });

  it('follows the pointer while a handle is dragged and keeps the last position on release', () => {
    const { container } = render(<Grid />);
    const handle = screen.getByRole('separator', { name: 'Resize Owner column' });
    fireEvent.pointerDown(handle, { button: 0, clientX: 500, pointerId: 1 });
    fireEvent.pointerMove(handle, { clientX: 520, pointerId: 1 });
    fireEvent.pointerMove(handle, { clientX: 540, pointerId: 1 });
    fireEvent.pointerUp(handle, { pointerId: 1 });
    // 200 + 40: the moves of one frame are one write, and the release writes what is pending.
    expect(columnWidth(container, 2)).toBe(240);
  });

  it('ends a drag whose pointer capture is lost, with no release to follow', () => {
    const { container } = render(<Grid />);
    const handle = screen.getByRole('separator', { name: 'Resize Owner column' });
    fireEvent.pointerDown(handle, { button: 0, clientX: 500, pointerId: 1 });
    fireEvent.pointerMove(handle, { clientX: 540, pointerId: 1 });
    fireEvent.lostPointerCapture(handle, { pointerId: 1 });
    expect(container.innerHTML).not.toContain('--dtc2-g: 1');
    expect(columnWidth(container, 2)).toBe(240);
    // The drag is over: the pointer no longer moves the column.
    fireEvent.pointerMove(handle, { clientX: 700, pointerId: 1 });
    fireEvent.pointerUp(handle, { pointerId: 1 });
    expect(columnWidth(container, 2)).toBe(240);
  });

  it('measures a fill table before its first paint: it is never drawn at the fallback height', () => {
    const { container } = render(<Grid maxHeight="fill" />);
    // jsdom has no layout: the table's top is 0 and the window is 768px high, so the height left is the window's.
    // What matters is that the first committed markup already holds a measured height, not `70dvh`.
    expect(container.innerHTML).toContain(`--data-table-max-height: ${window.innerHeight}px`);
    expect(container.innerHTML).not.toContain('70dvh');
  });

  it('keeps the results row one line high when it has no count to show', () => {
    const { container } = render(<Grid items={[]} />);
    const meta = openingTag(container, 'data-grid-meta');
    // No rows: `DataTable.RowCount` draws nothing, and the row still reserves its line.
    expect(meta).toContain('min-h-[calc(1lh+var(--spacing-system-xxs))]');
    expect(meta).toContain('text-h6');
    expect(screen.queryByText(/results?$/)).not.toBeInTheDocument();
  });

  it('shows an applied sort on the header: primary label, direction arrow', () => {
    const { container } = render(<Grid />);
    const label = () => screen.getByText('Name');
    expect(label().className).toContain('text-ods-text-secondary');
    fireEvent.click(label());
    expect(label().className).toContain('text-ods-text-primary');
    // One line, never wrapped.
    expect(label().className).toContain('whitespace-nowrap');
    expect(container.innerHTML).toContain('text-ods-accent');
  });
});

describe('DataTable fill height under the floating composer dock', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  /** The page's scroller as `AppLayout` draws it: padded by the dock it lies under, which it is told the height of. */
  function Page({ dock }: { dock: number }) {
    return (
      <ComposerDockHeightContext.Provider value={dock}>
        <main data-testid="scroller" style={{ overflowY: 'auto', paddingBottom: `${dock}px` }}>
          <Grid maxHeight="fill" />
        </main>
      </ComposerDockHeightContext.Provider>
    );
  }

  // CU-17tkuw6633f: the dock's height now lands inside the dock's own ResizeObserver delivery. `<main>` is its sibling,
  // so a table watching `<main>`'s content box left a notification undelivered there (the "ResizeObserver loop" error).
  it("re-measures when the dock's height changes, watching the scroller's border box", () => {
    const observed: Array<{ target: Element; options?: ResizeObserverOptions }> = [];
    vi.stubGlobal(
      'ResizeObserver',
      class {
        observe(target: Element, options?: ResizeObserverOptions) {
          observed.push({ target, options });
        }
        unobserve() {}
        disconnect() {}
      },
    );
    vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockImplementation(function (this: HTMLElement) {
      return this.dataset.testid === 'scroller' ? 1000 : 0;
    });
    const { container, rerender } = render(<Page dock={143} />);
    expect(container.innerHTML).toContain('--data-table-max-height: 857px');

    // No observer fires: the new padding is measured in the commit that set it.
    rerender(<Page dock={207} />);
    expect(container.innerHTML).toContain('--data-table-max-height: 793px');

    // Watched once, on its border box: not observed again when the dock changes (a new observation made inside the
    // dock's delivery is one more at the same depth).
    const scroller = screen.getByTestId('scroller');
    expect(observed.filter(entry => entry.target === scroller).map(entry => entry.options)).toEqual([
      { box: 'border-box' },
    ]);
  });
});
