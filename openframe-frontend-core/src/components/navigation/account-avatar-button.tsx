'use client';

import { type ComponentPropsWithoutRef, forwardRef } from 'react';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { useLoadingScope } from '../ui/loading-scope';
import { SquareAvatar } from '../ui/square-avatar';
import { NAV_FOCUS_CLASS } from './site-nav-link';

export interface AccountAvatarButtonProps extends Omit<
  ComponentPropsWithoutRef<typeof Button>,
  'children' | 'loading'
> {
  /** The person's name, for the initials and the button's own name. */
  name?: string;
  /** Their picture; without one, or when it does not load, the avatar draws the name's initials. */
  avatarUrl?: string | null;
  /** Who is signed in is still being read: the avatar's skeleton. No `name`, or a loading scope, does the same. */
  loading?: boolean;
}

/**
 * The signed-in person in a site header: a 32px round avatar that is a button (or, with `href`, a link). It opens
 * `AccountMenu`, and below `lg` the mobile sheet at its Account group. While it loads it draws the avatar's
 * skeleton in the same box, so the header never moves, and a host gives it an `href` to lead somewhere meanwhile.
 */
export const AccountAvatarButton = forwardRef<HTMLButtonElement, AccountAvatarButtonProps>(
  function AccountAvatarButtonImpl({ name, avatarUrl, loading: loadingProp = false, className, ...props }, ref) {
    const loading = useLoadingScope() || loadingProp || !name;
    return (
      <Button
        ref={ref}
        variant="bare"
        size="wrap"
        aria-label={loading ? 'Account' : `Account: ${name}`}
        aria-busy={loading || undefined}
        className={cn(
          // The tap area reaches 4px past the 32px picture on every side.
          'shrink-0 rounded-full before:absolute before:-inset-1 before:rounded-full',
          NAV_FOCUS_CLASS,
          className,
        )}
        {...props}
      >
        <SquareAvatar
          src={avatarUrl ?? undefined}
          alt=""
          fallback={name}
          sizePx={32}
          variant="round"
          initialsClassName="text-ods-text-secondary"
          loading={loading}
          aria-hidden="true"
        />
      </Button>
    );
  },
);
