'use client';

import type { ReactNode } from 'react';
import { cn } from '../../utils/cn';
import { Chevron02LeftIcon, Collapse02Icon, Expand01Icon, XmarkIcon } from '../icons-v2-generated';
import type { ColumnBack } from '../layout/column-back-slot';
import { HeaderButton } from './header-button';
import { type PageBreadcrumbParent, PageBreadcrumbs } from './page-breadcrumbs';
import {
  COLUMN_HEADER_BACK_CELL,
  COLUMN_HEADER_CELL,
  SQUEEZED_HIDDEN,
  SQUEEZED_KEPT_CELL,
  SQUEEZED_STICKY_HEADER,
} from './work-area-squeeze';

/**
 * What the layout button of a column header does:
 * - `fullscreen`: the column takes the whole work area (the other one is hidden);
 * - `restore-split`: the hidden column comes back beside this one.
 *
 * Full screen draws the outward corners (`expand-01`), restore split the inward ones
 * (ODS `collapse-02`, Figma open-design-system 143:1075).
 */
export type AppColumnHeaderLayoutAction = 'fullscreen' | 'restore-split';

/** A page column's breadcrumbs: the levels above the page, then the page. */
export interface AppColumnHeaderCrumbs {
  parents: readonly PageBreadcrumbParent[];
  /** Omitted: the levels alone, the last one still a link (a page without a title, CU-17tkuw6e71m). */
  current?: string;
  currentLoading?: boolean;
}

/**
 * The header's last cells, after the title and the host's `actions`: the layout button, then the close button. Kept
 * while the column is squeezed, until there is no room left.
 */
export interface AppColumnHeaderButtons {
  /** The layout button: what it does (`label` defaults to "Full screen" / "Show side by side"). */
  layout?: { action: AppColumnHeaderLayoutAction; onClick: () => void; label?: string };
  /** The close button (`label` defaults to "Close"). */
  close?: { onClick: () => void; label?: string };
  /** Classes for both cells (hiding them at a width where the column cannot be split). */
  className?: string;
}

export interface AppColumnHeaderProps {
  /** The column's title (a chat's name, a page's name). Truncated to one line. Ignored with `crumbs`. */
  title?: ReactNode;
  /**
   * The page's breadcrumbs in place of the title and the Back (CU-17tkuw6dnq7): the levels above the page as
   * links, the page itself last. The first crumb starts where the title does (24px, 16px on a phone) and never
   * moves; the crumbs shrink by the ladder when the row is short. Give a page without levels its name alone
   * (`parents: []`), so its title sits where its child pages' trail starts.
   */
  crumbs?: AppColumnHeaderCrumbs;
  /**
   * The page's Back (`useColumnBack()`): the header's first cell, as big as the close cell and
   * flush with the column's start edge, the divider after it. Its label (default "Back") is
   * its accessible name and tooltip. Kept while the column is squeezed: a page's Back is its
   * way out, not an extra. Not drawn with `crumbs`.
   *
   * @deprecated A page column's header draws `crumbs` (CU-17tkuw6dnq7); kept for hosts that still pass it.
   */
  back?: ColumnBack | null;
  /**
   * Before the title (after `back` when both are given): content of the host's own. Kept
   * while the column is squeezed.
   */
  leading?: ReactNode;
  /**
   * Cells after the title and before the layout and close buttons (an avatar, a ⋯ menu).
   * Each one draws its own `border-l border-ods-border` cell, like `HeaderButton`.
   */
  actions?: ReactNode;
  /** The layout and close buttons, the header's last cells; omitted, none is drawn. */
  buttons?: AppColumnHeaderButtons;
  className?: string;
}

const LAYOUT_LABEL: Record<AppColumnHeaderLayoutAction, string> = {
  fullscreen: 'Full screen',
  'restore-split': 'Show side by side',
};

/**
 * The 56px header of a work-area column (`AppLayout` `chatColumn` / page column):
 * the title on the left, then a row of square cells divided by the border — the
 * host's actions, the layout button, the close button.
 */
export function AppColumnHeader({ title, crumbs, back, leading, actions, buttons, className }: AppColumnHeaderProps) {
  // Squeezed (the work area's divider folded the column): the title truncates, the layout and close cells
  // keep their 56px until there is no room left. The cells are the chat column header's (`COLUMN_HEADER_CELL`).
  const cellClass = cn(COLUMN_HEADER_CELL, SQUEEZED_KEPT_CELL, buttons?.className);
  const layout = buttons?.layout;
  const close = buttons?.close;
  const layoutLabel = layout ? (layout.label ?? LAYOUT_LABEL[layout.action]) : undefined;
  const closeLabel = close?.label ?? 'Close';
  return (
    <div
      // Chrome, not page content: `ods-viewport-layer` keeps the window's type and spacing
      // tokens when the column is a content area narrower than 720px (the split's 480px).
      className={cn(
        'ods-viewport-layer flex h-14 shrink-0 items-stretch border-b border-ods-border-panel bg-ods-panel',
        SQUEEZED_STICKY_HEADER,
        className,
      )}
      data-column-header=""
    >
      {back && !crumbs && (
        <HeaderButton
          className={cn(COLUMN_HEADER_BACK_CELL, SQUEEZED_KEPT_CELL)}
          icon={<Chevron02LeftIcon className="h-5 w-5" />}
          onClick={back.onClick}
          aria-label={back.label ?? 'Back'}
          title={back.label ?? 'Back'}
          data-column-back=""
        />
      )}
      {leading && (
        // Kept while squeezed and shrinking with the layout and close cells, so the three share the floor
        // instead of the Back keeping its width and folding the other two to slivers.
        <div
          className={cn(
            'flex shrink-0 items-center pl-[var(--spacing-system-sf)] [&>*]:min-w-0 [&>*]:shrink',
            SQUEEZED_KEPT_CELL,
          )}
        >
          {leading}
        </div>
      )}
      <div
        data-testid="column-header-title-cell"
        className={cn(
          'flex min-w-0 flex-1 items-center pr-[var(--spacing-system-sf)]',
          leading
            ? 'pl-[var(--spacing-system-xsf)]'
            : crumbs
              ? 'pl-[var(--spacing-system-lf)] max-md:pl-[var(--spacing-system-mf)]'
              : 'pl-[var(--spacing-system-lf)]',
        )}
      >
        {crumbs ? (
          <PageBreadcrumbs parents={crumbs.parents} current={crumbs.current} currentLoading={crumbs.currentLoading} />
        ) : (
          <span className="min-w-0 truncate text-ods-text-primary text-shell-body">{title}</span>
        )}
      </div>
      {actions && <div className={cn('flex shrink-0 items-stretch', SQUEEZED_HIDDEN)}>{actions}</div>}
      {layout && (
        <HeaderButton
          className={cellClass}
          icon={
            layout.action === 'restore-split' ? (
              <Collapse02Icon className="h-5 w-5" />
            ) : (
              <Expand01Icon className="h-5 w-5" />
            )
          }
          onClick={layout.onClick}
          aria-label={layoutLabel}
          title={layoutLabel}
        />
      )}
      {close && (
        <HeaderButton
          className={cellClass}
          icon={<XmarkIcon className="h-5 w-5" />}
          onClick={close.onClick}
          aria-label={closeLabel}
          title={closeLabel}
        />
      )}
    </div>
  );
}
