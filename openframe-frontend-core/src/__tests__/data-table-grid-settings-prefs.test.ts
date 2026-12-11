import type { Column, ColumnDef } from '@tanstack/react-table';
import { describe, expect, it } from 'vitest';
import { EMPTY_GRID_PREFS, type GridColumnPrefs } from '../components/ui/data-table/data-table-grid-prefs';
import {
  canHideColumn,
  columnsResetHides,
  gridSettingsLayout,
  hideColumn,
  reorderedColumns,
  showColumn,
  withShown,
} from '../components/ui/data-table/data-table-grid-settings-prefs';

/**
 * The settings menu's layout rules, without a table: what it lists where, and the kept layout each of its rows writes
 * (show, hide, move, reset). The menu itself, on a rendered table, is covered in `data-table-grid-settings.test.tsx`.
 */

/** A data column as the menu reads it: its id, header and the `columnDef` fields the layout rules look at. */
function column(id: string, def: Partial<ColumnDef<unknown>> = {}): Column<unknown, unknown> {
  return { id, columnDef: { header: id, ...def } } as unknown as Column<unknown, unknown>;
}

const prefs = (layout: Partial<GridColumnPrefs>): GridColumnPrefs => ({ order: [], hidden: [], sizing: {}, ...layout });

const NAME = column('name', { meta: { label: 'Name' } });
const OWNER = column('owner');
const CITY = column('city');
/** A column hidden by default. */
const NOTES = column('notes', { meta: { defaultHidden: true } });
/** A column the table keeps (`enableHiding: false`). */
const TIME = column('time', { enableHiding: false });

describe('gridSettingsLayout', () => {
  it('lists the columns in the kept order, the hidden ones apart, each by its name', () => {
    const layout = gridSettingsLayout(
      [NAME, OWNER, CITY, NOTES],
      prefs({ order: ['city', 'name'], hidden: ['owner'] }),
    );
    // A column the kept order does not name goes after the nearest one before it by design (`mergeColumnOrder`).
    expect(layout.ordered).toEqual(['city', 'notes', 'name', 'owner']);
    expect(layout.shown).toEqual(['city', 'name']);
    expect(layout.hidden).toEqual(['notes', 'owner']);
    expect(layout.anyShown).toBe(true);
    expect(layout.labels.get('name')).toBe('Name');
    expect(layout.labels.get('city')).toBe('city');
  });

  it('shows a column hidden by default once the viewer showed it', () => {
    const layout = gridSettingsLayout([NAME, NOTES], prefs({ shown: ['notes'] }));
    expect(layout.shown).toEqual(['name', 'notes']);
    expect(layout.hidden).toEqual([]);
  });

  it('keeps a column the table keeps on screen, whatever the layout says', () => {
    const layout = gridSettingsLayout([TIME, NAME], prefs({ hidden: ['time'] }));
    expect(layout.shown).toEqual(['time', 'name']);
    expect(layout.kept).toEqual(new Set(['time']));
  });

  it('lists every column as shown when the kept layout would hide them all', () => {
    const layout = gridSettingsLayout([NAME, OWNER], prefs({ hidden: ['name', 'owner'] }));
    expect(layout.anyShown).toBe(false);
    expect(layout.shown).toEqual(['name', 'owner']);
    expect(layout.hidden).toEqual([]);
  });
});

describe('canHideColumn', () => {
  it('lets a row hide its column, except the last one shown and one the table keeps', () => {
    const layout = gridSettingsLayout([TIME, NAME, OWNER], EMPTY_GRID_PREFS);
    expect(canHideColumn(layout, 'name')).toBe(true);
    expect(canHideColumn(layout, 'time')).toBe(false);
    expect(canHideColumn(gridSettingsLayout([NAME, OWNER], prefs({ hidden: ['owner'] })), 'name')).toBe(false);
  });
});

describe('withShown', () => {
  it('sets the shown columns, and drops the list when there are none', () => {
    expect(withShown(prefs({}), ['notes']).shown).toEqual(['notes']);
    expect(withShown(prefs({ shown: ['notes'] }), [])).not.toHaveProperty('shown');
  });
});

describe('showColumn', () => {
  it('takes the column off the hidden list, in the order the menu lists', () => {
    const current = prefs({ order: ['city'], hidden: ['owner', 'city'] });
    const layout = gridSettingsLayout([NAME, OWNER, CITY], current);
    expect(showColumn(current, layout, 'owner')).toEqual(prefs({ order: ['name', 'owner', 'city'], hidden: ['city'] }));
  });

  it('remembers a column hidden by default that the viewer showed, once', () => {
    const current = prefs({ shown: ['notes'] });
    const other = column('extra', { meta: { defaultHidden: true } });
    const layout = gridSettingsLayout([NAME, NOTES, other], current);
    expect(showColumn(current, layout, 'extra').shown).toEqual(['notes', 'extra']);
    expect(showColumn(current, layout, 'notes').shown).toEqual(['notes']);
  });
});

describe('hideColumn', () => {
  it('puts the column on the hidden list and forgets it was shown', () => {
    const current = prefs({ hidden: ['city'], shown: ['notes'] });
    const layout = gridSettingsLayout([NAME, CITY, NOTES], current);
    const next = hideColumn(current, layout, 'notes');
    expect(next.hidden).toEqual(['city', 'notes']);
    expect(next).not.toHaveProperty('shown');
    expect(next.order).toEqual(['name', 'city', 'notes']);
  });

  it('under a layout that hid everything, starts afresh and keeps the columns hidden by default on screen', () => {
    const current = prefs({ hidden: ['name', 'owner'] });
    const layout = gridSettingsLayout([NAME, OWNER, NOTES], current);
    // Every column is on screen, `notes` too, though it is hidden by default.
    expect(layout.anyShown).toBe(false);
    const next = hideColumn(current, layout, 'owner');
    expect(next.hidden).toEqual(['owner']);
    expect(next.shown).toEqual(['notes']);
  });
});

describe('reorderedColumns', () => {
  it('puts the shown columns in their new order, and leaves a hidden column in its place', () => {
    const layout = gridSettingsLayout([NAME, OWNER, CITY], prefs({ hidden: ['owner'] }));
    expect(reorderedColumns(layout, ['city', 'name'])).toEqual(['city', 'owner', 'name']);
  });
});

describe('columnsResetHides', () => {
  it('names the shown columns the design hides', () => {
    const columns = [NAME, OWNER, NOTES];
    expect(columnsResetHides(columns, gridSettingsLayout(columns, prefs({ shown: ['notes'] })))).toEqual(['notes']);
    expect(columnsResetHides(columns, gridSettingsLayout(columns, prefs({ hidden: ['owner'] })))).toEqual([]);
  });

  it('names none when the design hides every column, as that layout is not applied', () => {
    const columns = [NOTES, column('extra', { meta: { defaultHidden: true } })];
    expect(columnsResetHides(columns, gridSettingsLayout(columns, prefs({ shown: ['notes'] })))).toEqual([]);
  });
});
