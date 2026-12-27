'use client';

import type React from 'react';
import type { NavLink } from '../../types/navigation';
import { cn } from '../../utils/cn';
import { EntityIcon } from '../icon-display';
import { MOBILE_NAV_ROW_CLASS, NavIconTile, type NavIconTileSize } from './nav-icon-tile';
import { defaultRenderSiteNavLink, NAV_FOCUS_CLASS, navLinkLabel, type SiteNavLinkRenderer } from './site-nav-link';
import { UnreadCountBadge } from './unread-dot';

export type NavItemRowVariant = 'panel' | 'sheet' | 'side' | 'label';

export interface NavItemRowProps {
  link: NavLink;
  /**
   * - `panel` (default): a desktop menu row, 36px icon tile, label, description.
   * - `sheet`: the mobile sheet's row, 40px tile, label, description.
   * - `side`: a mega menu's side list, a small bare icon and the label.
   * - `label`: the label only (footer columns).
   */
  variant?: NavItemRowVariant;
  renderLink?: SiteNavLinkRenderer;
  /** The live counter for `link.badgeKey`; nothing renders at 0 or undefined. */
  badge?: number;
  /** Called on activation, so the menu or sheet holding the row can close. */
  onNavigate?: () => void;
  className?: string;
}

// Box and colour per variant; every text step is an ODS composite.
const ROW_CLASSES: Record<NavItemRowVariant, string> = {
  panel:
    'flex items-start gap-[var(--spacing-system-sf)] rounded-lg p-[var(--spacing-system-sf)] text-ods-text-primary transition-colors hover:bg-ods-bg-hover',
  sheet: MOBILE_NAV_ROW_CLASS,
  side: 'flex items-center gap-[var(--spacing-system-xsf)] rounded-md px-[var(--spacing-system-sf)] py-2.5 text-ods-text-secondary transition-colors text-h6 hover:bg-ods-bg-hover hover:text-ods-text-primary',
  label:
    'inline-flex items-center gap-[var(--spacing-system-xsf)] text-ods-text-secondary transition-colors text-h6 hover:text-ods-text-primary',
};

function RowGlyph({ link, size }: { link: NavLink; size: NavIconTileSize }) {
  // A server-configured icon (an agent's avatar) is drawn round and whole.
  if (link.icon) {
    return (
      <NavIconTile size={size} round>
        <EntityIcon icon={link.icon} className="h-full w-full" />
      </NavIconTile>
    );
  }
  if (!link.iconName) return null;
  return (
    <NavIconTile size={size}>
      <EntityIcon icon={{ name: link.iconName }} size={20} />
    </NavIconTile>
  );
}

/**
 * One navigation row, shared by the desktop panels, the mobile sheet and the
 * footer columns: icon tile or agent avatar, label, description, the
 * "Built on ..." line and an optional live counter.
 */
export function NavItemRow({
  link,
  variant = 'panel',
  renderLink = defaultRenderSiteNavLink,
  badge,
  onNavigate,
  className,
}: NavItemRowProps) {
  const label = navLinkLabel(link);
  const counter = badge ? <UnreadCountBadge count={badge} className="static shrink-0" /> : null;
  // A row with one line of text centres it on its icon; with a description or
  // a "Built on" line the label stays level with the icon's top.
  const singleLine = !link.description && !link.builtOn;
  const rowClassName = cn(
    ROW_CLASSES[variant],
    (variant === 'panel' || variant === 'sheet') && singleLine && 'items-center',
    NAV_FOCUS_CLASS,
    className,
  );
  const onClick = onNavigate ? () => onNavigate() : undefined;

  let children: React.ReactNode;
  if (variant === 'label') {
    children = (
      <>
        {label}
        {counter}
      </>
    );
  } else if (variant === 'side') {
    children = (
      <>
        {link.iconName && (
          <span aria-hidden="true" className="flex shrink-0">
            <EntityIcon icon={{ name: link.iconName }} size={18} />
          </span>
        )}
        <span className="min-w-0 flex-1">{label}</span>
        {counter}
      </>
    );
  } else {
    children = (
      <>
        <RowGlyph link={link} size={variant} />
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="flex items-center gap-[var(--spacing-system-xsf)] text-h6">
            <span className="min-w-0">{label}</span>
            {counter}
          </span>
          {link.description && (
            <span className={cn('text-h6', variant === 'sheet' ? 'text-ods-text-secondary' : 'text-ods-text-muted')}>
              {link.description}
            </span>
          )}
          {link.builtOn && <span className="text-ods-text-muted text-h6">Built on {link.builtOn}</span>}
        </span>
      </>
    );
  }

  return <>{renderLink({ link, className: rowClassName, children, onClick })}</>;
}
