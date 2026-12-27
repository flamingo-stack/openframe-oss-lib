'use client';

import { type ComponentPropsWithoutRef, forwardRef } from 'react';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { SquareAvatar } from '../ui/square-avatar';
import { NAV_FOCUS_CLASS } from './site-nav-link';

export interface AccountAvatarButtonProps extends Omit<ComponentPropsWithoutRef<typeof Button>, 'children'> {
  /** The person's name, for the initials and the button's own name. Omitted while who is signed in is still being read. */
  name?: string;
  /** Their picture; without one, or when it does not load, the avatar draws the name's initials. */
  avatarUrl?: string | null;
}

/**
 * The signed-in person in a site header: a 32px round avatar that is a button (or, with `href`, a link). It opens
 * `AccountMenu`, and below `lg` the mobile sheet at its Account group. With no `name` yet it draws the avatar's
 * skeleton in the same box, so the header never moves, and a host gives it an `href` to lead somewhere meanwhile.
 */
export const AccountAvatarButton = forwardRef<HTMLButtonElement, AccountAvatarButtonProps>(
  function AccountAvatarButtonImpl({ name, avatarUrl, className, ...props }, ref) {
    return (
      <Button
        ref={ref}
        variant="bare"
        size="wrap"
        aria-label={name ? `Account: ${name}` : 'Account'}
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
          loading={!name}
          aria-hidden="true"
        />
      </Button>
    );
  },
);
