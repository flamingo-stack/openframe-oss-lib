'use client';

import { createElement, useState } from 'react';
import type { MouseEvent } from 'react';
import { cn } from '../../utils/cn';
import { requireIcon, type IconRef } from '../chat/utils/icon-loading';
import { Button } from '../ui/button';
import { StatusBadge } from '../ui/status-badge';

interface ProviderButtonProps {
  provider: 'microsoft' | 'google' | 'slack' | 'github' | 'apple';
  onClick: () => Promise<void> | void;
  disabled?: boolean;
  loading?: boolean;
  /** `medium`: 40px with a 14px label, for a sign-in window. Default `default`. */
  size?: 'default' | 'medium';
  /** The mark alone on a light tile, in its own colours as the providers ask; its name is for a screen reader. */
  iconOnly?: boolean;
  /** The provider this browser signed in with last: a "Last used" badge on the button's corner. */
  lastUsed?: boolean;
}

/** Each provider's label and the NAME of its mark: the mark is loaded when the button is drawn. */
const PROVIDER_CONFIG: Record<ProviderButtonProps['provider'], { displayName: string; icon: IconRef }> = {
  microsoft: {
    displayName: 'Continue with Microsoft',
    icon: { set: 'MicrosoftIcon' },
  },
  google: {
    displayName: 'Continue with Google',
    icon: { set: 'GoogleLogoClassicIcon' },
  },
  slack: {
    displayName: 'Continue with Slack',
    icon: { set: 'SlackIcon' },
  },
  github: {
    displayName: 'Continue with GitHub',
    icon: { set: 'GithubClassicIcon' },
  },
  apple: {
    displayName: 'Continue with Apple',
    icon: { set: 'AppleClassicIcon' },
  },
};

export function ProviderButton({
  provider,
  onClick,
  disabled = false,
  loading = false,
  size = 'default',
  iconOnly = false,
  lastUsed = false,
}: ProviderButtonProps) {
  const [internalLoading, setInternalLoading] = useState(false);
  const config = PROVIDER_CONFIG[provider];

  // Use external loading state if provided, otherwise use internal state
  const isLoading = loading || internalLoading;

  const handleClick = async (e: MouseEvent) => {
    // Prevent the click from bubbling up to parent elements (like modal backdrop)
    e.stopPropagation();
    e.preventDefault();

    if (disabled || isLoading) {
      return;
    }

    try {
      // Only set internal loading if no external loading is managed
      if (!loading) {
        setInternalLoading(true);
      }
      await onClick();
    } catch (error) {
      console.error(`${provider} sign-in error:`, error);
    } finally {
      if (!loading) {
        setInternalLoading(false);
      }
    }
  };

  const icon = createElement(requireIcon(config.icon), { className: 'h-5 w-5' });
  const name = lastUsed ? `${config.displayName}, last used` : config.displayName;
  const cursor = isLoading ? 'cursor-wait' : 'cursor-pointer';

  if (iconOnly) {
    return (
      <Button
        type="button"
        onClick={handleClick}
        disabled={disabled || isLoading}
        aria-busy={isLoading || undefined}
        aria-label={name}
        variant="bare"
        size="wrap"
        className={cn(
          'h-10 w-11 bg-ods-logo-tile disabled:opacity-60',
          'border border-ods-border hover:border-ods-border-hover',
          cursor,
        )}
      >
        {icon}
      </Button>
    );
  }

  return (
    <Button
      type="button"
      onClick={handleClick}
      disabled={disabled || isLoading}
      variant="outline"
      size={size}
      leftIcon={isLoading ? null : icon}
      className={cn('w-full hover:bg-ods-bg-hover content-md:!w-full', cursor)}
      aria-label={name}
    >
      {isLoading ? 'Signing in...' : config.displayName}
      {lastUsed && (
        // On the corner, over the border: the label keeps its place on the narrowest phone.
        <span className="absolute -top-2.5 right-[var(--spacing-system-xsf)]">
          <StatusBadge text="Last used" variant="button" colorScheme="default" />
        </span>
      )}
    </Button>
  );
}
