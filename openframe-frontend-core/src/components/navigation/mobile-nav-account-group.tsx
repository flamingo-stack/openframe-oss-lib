'use client';

import { type RefObject, useEffect, useRef } from 'react';
import { cn } from '../../utils/cn';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import { useLoadingScope } from '../ui/loading-scope';
import { SquareAvatar } from '../ui/square-avatar';
import type { AccountPopoverEntry, AccountPopoverItem } from './account-menu-items';
import { MobileNavGroup } from './mobile-nav-group';
import { MOBILE_NAV_ROW_CLASS, NavIconTile } from './nav-icon-tile';
import { NAV_FOCUS_CLASS, type SiteNavLinkRenderer } from './site-nav-link';
import { UnreadCountBadge } from './unread-dot';

/** Who is signed in, as the mobile sheet lists them. */
export interface MobileNavAccount {
  /** Omitted, and not `loading`: the host could not read who is signed in. Their places are listed, with no person. */
  name?: string;
  email?: string;
  avatarUrl?: string | null;
  /** Who is signed in is still being read: their row is its skeleton, so nothing below it moves when it answers. The
   *  places are the site's own and need no reading. A loading scope does the same. */
  loading?: boolean;
  /** The same entries as the header's `AccountMenu`; dividers are left out. */
  items: AccountPopoverEntry[];
  /** The sheet was opened from the avatar: it opens scrolled to this group, with the focus on it. */
  focusOnOpen?: boolean;
}

/** The account's rows, without the dividers. */
export const accountRows = (account: MobileNavAccount): AccountPopoverItem[] =>
  account.items.filter((entry): entry is AccountPopoverItem => entry.type !== 'divider');

/** Runs once, as the sheet opens, after its focus trap has put the focus on the close button. */
function useOpenOn(ref: RefObject<HTMLElement | null>, wanted: boolean) {
  const wantedOnOpen = useRef(wanted);
  useEffect(() => {
    // A frame later: the trap belongs to the sheet around this group, so its own first focus comes after this effect.
    if (!wantedOnOpen.current) return undefined;
    const frame = requestAnimationFrame(() => {
      ref.current?.scrollIntoView({ block: 'start' });
      ref.current?.focus({ preventScroll: true });
    });
    return () => cancelAnimationFrame(frame);
  }, [ref]);
}

/** Who is signed in: the picture, the name and the email. */
function AccountPerson({ name, email, avatarUrl, loading: loadingProp = false }: Omit<MobileNavAccount, 'items'>) {
  const loading = useLoadingScope() || loadingProp;
  if (!loading && !name) return null;
  return (
    <div className={cn(MOBILE_NAV_ROW_CLASS, 'items-center')} aria-busy={loading || undefined}>
      <SquareAvatar
        src={avatarUrl ?? undefined}
        alt=""
        fallback={name}
        sizePx={40}
        variant="round"
        initialsClassName="text-ods-text-secondary"
        loading={loading}
        aria-hidden="true"
      />
      <span className="flex min-w-0 flex-1 flex-col text-h6">
        <span className="truncate">{loading ? <UnifiedSkeleton as="span" className="w-28" /> : name}</span>
        {(loading || email) && (
          <span className="truncate text-ods-text-secondary">
            {loading ? <UnifiedSkeleton as="span" className="w-44" /> : email}
          </span>
        )}
      </span>
    </div>
  );
}

export interface MobileNavAccountGroupProps {
  account: MobileNavAccount;
  renderLink: SiteNavLinkRenderer;
  onNavigate: () => void;
}

/** The mobile sheet's Account group: who is signed in, then the account's places and Sign out. */
export function MobileNavAccountGroup({ account, renderLink, onNavigate }: MobileNavAccountGroupProps) {
  const groupRef = useRef<HTMLDivElement>(null);
  useOpenOn(groupRef, !!account.focusOnOpen);

  return (
    <MobileNavGroup ref={groupRef} title="Account">
      <AccountPerson
        name={account.name}
        email={account.email}
        avatarUrl={account.avatarUrl}
        loading={account.loading}
      />
      {accountRows(account).map(item => {
        const content = (
          <>
            <NavIconTile size="sheet">
              <span className="relative flex size-5 items-center justify-center [&>svg]:size-full">
                {item.icon}
                <UnreadCountBadge count={item.count ?? 0} />
              </span>
            </NavIconTile>
            <span className="min-w-0 flex-1 text-h6">
              {item.label}
              {/* The badge sits on the glyph, which a screen reader skips. */}
              {!!item.count && <span className="sr-only">, {item.count} unread</span>}
            </span>
          </>
        );
        const className = cn(
          MOBILE_NAV_ROW_CLASS,
          NAV_FOCUS_CLASS,
          'items-center',
          item.tone === 'danger' && 'text-ods-error',
        );
        const onSelect = () => {
          item.onSelect?.();
          onNavigate();
        };
        // A link cannot be disabled: a disabled place is a button that does nothing.
        if (item.href && !item.disabled) {
          return (
            <div key={item.id}>
              {renderLink({ link: { href: item.href }, className, onClick: onSelect, children: content })}
            </div>
          );
        }
        return (
          <Button
            key={item.id}
            type="button"
            variant="glyph"
            size="wrap"
            font="regular"
            disabled={item.disabled}
            onClick={onSelect}
            className={className}
          >
            {content}
          </Button>
        );
      })}
    </MobileNavGroup>
  );
}
