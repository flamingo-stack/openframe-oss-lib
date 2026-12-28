/**
 * Where the page's own pinned chrome ends: a pinned toolbar and a pinned column header stick this far below the top
 * of their scroll area. `0px` until the page pins something of its own above its tables (a fixed page header or tab
 * bar sets it), and reset to `0px` inside window chrome that scrolls on its own (`.ods-viewport-layer`: a modal).
 */
export const TABLE_PIN_TOP_VAR = '--table-pin-top';

/** A pinned toolbar's top: right under the page's pinned chrome. */
export const TABLE_PIN_TOP_CLASS = 'top-[var(--table-pin-top,0px)]';

/** A column header pinned under a frame's toolbar: the page's pinned chrome plus the toolbar's measured height. */
export const TABLE_PIN_UNDER_TOOLBAR_CLASS = 'top-[calc(var(--table-pin-top,0px)+var(--sticky-toolbar-h,0px))]';

/**
 * The same under a toolbar that is measured only after it is drawn (`useStickyToolbar` in the devices and logs views):
 * until then the header stands under the desktop toolbar's 96px.
 */
export const TABLE_PIN_UNDER_PAGE_TOOLBAR_CLASS = 'top-[calc(var(--table-pin-top,0px)+var(--sticky-toolbar-h,96px))]';

/**
 * On the rows under a pinned header: a control the keyboard focuses stops below the pinned strip (the page's chrome,
 * the toolbar, the 48px header with its line, 3px for the focus ring), never under it (WCAG 2.2, 2.4.11). On the
 * controls themselves, because a scroll margin is not inherited.
 */
export const TABLE_PINNED_FOCUS_CLASS =
  '[&_:is(a,button,input,[tabindex])]:scroll-mt-[calc(var(--table-pin-top,0px)+var(--sticky-toolbar-h,0px)+3.25rem)]';

/** The same in a grid table with a height of its own: only its header is pinned over the rows. */
export const TABLE_FIXED_FOCUS_CLASS = '[&_:is(a,button,input,[tabindex])]:scroll-mt-[3.25rem]';
