'use client';

import type React from 'react';
import { useEffect, useRef } from 'react';
import type { NavLink } from '../../types/navigation';
import { cn } from '../../utils/cn';
import { EntityIcon } from '../icon-display';
import { Button } from '../ui/button';
import { ScrollShadow } from '../ui/scroll-fade';
import { defaultRenderSiteNavLink, NAV_FOCUS_CLASS, navLinkLabel, type SiteNavLinkRenderer } from './site-nav-link';

/** An entry that does something instead of opening a page (Sign out). */
export interface SideMenuAction {
  id: string;
  label: string;
  /** An `EntityIcon` glyph name. */
  iconName?: string;
  onSelect: () => void;
  disabled?: boolean;
}

export interface SideMenuProps {
  /** Names the navigation for assistive tech ("Profile"). */
  label: string;
  /** The pages, each with its own address. */
  items: NavLink[];
  /** The page being read. */
  activeId: string;
  /** Drawn after the pages. */
  actions?: SideMenuAction[];
  renderLink?: SiteNavLinkRenderer;
  className?: string;
}

const ENTRY_CLASS = cn(
  'flex shrink-0 items-center gap-[var(--spacing-system-xsf)] whitespace-nowrap rounded-md p-[var(--spacing-system-xsf)] text-left transition-colors text-h6',
  'content-md:w-full content-md:px-[var(--spacing-system-sf)]',
  // Inset: the scrolling row clips whatever is drawn outside an entry.
  NAV_FOCUS_CLASS,
  'focus-visible:ring-inset',
);
const IDLE_CLASS = 'text-ods-text-secondary hover:bg-ods-bg-hover hover:text-ods-text-primary';
const ACTIVE_CLASS = 'bg-ods-overlay text-ods-text-primary';

function EntryIcon({ name, active = false }: { name?: string; active?: boolean }) {
  if (!name) return null;
  return (
    <span aria-hidden="true" className={cn('hidden shrink-0 content-md:flex', active && 'text-ods-accent')}>
      <EntityIcon icon={{ name }} size={20} />
    </span>
  );
}

/**
 * The menu beside a settings-like page whose sections are pages of their own (a profile): a 240px column of icon and
 * label from the content `md` step, one row of labels above the content on a narrower area (it scrolls sideways when
 * the labels do not fit). Every page is a real link, so it can be opened in a tab, shared and gone back to.
 */
export function SideMenu({
  label,
  items,
  activeId,
  actions = [],
  renderLink = defaultRenderSiteNavLink,
  className,
}: SideMenuProps) {
  const listRef = useRef<HTMLUListElement>(null);
  // In the narrow row the current page may be past the edge: bring it into view, moving the row only.
  useEffect(() => {
    const current = listRef.current?.querySelector<HTMLElement>('[aria-current="page"]');
    const row = listRef.current?.parentElement;
    if (!current || !row || row.scrollWidth <= row.clientWidth) return;
    const right = current.getBoundingClientRect().right - row.getBoundingClientRect().right;
    if (right > 0) row.scrollLeft += right;
  }, [activeId]);
  return (
    <nav aria-label={label} className={cn('min-w-0 content-md:w-60 content-md:shrink-0', className)}>
      <ScrollShadow axis="horizontal" scrollClassName="[scrollbar-width:none] content-md:overflow-x-visible">
        <ul ref={listRef} className="flex gap-[var(--spacing-system-xxs)] content-md:flex-col">
          {items.map(item => {
            const active = item.id === activeId;
            const children: React.ReactNode = (
              <>
                <EntryIcon name={item.iconName} active={active} />
                {navLinkLabel(item)}
              </>
            );
            return (
              <li key={item.id} className="flex shrink-0">
                {renderLink({
                  link: item,
                  className: cn(ENTRY_CLASS, active ? ACTIVE_CLASS : IDLE_CLASS),
                  children,
                  'aria-current': active ? 'page' : undefined,
                })}
              </li>
            );
          })}
          {actions.map(action => (
            <li key={action.id} className="flex shrink-0">
              <Button
                type="button"
                variant="bare"
                size="wrap"
                onClick={action.onSelect}
                disabled={action.disabled}
                className={cn(ENTRY_CLASS, IDLE_CLASS, 'justify-start')}
              >
                <EntryIcon name={action.iconName} />
                {action.label}
              </Button>
            </li>
          ))}
        </ul>
      </ScrollShadow>
    </nav>
  );
}
