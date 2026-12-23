import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import {
  DataTable,
  DataTablePinning,
  TABLE_PIN_TOP_CLASS,
  TABLE_PIN_UNDER_TOOLBAR_CLASS,
  useDataTableFrame,
  type ColumnDef,
} from '../components/ui/data-table';
import { useDataTable } from '../components/ui/data-table/use-data-table';
import { ModalV2 } from '../components/ui/modal-v2';

/**
 * Pinned toolbars and column headers by default (CU-17tkuw6fh7c): a header pins where its table says so, else inside a
 * `DataTable.Frame` (flush under the frame's toolbar), else where the app turned the default on (`DataTablePinning`).
 * Without any of them nothing pins, so a consumer that mounts neither sees no change. jsdom has no layout: what is
 * locked here is the header's and the toolbar's classes, and the toolbar height the frame publishes.
 */

interface Item {
  id: string;
  name: string;
}

const ITEMS: Item[] = [
  { id: 'a', name: 'Alpha' },
  { id: 'b', name: 'Beta' },
];

const COLUMNS: ColumnDef<Item>[] = [{ id: 'name', accessorKey: 'name', header: 'Name', size: 280 }];

interface TableProps {
  layout?: 'grid' | 'cards';
  stickyHeader?: boolean;
  stickyHeaderOffset?: string;
  activeRowId?: string | null;
}

function Table({ layout = 'grid', stickyHeader, stickyHeaderOffset, activeRowId }: TableProps) {
  const table = useDataTable<Item>({ data: ITEMS, columns: COLUMNS, getRowId: item => item.id });
  return (
    <DataTable table={table} layout={layout}>
      <DataTable.Header stickyHeader={stickyHeader} stickyHeaderOffset={stickyHeaderOffset} />
      <DataTable.Body<Item> activeRowId={activeRowId} onRowClick={() => undefined} />
    </DataTable>
  );
}

/** A wrapper with nothing to say about pinning: it forwards `undefined`, as every wrapper must. */
function Wrapper({ layout, stickyHeader }: { layout: 'grid' | 'cards'; stickyHeader?: boolean }) {
  return <Table layout={layout} stickyHeader={stickyHeader} />;
}

/** The opening tag of the first element carrying `marker` (an attribute or a class), read off the markup. */
function openingTag(container: HTMLElement, marker: string): string {
  const escaped = marker.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`<[a-z]+[^>]*${escaped}[^>]*>`).exec(container.innerHTML)?.[0] ?? '';
}

/** The header's outer box's classes: the grid's `data-grid-header`, or the card header's desktop row. */
function header(container: HTMLElement, layout: 'grid' | 'cards'): string[] {
  const tag = openingTag(container, layout === 'grid' ? 'data-grid-header' : 'content-md:flex-col');
  if (!tag) throw new Error('no header');
  return (/ class="([^"]*)"/.exec(tag)?.[1] ?? '').split(/\s+/).filter(Boolean);
}

function pinned(classes: string[]): boolean {
  return classes.includes('sticky');
}

describe.each(['grid', 'cards'] as const)('%s header pinning', layout => {
  it('does not pin without a frame, a default or a prop (consumers that opt into nothing see no change)', () => {
    const { container } = render(<Table layout={layout} />);
    expect(pinned(header(container, layout))).toBe(false);
  });

  it('pins at the page chrome under DataTablePinning', () => {
    const { container } = render(
      <DataTablePinning>
        <Table layout={layout} />
      </DataTablePinning>,
    );
    const el = header(container, layout);
    expect(pinned(el)).toBe(true);
    expect(el).toContain(TABLE_PIN_TOP_CLASS);
  });

  it('pins flush under the toolbar inside a frame, even without the app default', () => {
    const { container } = render(
      <DataTable.Frame>
        <DataTable.Frame.Toolbar>
          <input aria-label="Search" />
        </DataTable.Frame.Toolbar>
        <Table layout={layout} />
      </DataTable.Frame>,
    );
    const el = header(container, layout);
    expect(pinned(el)).toBe(true);
    expect(el).toContain(TABLE_PIN_UNDER_TOOLBAR_CLASS);
  });

  it('lets the table turn the default off, and its own offset win', () => {
    const { container: off } = render(
      <DataTablePinning>
        <Table layout={layout} stickyHeader={false} />
      </DataTablePinning>,
    );
    expect(pinned(header(off, layout))).toBe(false);

    const { container: own } = render(
      <DataTable.Frame>
        <Table layout={layout} stickyHeaderOffset="top-[56px]" />
      </DataTable.Frame>,
    );
    const el = header(own, layout);
    expect(pinned(el)).toBe(true);
    expect(el).toContain('top-[56px]');
  });

  it('takes the default through a wrapper that forwards undefined', () => {
    const { container } = render(
      <DataTablePinning>
        <Wrapper layout={layout} />
      </DataTablePinning>,
    );
    expect(pinned(header(container, layout))).toBe(true);
  });

  it('marks the active row for the eye and for assistive tech, and no other', () => {
    const { container } = render(<Table layout={layout} activeRowId="b" />);
    const html = container.innerHTML;
    expect(html.split('aria-current="true"')).toHaveLength(2);
    expect(openingTag(container, 'aria-current="true"')).toContain('data-active');
    // The marked row is Beta's: it opens after Alpha's text and before Beta's.
    const at = html.indexOf('aria-current="true"');
    expect(at).toBeGreaterThan(html.indexOf('Alpha'));
    expect(at).toBeLessThan(html.indexOf('Beta'));
  });
});

describe('keyboard focus under the pinned strip', () => {
  const MARGIN = 'scroll-mt-[calc(var(--table-pin-top,0px)+var(--sticky-toolbar-h,0px)+3.25rem)]';

  it.each(['grid', 'cards'] as const)('%s rows stop below the strip where headers pin, and only there', layout => {
    const { container: plain } = render(<Table layout={layout} />);
    expect(plain.innerHTML).not.toContain(MARGIN);
    const { container: byDefault } = render(
      <DataTablePinning>
        <Table layout={layout} />
      </DataTablePinning>,
    );
    expect(byDefault.innerHTML).toContain(MARGIN);
    const { container: framed } = render(
      <DataTable.Frame>
        <Table layout={layout} />
      </DataTable.Frame>,
    );
    expect(framed.innerHTML).toContain(MARGIN);
  });
});

describe('window chrome with a scroll of its own', () => {
  it('drops the page chrome and the toolbar height around it, so a table in a modal pins to the modal', () => {
    const css = readFileSync(resolve(__dirname, '../styles/ods-content-area.css'), 'utf8');
    const layer = /\.ods-viewport-layer \{([^}]*)\}/.exec(css)?.[1] ?? '';
    expect(layer).toContain('--table-pin-top: 0px');
    expect(layer).toContain('--sticky-toolbar-h: 0px');
    // The modal carries that layer around its table.
    const { baseElement } = render(
      <DataTable.Frame>
        <ModalV2 isOpen onClose={() => undefined}>
          <Table />
        </ModalV2>
      </DataTable.Frame>,
    );
    expect(baseElement.innerHTML).toMatch(/ods-viewport-layer.*data-grid-header/s);
  });
});

describe('DataTable.Frame toolbar', () => {
  it('is a pinned, page-coloured strip under the page chrome', () => {
    const { container } = render(
      <DataTable.Frame>
        <DataTable.Frame.Toolbar>
          <input aria-label="Search" />
        </DataTable.Frame.Toolbar>
      </DataTable.Frame>,
    );
    const toolbar = openingTag(container, 'data-table-frame-toolbar');
    expect(toolbar).toContain('sticky');
    expect(toolbar).toContain('bg-ods-bg');
    expect(toolbar).toContain(TABLE_PIN_TOP_CLASS);
  });

  it('publishes the toolbar height for the header offset, and a custom toolbar registers through useDataTableFrame', () => {
    function CustomToolbar() {
      const frame = useDataTableFrame();
      return (
        <div ref={frame?.toolbarRef} className="sticky top-0">
          custom
        </div>
      );
    }
    const { container } = render(
      <DataTable.Frame>
        <CustomToolbar />
      </DataTable.Frame>,
    );
    // jsdom measures every element as 0px tall: the variable is there, with the measured height.
    expect(openingTag(container, 'data-table-frame')).toMatch(/--sticky-toolbar-h:\s*0px/);
    expect(screen.getByText('custom')).toBeInTheDocument();
  });

  it('has no frame outside one', () => {
    function Probe() {
      return <span>{useDataTableFrame() ? 'framed' : 'no frame'}</span>;
    }
    render(<Probe />);
    expect(screen.getByText('no frame')).toBeInTheDocument();
  });
});
