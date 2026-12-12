'use client';

import { getSlackCommunityJoinUrl } from '../../utils/common';
import { SlackLogoIcon } from '../icons-v2-generated/brand-logos/slack-logo-icon';
import { SlackMonoIcon } from '../icons-v2-generated/brand-logos/slack-mono-icon';
import { Button, type ButtonProps } from './button/button';

const ICON_CLASS = 'h-5 w-5 md:h-6 md:w-6';

export type JoinCommunityButtonProps = Omit<ButtonProps, 'leftIcon' | 'children' | 'variant'> & {
  /** What the button says ("Join Community"): the host's own wording for its community. */
  label: string;
  /** `outline` on a page's ground (Slack's own colours), `accent` as a page's main action (the mark in the button's ink). */
  variant?: 'outline' | 'accent';
};

/**
 * THE button that sends a visitor to the Slack community, wherever it is offered: a community widget's footer, an
 * About page, a page's main call to action. It links to the community's join address (`getSlackCommunityJoinUrl`)
 * unless the host passes its own `href`, and is the same in the loading and loaded states (static copy).
 */
export function JoinCommunityButton({ label, variant = 'outline', href, ...props }: JoinCommunityButtonProps) {
  return (
    <Button
      variant={variant}
      href={href ?? getSlackCommunityJoinUrl()}
      leftIcon={
        variant === 'accent' ? (
          <SlackMonoIcon className={`${ICON_CLASS} text-ods-text-on-accent`} />
        ) : (
          <SlackLogoIcon className={ICON_CLASS} />
        )
      }
      aria-label={`${label} on Slack`}
      {...props}
    >
      {label}
    </Button>
  );
}
