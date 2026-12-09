/**
 * The grid table's layout as the settings menu lists it, and the changes its rows make to the kept layout (show, hide,
 * move, reset). Pure: the menu (`data-table-grid-settings.tsx`) reads the table and writes the store, these say what to
 * write.
 */

import type { Column } from '@tanstack/react-table';
import { gridCanHide, gridHiddenIds, mergeColumnOrder } from './data-table-grid';
import { EMPTY_GRID_PREFS, type GridColumnPrefs } from './data-table-grid-prefs';

/** A column's name in the settings menu: its `meta.label`, else its header when that is plain text, else its id. */
function columnLabel<T>(column: Column<T, unknown>): string {
  const { header, meta } = column.columnDef;
  return meta?.label ?? (typeof header === 'string' && header !== '' ? header : column.id);
}

/** Where a dragged row lands among the other rows: after every row whose middle is above the pointer. */
export function dropIndex(middles: number[], pointerY: number): number {
  return middles.filter(middle => middle < pointerY).length;
}

/** `ids` with one id moved to `to`. */
export function moveId(ids: string[], id: string, to: number): string[] {
  const next = ids.filter(other => other !== id);
  next.splice(to, 0, id);
  return next;
}

/** The same ids in the same order. */
export const sameOrder = (a: string[], b: string[]) => a.length === b.length && a.every((id, index) => id === b[index]);

/** The settings menu's view of the table's columns: what it lists, in what order, and on which side of its separator. */
export interface GridSettingsLayout {
  /** Every listed column: the kept order merged with the design's. */
  ordered: string[];
  /** Each listed column's name in the menu, by id. */
  labels: Map<string, string>;
  /** The columns the table draws, in order: the ticked rows. */
  shown: string[];
  /** The columns it does not draw, in their places: the unticked rows under the separator. */
  hidden: string[];
  /** The kept layout is applied. It is not when it hides every column: every column is then on screen. */
  anyShown: boolean;
  /** Columns the table keeps (`enableHiding: false`): their rows do not hide them. */
  kept: Set<string>;
  /** Columns hidden by default (`meta.defaultHidden`). */
  hiddenByDefault: Set<string>;
}

/** The menu's view of `columns` (the table's data columns) under the kept layout `prefs`. */
export function gridSettingsLayout<T>(columns: Column<T, unknown>[], prefs: GridColumnPrefs): GridSettingsLayout {
  const ordered = mergeColumnOrder(
    columns.map(column => column.id),
    prefs.order,
  );
  // The same rule as the table's own layout (`gridHiddenIds`): the viewer's hidden columns and the ones hidden by
  // default, never a column the table keeps.
  const hiddenIds = gridHiddenIds(columns, prefs);
  const anyShown = ordered.some(id => !hiddenIds.has(id));
  return {
    ordered,
    labels: new Map(columns.map(column => [column.id, columnLabel(column)])),
    // The same rule as the table's own layout: a stored layout that hides everything is not applied.
    shown: anyShown ? ordered.filter(id => !hiddenIds.has(id)) : ordered,
    hidden: anyShown ? ordered.filter(id => hiddenIds.has(id)) : [],
    anyShown,
    kept: new Set(columns.filter(column => !gridCanHide(column)).map(column => column.id)),
    hiddenByDefault: new Set(
      columns.filter(column => column.columnDef.meta?.defaultHidden === true).map(column => column.id),
    ),
  };
}

/** A shown column's row hides it, except the last one shown (a table needs one) and a column the table keeps. */
export function canHideColumn(layout: GridSettingsLayout, id: string): boolean {
  return layout.shown.length > 1 && !layout.kept.has(id);
}

/** `prefs` with these columns as the ones the viewer showed out of the hidden-by-default ones; none drops the list. */
export function withShown(prefs: GridColumnPrefs, ids: string[]): GridColumnPrefs {
  const next = { ...prefs };
  delete next.shown;
  if (ids.length > 0) next.shown = ids;
  return next;
}

/** The kept layout once the viewer shows `id`, in the order the menu lists. */
export function showColumn(current: GridColumnPrefs, layout: GridSettingsLayout, id: string): GridColumnPrefs {
  const next = { ...current, order: layout.ordered, hidden: current.hidden.filter(other => other !== id) };
  // A column hidden by default stays shown once the viewer shows it: the layout remembers it was asked for.
  if (!layout.hiddenByDefault.has(id)) return next;
  return withShown(next, [...(current.shown ?? []).filter(other => other !== id), id]);
}

/** The kept layout once the viewer hides `id` (a column `canHideColumn` allows), in the order the menu lists. */
export function hideColumn(current: GridColumnPrefs, layout: GridSettingsLayout, id: string): GridColumnPrefs {
  return withShown(
    {
      ...current,
      order: layout.ordered,
      hidden: [...(layout.anyShown ? current.hidden : []).filter(other => other !== id), id],
    },
    // A layout that hid everything was not applied, so every column was on screen: the ones hidden by default stay on
    // screen too, now as shown by the viewer.
    layout.anyShown
      ? (current.shown ?? []).filter(other => other !== id)
      : layout.ordered.filter(other => other !== id && layout.hiddenByDefault.has(other)),
  );
}

/** The kept order with the shown columns in a new order, `nextShown`; a hidden column keeps its own place among them. */
export function reorderedColumns(layout: GridSettingsLayout, nextShown: string[]): string[] {
  const hiddenNow = new Set(layout.hidden);
  let next = 0;
  return layout.ordered.map(id => {
    if (hiddenNow.has(id)) return id;
    const moved = nextShown[next];
    next += 1;
    return moved;
  });
}

/**
 * The columns "Reset to default" takes off screen: shown now, hidden by the design. Their filters go with them, as a
 * hidden column's does. None when the design hides every column: that layout is not applied either, so nothing goes
 * off screen.
 */
export function columnsResetHides<T>(columns: Column<T, unknown>[], layout: GridSettingsLayout): string[] {
  const hiddenAfter = gridHiddenIds(columns, EMPTY_GRID_PREFS);
  return layout.ordered.some(id => !hiddenAfter.has(id)) ? layout.shown.filter(id => hiddenAfter.has(id)) : [];
}
