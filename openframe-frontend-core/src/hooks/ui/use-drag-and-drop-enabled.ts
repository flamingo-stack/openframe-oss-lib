'use client';

import { DRAG_AND_DROP_MEDIA } from '../../styles/layout-steps';
import { useIsHydrated } from './use-is-hydrated';
import { useMediaQuery } from './use-media-query';

/**
 * The one rule for whether drag-and-drop is initialized at all.
 *
 * Pointer type AND breakpoint, never either alone:
 * - A breakpoint alone fails on tablets: an iPad in landscape is 1024-1366px
 *   wide and would pass any sane `min-width` — exactly the case being excluded,
 *   because the HTML5 drag-and-drop API Pragmatic builds on does not fire under
 *   touch.
 * - `pointer: coarse` alone fails the other way: a touchscreen laptop with a
 *   trackpad reports `pointer: fine` and should keep DnD, but in a narrow
 *   window its lists collapse to the mobile layout where a drag handle is out
 *   of place.
 * - No `'ontouchstart' in window`, no UA sniffing: the first is true on touch
 *   laptops, the second is neither accurate nor reactive. A media query
 *   re-evaluates live when a mouse is attached or the window resizes.
 *
 * The width is the existing tablet step (800px) — no new breakpoint. The CSS
 * side of the same rule is the `can-drag:` / `no-drag:` variants.
 */
export const DRAG_AND_DROP_MEDIA_QUERY = DRAG_AND_DROP_MEDIA;

/**
 * Whether drag-and-drop should be available on this device/viewport.
 *
 * `false` on touch/narrow screens — there the reordering surfaces render
 * explicit controls (`SortableMoveButtons`) instead of a drag handle, and no
 * DnD is initialized at all. Also `false` during SSR and the first client
 * render (`useMediaQuery` is still `undefined`), so it answers "may a drag be
 * registered", not "what to draw": on a page the server renders, the browser
 * paints that HTML before the app starts, and a control chosen by this flag is
 * seen changing from the touch one to the handle. Choose what to draw with
 * `useReorderControls`.
 */
export function useDragAndDropEnabled(): boolean {
  return useMediaQuery(DRAG_AND_DROP_MEDIA_QUERY) ?? false;
}

/** Which reorder controls a row renders: the drag handle, the up/down pair, or both with CSS showing one. */
export type ReorderControls = 'drag' | 'buttons' | 'both';

/**
 * Which reorder controls a row renders on this device/viewport.
 *
 * `'both'` is the server's HTML and the render that hydrates it: neither knows
 * the pointer, so the row renders the handle AND the buttons, and the
 * `no-drag:hidden` on the one and the `can-drag:hidden` on the other show the
 * right one from the first paint. Once the device has answered only that one is
 * rendered. A render that never was HTML (a client-side navigation) has nothing
 * to match and goes straight to the answer.
 *
 * ```tsx
 * const controls = useReorderControls();
 * {controls !== 'buttons' && <SortableDragHandle className="no-drag:hidden" … />}
 * {controls !== 'drag' && <SortableMoveButtons className="can-drag:hidden" … />}
 * ```
 */
export function useReorderControls(): ReorderControls {
  const canDrag = useMediaQuery(DRAG_AND_DROP_MEDIA_QUERY);
  const hydrated = useIsHydrated();
  if (canDrag === undefined && !hydrated) return 'both';
  return canDrag ? 'drag' : 'buttons';
}
