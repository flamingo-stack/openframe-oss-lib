'use client';

import { ActionsMenuDropdown } from '../ui/actions-menu';
import { AccountAvatarButton } from './account-avatar-button';
import { type AccountPopoverEntry, toAccountMenuGroups } from './account-menu-items';

export interface AccountMenuProps {
  /** Omitted only while `loading`. */
  name?: string;
  /** Shown under the name in the menu. */
  email?: string;
  avatarUrl?: string | null;
  items: AccountPopoverEntry[];
  /** Who is signed in is still being read: the avatar's skeleton in the same box, and the menu does not open. A loading
   *  scope does the same. */
  loading?: boolean;
}

/**
 * The account menu of a site header: the round avatar, and under it a 280px menu with the person's name and email, the
 * host's items and dividers. The console's own account row, at the foot of its sidebar, is `AccountPopover`.
 */
export function AccountMenu({ name, email, avatarUrl, items, loading = false }: AccountMenuProps) {
  return (
    <ActionsMenuDropdown
      variant="overlay"
      loading={loading}
      align="end"
      // Right under the 72px header, in whose middle the 32px avatar stands.
      sideOffset={20}
      className="w-[280px]"
      header={
        <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xxs)] px-[var(--spacing-system-mf)] py-[var(--spacing-system-sf)] text-h6">
          <span className="truncate text-ods-text-primary">{name}</span>
          {email && <span className="truncate text-ods-text-secondary">{email}</span>}
        </div>
      }
      groups={toAccountMenuGroups(items)}
      customTrigger={<AccountAvatarButton name={name} avatarUrl={avatarUrl} loading={loading} />}
    />
  );
}
