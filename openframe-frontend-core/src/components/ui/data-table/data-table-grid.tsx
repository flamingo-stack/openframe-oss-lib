'use client';

import type { Column } from '@tanstack/react-table';
import {
  createContext,
  useCallback,
  useContext,
  useSyncExternalStore,
  type CSSProperties,
  type FocusEvent,
  type UIEvent,
  type WheelEvent,
} from 'react';
import { cn } from '../../../utils/cn';
import { GRID_ACTION_COLUMN_SIZE, GRID_MIN_WIDTH } from './data-table-grid-columns';
import { ACTIVE_ROW_CELL_FILL_CLASS } from './data-table-row-classes';
import { alignJustify } from './utils';

/**
 * The table's two layouts. `cards` (default): every row is its own card. `grid`: one bordered block of 48px rows with
 * column dividers, pinned columns and horizontal scroll, at every width (a grid table has no card form).
 */
export type DataTableLayout = 'cards' | 'grid';

export const DataTableLayoutContext = createContext<DataTableLayout>('cards');

export function useDataTableLayout(): DataTableLayout {
  return useContext(DataTableLayoutContext);
}

/* ───────────────────────────── column geometry ───────────────────────────── */

export type GridColumnKind = 'select' | 'data' | 'action' | 'filler';

export interface GridColumn {
  id: string;
  /** The column's place in the grid's own order: what its CSS variables are named after (`--dtc<index>-w`). */
  index: number;
  kind: GridColumnKind;
  /** Width in px (a filler has none: it takes the whole free width). */
  size: number;
  pin?: 'left' | 'right';
  /** A pinned column's distance from its edge of the scroll viewport, in px. */
  offset: number;
  /** The first column of the pinned-right block: it carries the block's inner divider. */
  startsRightBlock: boolean;
  /** An action column with another action column after it: it carries the divider between the two. */
  dividedRight: boolean;
  /**
   * The last data column: it takes the free width when the columns are narrower than the table, so the table has no
   * empty column before its actions. Its `size` is then its least width.
   */
  grow: boolean;
  /** The table's last column when it has settings: its header cell holds the gear that opens the settings menu. */
  settings: boolean;
  align?: 'left' | 'center' | 'right';
  /** Its cells have a second line (`meta.gridSecondLine`): its loading bars are two. */
  secondLine?: boolean;
}

export interface GridLayout {
  columns: GridColumn[];
  /**
   * Summed width of the columns pinned to each side, in px: where the horizontal gradients start. The left block is
   * pinned on a desktop with room for it only (see `GRID_LEFT_PIN_CLASS`).
   */
  pinnedLeft: number;
  pinnedRight: number;
}

/**
 * Every row's height in px, header and body, one line or two: a two-line cell (`text-h4` over `text-h6`, 44px) fits
 * inside it, and so does every tag and control sized for the grid.
 */
export const GRID_ROW_HEIGHT = 48;

/**
 * The filler is not a table column: it is the free width of a table that has no data column to give it to (selection
 * and actions only). With data columns the last of them takes the free width (`GridColumn.grow`).
 */
export const GRID_FILLER_ID = '__grid-filler';

/** The settings column of a table that has settings and no action column: its header cell holds the gear. */
export const GRID_SETTINGS_ID = '__grid-settings';

export interface GridLayoutOptions {
  /** Widths the viewer set, in px, by column id. A column without one keeps its designed size. */
  sizing?: Record<string, number>;
  /** Data column ids in the viewer's order (see `mergeColumnOrder`). */
  order?: string[];
  /** Data column ids the viewer hid. */
  hidden?: string[];
  /** Data column ids hidden by default (`meta.defaultHidden`) that the viewer showed. */
  shown?: string[];
  /** The table has settings: its last column's header is the gear. */
  settings?: boolean;
}

/** The share of the table's width a pinned first data column takes at most when the viewer resizes it. */
export const GRID_PINNED_MAX_SHARE = 0.4;

/**
 * Whether the viewer can hide a data column (the settings menu, a stored layout): not when the column says
 * `enableHiding: false`. Only the column's own flag counts, so the menu and the layout always agree.
 */
export function gridCanHide<T>(column: Column<T, unknown>): boolean {
  return column.columnDef.enableHiding !== false;
}

/**
 * The data columns a grid table hides: the ones the viewer hid, and the ones hidden by default (`meta.defaultHidden`)
 * the viewer has not shown. A column that cannot be hidden (`gridCanHide`) is never among them, whatever the layout
 * says. The table's layout and the settings menu both read it, so they always agree.
 */
export function gridHiddenIds<T>(
  columns: Column<T, unknown>[],
  { hidden, shown }: Pick<GridLayoutOptions, 'hidden' | 'shown'>,
): Set<string> {
  const hiddenByViewer = new Set(hidden);
  const shownByViewer = new Set(shown);
  const ids = new Set<string>();
  for (const column of columns) {
    if (!gridCanHide(column)) continue;
    const byDefault = column.columnDef.meta?.defaultHidden === true && !shownByViewer.has(column.id);
    if (hiddenByViewer.has(column.id) || byDefault) ids.add(column.id);
  }
  return ids;
}

/** A column's least width in the grid: its own `minSize`, never below a text column's. */
export function gridMinWidth<T>(column: Column<T, unknown>): number {
  return Math.max(column.columnDef.minSize ?? 0, GRID_MIN_WIDTH.text);
}

/**
 * The designed order with the viewer's order laid over it. Columns the viewer ordered come in that order; a column
 * the viewer's list does not name (it was added to the table later) goes after the column it follows by design, so
 * a new column appears where it was designed and not at the end. Ids the table does not have are dropped.
 */
export function mergeColumnOrder(designed: string[], saved: string[] | undefined): string[] {
  if (!saved?.length) return designed;
  const known = new Set(designed);
  const result = saved.filter((id, index) => known.has(id) && saved.indexOf(id) === index);
  const placed = new Set(result);
  for (const [index, id] of designed.entries()) {
    if (placed.has(id)) continue;
    // After the nearest column before it by design that is already placed; first when there is none.
    let at = 0;
    for (let before = index - 1; before >= 0; before -= 1) {
      const found = result.indexOf(designed[before]);
      if (found !== -1) {
        at = found + 1;
        break;
      }
    }
    result.splice(at, 0, id);
    placed.add(id);
  }
  return result;
}

/**
 * The grid's column order and pinning, THE table's rule rather than each screen's choice: selection columns first and
 * pinned left with the first data column, action columns last and pinned right. The last data column takes the free
 * width. The viewer's layout (`order`, `hidden`, `sizing`) applies to the data columns only.
 */
export function buildGridLayout<T>(
  visibleColumns: Column<T, unknown>[],
  { sizing, order, hidden, shown, settings = false }: GridLayoutOptions = {},
): GridLayout {
  const select: GridColumn[] = [];
  const designed: GridColumn[] = [];
  const action: GridColumn[] = [];
  for (const column of visibleColumns) {
    const meta = column.columnDef.meta;
    const kind: GridColumnKind = meta?.gridKind ?? 'data';
    const entry: GridColumn = {
      id: column.id,
      index: 0,
      kind,
      // A resized column's width is read from the viewer's layout when the caller hands it in: that is the value
      // that changes, where the column object itself never does.
      size: (kind === 'data' ? sizing?.[column.id] : undefined) ?? column.getSize(),
      offset: 0,
      startsRightBlock: false,
      dividedRight: false,
      grow: false,
      settings: false,
      align: meta?.align,
      secondLine: meta?.gridSecondLine,
    };
    (kind === 'select' ? select : kind === 'action' ? action : designed).push(entry);
  }
  const byId = new Map(designed.map(column => [column.id, column]));
  const ordered = mergeColumnOrder(
    designed.map(column => column.id),
    order,
  ).map(id => byId.get(id) as GridColumn);
  // The viewer's hidden columns and the ones hidden by default; a column the table says can never be hidden stays,
  // whatever an older stored layout says.
  const hiddenIds = gridHiddenIds(visibleColumns, { hidden, shown });
  const drawn = ordered.filter(column => !hiddenIds.has(column.id));
  // A stored layout that hides every column the table now has would leave a table of nothing: it is not applied.
  const data = drawn.length > 0 ? drawn : ordered;

  if (settings) {
    if (action.length === 0) {
      action.push({
        id: GRID_SETTINGS_ID,
        index: 0,
        kind: 'action',
        size: GRID_ACTION_COLUMN_SIZE,
        offset: 0,
        startsRightBlock: false,
        dividedRight: false,
        grow: false,
        settings: false,
      });
    }
    action[action.length - 1].settings = true;
  }

  let pinnedLeft = 0;
  for (const column of [...select, ...data.slice(0, 1)]) {
    column.pin = 'left';
    column.offset = pinnedLeft;
    pinnedLeft += column.size;
  }
  let pinnedRight = 0;
  for (const column of [...action].reverse()) {
    column.pin = 'right';
    column.offset = pinnedRight;
    pinnedRight += column.size;
  }
  const firstAction = action[0];
  if (firstAction) firstAction.startsRightBlock = true;
  // Each action is a column of its own (the design's `column / more`, `column / open`): a divider between every two.
  for (const column of action.slice(0, -1)) column.dividedRight = true;

  const filler: GridColumn = {
    id: GRID_FILLER_ID,
    index: 0,
    kind: 'filler',
    size: 0,
    offset: 0,
    startsRightBlock: false,
    dividedRight: false,
    grow: false,
    settings: false,
  };
  const lastData = data[data.length - 1];
  if (lastData) lastData.grow = true;
  const columns = lastData ? [...select, ...data, ...action] : [...select, filler, ...action];
  for (const [index, column] of columns.entries()) column.index = index;
  return { columns, pinnedLeft, pinnedRight };
}

/**
 * The left block (the checkbox column and the first data column) is pinned on a desktop with room for it: the WINDOW
 * is at its `lg` step (1280px) AND the content area is at its `md` step (720px). Two conditions, because they say
 * different things:
 * - the window says which device it is. A tablet and a phone never pin the block, whatever the content's width, so
 *   the content area's `lg` cannot be the rule: in a three-column shell a desktop's page column is a tablet's width
 *   (about 900px in a 1440px window), and the column stays pinned there.
 * - the content area says whether there is room. Under 720px of content a desktop page lays out as a phone's (the
 *   mobile type scale, the compact page actions), and a pinned column would leave the others almost no width.
 * Outside a content area `content-md` falls back to the window's `md`, which `lg` already implies.
 */
const GRID_LEFT_PIN_CLASS = 'lg:content-md:sticky lg:content-md:z-[1]';

/**
 * The action columns are pinned right at every width, but not in a product screen (`ProductScreenFrame`): it is a scaled
 * picture that never scrolls, and WebKit places a `right` pin inside a scaled box at the scaled width, so in Safari the
 * column stood over the one before it.
 */
const GRID_RIGHT_PIN_CLASS = 'sticky z-[1] [.product-screen-frame_&]:static';

/**
 * On the grid's root: the left gradient starts at the pinned-left block's edge where that block is pinned (the rule
 * of `GRID_LEFT_PIN_CLASS`), and at the viewport's own edge where it is not. `--dt-edge-shade` is the horizontal edge
 * shade's width, stated once: `GridGradient` is that wide and `GRID_SCROLLER_CLASS` keeps focus clear of it.
 */
export const GRID_ROOT_CLASS =
  '[--dt-pin-l:0px] lg:content-md:[--dt-pin-l:var(--dt-pin-l-wide)] [--dt-edge-shade:2.5rem]';

/**
 * On every horizontal scroller of the grid (the header's and the body's viewports in page mode, the one viewport in
 * fixed mode): focus never stops under a pinned column (WCAG 2.2, 2.4.11). The browser scrolls a focused control
 * clear of the scroll padding, which is each pinned block's width (`--dt-pin-l`, `--dt-pin-r`) plus the edge shade
 * beside it (`--dt-edge-shade`), all set on the root, so the control's focus ring is not shaded either.
 */
export const GRID_SCROLLER_CLASS =
  'scroll-pl-[calc(var(--dt-pin-l)+var(--dt-edge-shade))] scroll-pr-[calc(var(--dt-pin-r)+var(--dt-edge-shade))]';

/**
 * `onFocus` of every grid scroller, with `GRID_SCROLLER_CLASS`: a control the keyboard focuses is brought fully into
 * view, clear of the pins. The browser's own focus scroll already does so in WebKit, but Chromium leaves a control
 * alone while any part of it shows, so a wide one (a filter trigger) can stay half under the gear. `nearest` does
 * nothing for a control already in view. A mouse's focus (not `:focus-visible`) never moves the table under the pointer.
 */
export function scrollFocusedIntoView(event: FocusEvent<HTMLElement>) {
  const target = event.target;
  if (target === event.currentTarget || !target.matches(':focus-visible')) return;
  // Optional: an environment without layout (jsdom, in the hosts' tests too) has no `scrollIntoView`.
  target.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
}

/** One grid row, header or body: as wide as its columns, never narrower than the viewport. */
export const GRID_ROW_CLASS = 'flex w-max min-w-full';

/**
 * The scroll viewport's own width (its `clientWidth`) in px, written on the viewport element by its controller: the
 * one length a sub-row needs that CSS cannot name, because a `%` inside the rows is a share of the COLUMNS' width.
 * Unset until the viewport is measured (a server render).
 */
export const GRID_VIEWPORT_WIDTH_VAR = '--dt-viewport-w';

/**
 * A row's sub-row (`renderSubRow`): as wide as the VISIBLE table, whatever its own content and the columns add up to.
 * - `w-0` with a `min-width` in `%`: it adds nothing to the row's `w-max` width (a `%` min-width counts as 0 there),
 *   so a long line in it wraps and never widens the table.
 * - the `min-width` is the viewport's width (`GRID_VIEWPORT_WIDTH_VAR`), and never more than the row (`100%`): where
 *   the columns are wider than the viewport the sub-row is still one viewport wide, and `sticky left-0` keeps it in
 *   view while the cells scroll. Before the viewport is measured it is as wide as the row.
 * - `z-[3]`: over the horizontal gradients. They shade columns that scroll, and the sub-row does not.
 * - `overflow-x-clip` and `break-words`: a word longer than the viewport breaks, and content the host forbids to
 *   wrap is cut at the viewport's edge (the scroller would cut it there anyway) instead of widening the table.
 *
 * The table's own layers, bottom to top: pinned cells 1, horizontal gradients 2, sub-rows 3, vertical gradients 4,
 * the fixed-height header 5.
 */
export const GRID_SUB_ROW_CLASS =
  'sticky left-0 z-[3] w-0 min-w-[min(100%,var(--dt-viewport-w,100%))] overflow-x-clip break-words';

/**
 * A grid cell's box: 48px (`GRID_ROW_HEIGHT`), its dividers, its fill, and its pin. The content goes inside.
 */
export function gridCellClass(column: GridColumn, section: 'header' | 'body'): string {
  return cn(
    // `isolate`: a cell is its own stacking context, so nothing drawn inside it (an input at `z-10`, a badge, a
    // control's icon) can climb over the table's own layers listed above: a cell that scrolls stays under the pinned
    // cells, the gradients, the sub-rows and the header. The People Hub roster's picker (`relative z-10`) painted over
    // the pinned Employee column. Menus and popovers are portalled, so this holds nothing a cell means to escape.
    'isolate flex h-12 items-center border-b border-ods-border',
    section === 'header'
      ? 'bg-ods-bg transition-colors duration-200'
      : cn('bg-ods-card transition-colors group-hover/gridrow:bg-ods-bg-hover', ACTIVE_ROW_CELL_FILL_CLASS),
    // `grow`: at least its own width (the basis is the cell's `width`), and the free width on top of it.
    column.kind === 'filler' ? 'min-w-0 flex-1' : column.grow ? 'flex-auto shrink-0' : 'flex-none',
    column.kind === 'data' &&
      cn(
        'min-w-0 gap-[var(--spacing-system-xsf)] overflow-hidden border-r px-[var(--spacing-system-sf)]',
        alignJustify(column.align),
      ),
    column.kind === 'select' && 'justify-center border-r',
    column.kind === 'action' && 'justify-center',
    column.pin === 'right' && GRID_RIGHT_PIN_CLASS,
    column.pin === 'left' && GRID_LEFT_PIN_CLASS,
    // The pinned-right block's inner divider. It overlaps the column before it by its own 1px, so where that column
    // ends in a divider of its own the two read as one line.
    column.startsRightBlock && '-ml-px border-l',
    column.dividedRight && 'border-r',
  );
}

/**
 * A grid cell's width and pin, read from the table's CSS variables rather than written as numbers: a column that is
 * being resized changes one variable on the table's root, and no row is rendered again for it.
 */
export function gridCellStyle(column: GridColumn): CSSProperties | undefined {
  if (column.kind === 'filler') return undefined;
  const name = `--dtc${column.index}`;
  return {
    width: `var(${name}-w)`,
    ...(column.pin === 'left' ? { left: `var(${name}-o)` } : {}),
    ...(column.pin === 'right' ? { right: `var(${name}-o)` } : {}),
    // The resize guide: a 2px accent line down the column's edge while it is being dragged (`-g` is 1 then).
    ...(column.kind === 'data'
      ? { boxShadow: `inset calc(var(${name}-g, 0) * -2px) 0 0 var(--color-accent-primary)` }
      : {}),
  };
}

/** Where the horizontal gradients start: the pinned blocks' widths, as the table's variables. */
export const GRID_PIN_LEFT_VAR = 'var(--dt-pin-l)';
export const GRID_PIN_RIGHT_VAR = 'var(--dt-pin-r)';

/**
 * The table's geometry as CSS variables, set on the grid's root: each column's width, each pinned column's offset,
 * the pinned blocks' widths, and which column is being resized.
 */
export function gridGeometryVars(layout: GridLayout, resizingColumnId: string | null): CSSProperties {
  const vars: Record<string, string> = {
    // Read through `--dt-pin-l`, which the root's class sets to this where the left block is pinned and to 0 where it
    // is not (`GRID_ROOT_CLASS`).
    '--dt-pin-l-wide': `${layout.pinnedLeft}px`,
    '--dt-pin-r': `${layout.pinnedRight}px`,
  };
  for (const column of layout.columns) {
    if (column.kind === 'filler') continue;
    const name = `--dtc${column.index}`;
    vars[`${name}-w`] = `${column.size}px`;
    if (column.pin) vars[`${name}-o`] = `${column.offset}px`;
    if (column.id === resizingColumnId) vars[`${name}-g`] = '1';
  }
  return vars;
}

/* ───────────────────────────── scroll ───────────────────────────── */

/** Which edges of the scroll viewport have more content behind them, as bits (a stable snapshot for the store). */
const EDGE = { left: 1, right: 2, top: 4, bottom: 8 } as const;
export type GridEdge = keyof typeof EDGE;

function readEdges(element: HTMLElement, vertical: boolean): number {
  let edges = 0;
  if (element.scrollLeft > 0) edges |= EDGE.left;
  if (element.scrollWidth - element.scrollLeft - element.clientWidth > 1) edges |= EDGE.right;
  if (vertical) {
    if (element.scrollTop > 0) edges |= EDGE.top;
    if (element.scrollHeight - element.scrollTop - element.clientHeight > 1) edges |= EDGE.bottom;
  }
  return edges;
}

interface EdgeStore {
  subscribe: (listener: () => void) => () => void;
  get: () => number;
  set: (edges: number) => void;
}

function createEdgeStore(): EdgeStore {
  const listeners = new Set<() => void>();
  let edges = 0;
  return {
    subscribe: listener => {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    get: () => edges,
    set: next => {
      if (next === edges) return;
      edges = next;
      for (const listener of listeners) listener();
    },
  };
}

const getNoEdges = () => 0;

/**
 * One table's scroll state: which elements scroll, and which edges have more content. A plain object made once per
 * table (not React state or refs): its elements are written by ref callbacks and read inside scroll events only, and
 * the one thing a render reads, the edges, is a store with its own subscription.
 */
/** A value with subscribers: what a render reads through `useSyncExternalStore`. */
export interface ValueStore<T> {
  subscribe: (listener: () => void) => () => void;
  get: () => T;
  set: (value: T) => void;
}

function createValueStore<T>(initial: T): ValueStore<T> {
  const listeners = new Set<() => void>();
  let value = initial;
  return {
    subscribe: listener => {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    get: () => value,
    set: next => {
      if (Object.is(next, value)) return;
      value = next;
      for (const listener of listeners) listener();
    },
  };
}

export interface GridScrollController {
  edges: EdgeStore;
  /** The id of the column being resized, or `null`: the root draws its guide, its header its accent handle. */
  resizing: ValueStore<string | null>;
  /**
   * A grid header is drawn (hosts leave it out of an empty table). An empty body is as wide as the columns only under
   * one: without a header nothing lies past the edge to scroll to, and the box would scroll and shade for nothing.
   */
  header: ValueStore<boolean>;
  /** Page mode: the header's own viewport, kept at the body's `scrollLeft`. */
  setHeaderViewport: (element: HTMLDivElement | null) => void;
  /** The element that scrolls horizontally: the body (page mode) or the table's one viewport (fixed mode). */
  setViewport: (element: HTMLDivElement | null) => void;
  onViewportScroll: (event: UIEvent<HTMLDivElement>) => void;
  /** Page mode: a horizontal wheel over the header (its viewport does not scroll itself) moves the body. */
  onHeaderWheel: (event: WheelEvent<HTMLDivElement>) => void;
  /**
   * Page mode: the header's viewport is `overflow: hidden`, but it still scrolls when a control inside it is focused
   * or scrolled into view (Tab to a filter that is off-screen). The body follows, so the two never part.
   */
  onHeaderScroll: (event: UIEvent<HTMLDivElement>) => void;
}

/**
 * Header and body are two viewports in page mode, because a header that is `sticky` to the page cannot live inside the
 * body's horizontal scroll container (an `overflow-x` box is a scroll container on both axes): the body's position is
 * written to the header inside the scroll event, before the frame is painted.
 *
 * `vertical`: the viewport also scrolls vertically (fixed-height mode), so the top and bottom edges are tracked too.
 */
export function createGridScrollController(vertical: boolean): GridScrollController {
  const edges = createEdgeStore();
  let header: HTMLDivElement | null = null;
  let viewport: HTMLDivElement | null = null;
  let observer: ResizeObserver | null = null;
  /** The width last written to the viewport, so a measure that changes nothing writes nothing. */
  let viewportWidth = 0;

  const measure = () => {
    if (!viewport) return;
    edges.set(readEdges(viewport, vertical));
    // What the sub-rows are as wide as (`GRID_SUB_ROW_CLASS`). `clientWidth`, so a vertical scrollbar is left out.
    const width = viewport.clientWidth;
    if (width === viewportWidth) return;
    viewportWidth = width;
    if (width > 0) viewport.style.setProperty(GRID_VIEWPORT_WIDTH_VAR, `${width}px`);
    else viewport.style.removeProperty(GRID_VIEWPORT_WIDTH_VAR);
  };

  return {
    edges,
    resizing: createValueStore<string | null>(null),
    header: createValueStore(false),
    setHeaderViewport: element => {
      header = element;
      if (header && viewport) header.scrollLeft = viewport.scrollLeft;
    },
    setViewport: element => {
      observer?.disconnect();
      observer = null;
      viewport = element;
      // A new element has no width written on it yet.
      viewportWidth = 0;
      if (!element) return;
      measure();
      // The edges are also a matter of size: rows arriving, a column appearing or the page resizing changes what is
      // left to scroll without a scroll event.
      if (typeof ResizeObserver === 'undefined') return;
      observer = new ResizeObserver(measure);
      observer.observe(element);
      for (const child of Array.from(element.children)) observer.observe(child);
    },
    onViewportScroll: event => {
      const element = event.currentTarget;
      if (header && header.scrollLeft !== element.scrollLeft) header.scrollLeft = element.scrollLeft;
      edges.set(readEdges(element, vertical));
    },
    onHeaderWheel: event => {
      if (viewport && event.deltaX !== 0) viewport.scrollLeft += event.deltaX;
    },
    onHeaderScroll: event => {
      const left = event.currentTarget.scrollLeft;
      // The body's own scroll event then measures the edges; equal positions end the exchange.
      if (viewport && viewport.scrollLeft !== left) viewport.scrollLeft = left;
    },
  };
}

export interface GridScroll {
  /**
   * `page`: the page scrolls vertically, the header is sticky to the page and the body is the horizontal scroller.
   * `fixed`: one viewport of a stated height scrolls both ways, the header row sticky inside it.
   */
  mode: 'page' | 'fixed';
  controller: GridScrollController;
}

const GridScrollContext = createContext<GridScroll | null>(null);
export const GridScrollProvider = GridScrollContext.Provider;

export function useGridScroll(): GridScroll {
  const scroll = useContext(GridScrollContext);
  if (!scroll) throw new Error('A grid table part must be used inside <DataTable layout="grid">');
  return scroll;
}

/**
 * The grid's element hooks as plain callbacks, for a `ref` and its handlers: the controller's own methods, each behind
 * a stable function, so a component passes callbacks to its elements and never reads the controller while it renders.
 */
export function useGridScrollElements() {
  const { controller } = useGridScroll();
  return useGridControllerElements(controller);
}

export function useGridControllerElements(controller: GridScrollController) {
  const viewportRef = useCallback((element: HTMLDivElement | null) => controller.setViewport(element), [controller]);
  const headerViewportRef = useCallback(
    (element: HTMLDivElement | null) => controller.setHeaderViewport(element),
    [controller],
  );
  const onViewportScroll = useCallback(
    (event: UIEvent<HTMLDivElement>) => controller.onViewportScroll(event),
    [controller],
  );
  const onHeaderWheel = useCallback(
    (event: WheelEvent<HTMLDivElement>) => controller.onHeaderWheel(event),
    [controller],
  );
  const onHeaderScroll = useCallback(
    (event: UIEvent<HTMLDivElement>) => controller.onHeaderScroll(event),
    [controller],
  );
  return { viewportRef, headerViewportRef, onViewportScroll, onHeaderWheel, onHeaderScroll };
}

/**
 * A 40px shade on one edge of the scroll viewport, shown only while there is more content behind that edge: the
 * design's `scroll-gradient`, as the table spec places it (bg-color `openframe`, the page's colour, darker than the
 * header and the rows it lies on). A horizontal one starts at the pinned block's edge (`offset`), never over a pinned
 * column; render it in the `relative` box around the viewport.
 */
export function GridGradient({
  edge,
  offset = 0,
  top = 0,
}: {
  edge: GridEdge;
  offset?: number | string;
  top?: number;
}) {
  const { edges } = useGridScroll().controller;
  const visible = (useSyncExternalStore(edges.subscribe, edges.get, getNoEdges) & EDGE[edge]) !== 0;
  const horizontal = edge === 'left' || edge === 'right';
  const angle = { left: '270deg', right: '90deg', top: '0deg', bottom: '180deg' }[edge];
  return (
    <div
      aria-hidden
      data-grid-gradient={edge}
      data-visible={visible}
      className={cn(
        'pointer-events-none absolute transition-opacity duration-150',
        // A horizontal one lies under the sub-rows, which do not scroll sideways; a vertical one over them, as over
        // the rows (the layers: `GRID_SUB_ROW_CLASS`).
        horizontal ? 'inset-y-0 z-[2] w-[var(--dt-edge-shade)]' : 'inset-x-0 z-[4] h-10',
        edge === 'bottom' && 'bottom-0',
        visible ? 'opacity-100' : 'opacity-0',
      )}
      style={{
        background: `linear-gradient(${angle}, transparent 0%, var(--color-bg) 100%)`,
        ...(edge === 'left' ? { left: offset } : {}),
        ...(edge === 'right' ? { right: offset } : {}),
        ...(edge === 'top' ? { top } : {}),
      }}
    />
  );
}
