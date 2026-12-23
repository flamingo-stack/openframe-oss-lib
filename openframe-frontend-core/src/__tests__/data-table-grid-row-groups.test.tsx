import { render } from '@testing-library/react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { DataTable, type ColumnDef } from '../components/ui/data-table';
import { useDataTable } from '../components/ui/data-table/use-data-table';

/**
 * A long grid table draws its rows past the first 100 in groups the browser can skip off screen: without them WebKit
 * spends most of a second on every scrolled frame of 3,000 rows. jsdom has no layout: what is locked here is which rows
 * are grouped, that none is lost or moved, and that the group carries what the skipping needs.
 */

interface Item {
  id: string;
  name: string;
}

const COLUMNS: ColumnDef<Item>[] = [{ id: 'name', accessorKey: 'name', header: 'Name', size: 280 }];

function Table({ count, loadingMore }: { count: number; loadingMore: boolean }) {
  const data = Array.from({ length: count }, (_, index) => ({ id: `r${index}`, name: `Row ${index}.` }));
  const table = useDataTable<Item>({ data, columns: COLUMNS, getRowId: item => item.id });
  return (
    <DataTable table={table} layout="grid">
      <DataTable.Header />
      <DataTable.Body<Item> />
      {loadingMore && (
        <DataTable.InfiniteFooter hasNextPage isFetchingNextPage onLoadMore={() => undefined} skeletonRows={3} />
      )}
    </DataTable>
  );
}

const markup = (count: number) => renderToStaticMarkup(<Table count={count} loadingMore={false} />);

/** The groups' opening tags, in order. */
const groups = (html: string) => html.match(/<div data-grid-row-group[^>]*>/g) ?? [];

/** The rows' names in document order (each cell also carries its text as a title). */
const names = (html: string) => (html.match(/>Row \d+\.</g) ?? []).map(name => name.slice(1, -1));

describe('the groups of a long grid table', () => {
  it('draws up to 100 rows with no group', () => {
    expect(groups(markup(100))).toHaveLength(0);
    expect(names(markup(100))).toHaveLength(100);
  });

  it('groups the rows past 100 by 50, every row once and in order', () => {
    const html = markup(230);
    expect(groups(html)).toHaveLength(3);
    expect(names(html)).toEqual(Array.from({ length: 230 }, (_, index) => `Row ${index}.`));
    expect(names(html.slice(0, html.indexOf('data-grid-row-group')))).toHaveLength(100);
  });

  it('lets the browser skip a group, at the height of the rows it holds', () => {
    const [first, , last] = groups(markup(230));
    expect(first).toContain('[content-visibility:auto]');
    expect(first).toContain('contain-intrinsic-height:auto 2400px');
    expect(last).toContain('contain-intrinsic-height:auto 1440px');
  });

  it('drops the last row’s line only where the last group ends the table', () => {
    const LAST_LINE = 'last-child';
    expect(groups(markup(230)).map(tag => tag.includes(LAST_LINE))).toEqual([false, false, true]);
    // More rows are loading under it: the loading rows end the table.
    const { container } = render(<Table count={230} loadingMore />);
    expect(groups(container.innerHTML).map(tag => tag.includes(LAST_LINE))).toEqual([false, false, false]);
  });

  it('lets the browser skip the loading rows of the next page too, once the rows are grouped', () => {
    const loading = (count: number) =>
      /<div data-grid-loading-group[^>]*>/.exec(render(<Table count={count} loadingMore />).container.innerHTML)?.[0] ??
      '';
    expect(loading(230)).toContain('[content-visibility:auto]');
    expect(loading(230)).toContain('contain-intrinsic-height: auto 144px');
    // A short list is drawn as it is.
    expect(loading(20)).not.toBe('');
    expect(loading(20)).not.toContain('[content-visibility:auto]');
  });
});
