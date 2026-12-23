import { createRow, getCoreRowModel, type Row, type RowModel, type Table } from '@tanstack/react-table';

/**
 * TanStack's core row model, except that a row whose item did not change stays the same `Row` object when `data` does.
 *
 * TanStack makes every `Row` again for a new `data` array. The table's rows are memoised on that object, so one more
 * page of an infinite list drew every row already read again. Here only the new rows are made and drawn. It takes
 * hosts that keep an unchanged item's identity between two `data` arrays; items mapped anew each time are new rows, as
 * before.
 *
 * A kept row must be in every way the one TanStack would make: the same item, id and index, under the same columns
 * (a row caches the values it read through them). A tree (`getSubRows`) and grouping write to their rows, so their
 * tables take TanStack's own model.
 */
export function getStableCoreRowModel<T>(): (table: Table<T>) => () => RowModel<T> {
  const coreFactory = getCoreRowModel<T>();
  return table => {
    const readCore = coreFactory(table);
    let last: { data: T[]; columns: unknown; model: RowModel<T> } | null = null;

    return () => {
      const { data, columns, getRowId, getSubRows, getGroupedRowModel } = table.options;
      if (getSubRows || getGroupedRowModel) {
        last = null;
        return readCore();
      }
      if (last?.data === data) return last.model;

      const kept = last?.columns === columns ? last.model.rows : [];
      const rowsById: Record<string, Row<T>> = {};
      const rows = data.map((item, index) => {
        const id = getRowId ? getRowId(item, index) : String(index);
        const previous = kept[index];
        const row = previous?.original === item && previous.id === id ? previous : createRow(table, id, item, index, 0);
        rowsById[id] = row;
        return row;
      });
      last = { data, columns, model: { rows, flatRows: [...rows], rowsById } };
      // What TanStack's model does on every rebuild: new data may send a client-paged table back to its first page.
      table._autoResetPageIndex();
      return last.model;
    };
  };
}
