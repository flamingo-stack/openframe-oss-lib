import type { ReactNode } from 'react';
import { cn } from '../../utils';
import type { ActionsMenuGroup, ActionsMenuItem } from '../ui/actions-menu';
import { UnreadCountBadge } from './unread-dot';

/** One action in an account menu (`AccountMenu`, `AccountPopover`, the mobile sheet's Account group): a link (`href`) or a callback (`onSelect`). */
export interface AccountPopoverItem {
  type?: 'item';
  id: string;
  label: string;
  icon?: ReactNode;
  /** Navigates as a real link (the host's router link where one is registered). */
  href?: string;
  /** Runs on select (click, Enter, Space). Also runs for an `href` item, before it navigates. */
  onSelect?: () => void;
  /** `'danger'` draws the row in the error colour — Log out. Default `'default'`. */
  tone?: 'default' | 'danger';
  disabled?: boolean;
  /**
   * Unread updates behind the item (e.g. support replies): the count pill on its
   * icon, and the unread dot on the avatar so the closed row says so too.
   */
  count?: number;
}

/** A rule between two runs of items. */
export interface AccountPopoverDivider {
  type: 'divider';
  id: string;
}

export type AccountPopoverEntry = AccountPopoverItem | AccountPopoverDivider;

/** The host's entries as the design system's menu groups: a divider ends a group. */
export function toAccountMenuGroups(entries: AccountPopoverEntry[]): ActionsMenuGroup[] {
  const groups: ActionsMenuGroup[] = [];
  let current: ActionsMenuItem[] = [];
  const close = (separator: boolean) => {
    if (current.length > 0) groups.push({ id: current[0].id, items: current, separator });
    current = [];
  };
  for (const entry of entries) {
    if (entry.type === 'divider') {
      close(true);
      continue;
    }
    const danger = entry.tone === 'danger';
    current.push({
      id: entry.id,
      label: entry.label,
      // The menu's icon cell sizes the glyph; the colour is the menu's secondary
      // (the error colour on a danger row, from the menu).
      icon: entry.icon ? (
        <span
          className={cn(
            'relative flex size-full items-center justify-center [&>svg]:size-full',
            !danger && 'text-ods-text-secondary',
          )}
        >
          {entry.icon}
          <UnreadCountBadge count={entry.count ?? 0} />
        </span>
      ) : undefined,
      href: entry.href,
      onClick: entry.onSelect,
      disabled: entry.disabled,
      danger,
    });
  }
  close(false);
  return groups;
}
