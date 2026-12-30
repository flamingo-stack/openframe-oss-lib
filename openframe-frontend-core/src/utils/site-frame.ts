/**
 * THE page frame: the one centred column a site's header, content and footer share, so their left and right edges meet
 * on every page. The column is 1200px; at `lg` (1280px) and up it keeps 80px to the window's sides.
 *
 * A host widens it for a subtree of working screens (wide tables) by setting `--site-content-width` on any ancestor of
 * the header, the page and the footer alike. An article stays 1200px there: it is read, not scanned.
 *
 * A page a host embeds in its own layout (`shell={false}`) takes no frame: the host's layout is its width.
 *
 * Whole class strings, because Tailwind's scanner reads them as they stand. Exported from `/utils`, never from a
 * component barrel: those are browser-only, and a server-rendered page would get a reference in place of the string.
 */

/** The column alone, for a box whose side padding is outside it. */
export const SITE_CONTENT_WIDTH_CLASS = 'max-w-[var(--site-content-width,1200px)]';

/** The column with its 80px sides, for a box that carries the page's side padding itself. */
export const SITE_FRAME_WIDTH_CLASS = 'max-w-[calc(var(--site-content-width,1200px)+10rem)]';

/** The page's column, sides included: 24px, 80px from `md`. */
export const SITE_FRAME_CLASS = `mx-auto w-full ${SITE_FRAME_WIDTH_CLASS} px-6 md:px-20`;

/** `PageShell`'s column: its sides are the host's variables (`styles/ods-page-shell.css`), so its width counts those. */
export const PAGE_SHELL_WIDTH_CLASS = 'max-w-[calc(var(--site-content-width,1200px)+2*var(--page-shell-px-md,5rem))]';

/** An article's column with its 80px sides: 1200px of content everywhere, whatever a host sets. */
export const ARTICLE_FRAME_WIDTH_CLASS = 'max-w-[calc(1200px+10rem)]';

/**
 * For a block whose panels run to the window's edges while what they say stays in the column: the block takes
 * `SITE_BLEED_CLASS`, the panel on its left edge `SITE_INSET_START_CLASS`, the one on its right edge
 * `SITE_INSET_END_CLASS`. From `lg` up; below it a panel keeps its own padding.
 */
export const SITE_BLEED_CLASS = '[container-type:inline-size]';
export const SITE_INSET_START_CLASS = 'lg:pl-[max(5rem,calc((100cqw-var(--site-content-width,1200px))/2))]';
export const SITE_INSET_END_CLASS = 'lg:pr-[max(5rem,calc((100cqw-var(--site-content-width,1200px))/2))]';

/**
 * The same column for a bar that is itself as wide as the window (the header, its open menu): the inset of its own two
 * ends. Beside a cell at the window's edge (the sidebar button, ticket alerts; `--top-nav-cell` wide) the cell counts
 * toward the inset, and at least 24px stay between the two.
 */
export const SITE_BAR_INSET_CLASS = 'px-[max(5rem,calc((100%-var(--site-content-width,1200px))/2))]';
export const SITE_BAR_INSET_START_CLASS = 'lg:pl-[max(5rem,calc((100%-var(--site-content-width,1200px))/2))]';
export const SITE_BAR_INSET_END_CLASS = 'lg:pr-[max(5rem,calc((100%-var(--site-content-width,1200px))/2))]';
export const SITE_BAR_INSET_AFTER_CELL_CLASS =
  'lg:pl-[max(var(--spacing-system-lf),calc((100%-var(--site-content-width,1200px))/2-var(--top-nav-cell)))]';
/** On the bar's last group, while the cells after it (`data-side-cells`) hold anything. */
export const SITE_BAR_INSET_BEFORE_CELLS_CLASS =
  'lg:[&:has(+[data-side-cells]:not(:empty))]:pr-[max(var(--spacing-system-lf),calc((100%-var(--site-content-width,1200px))/2-var(--top-nav-cell)))]';
