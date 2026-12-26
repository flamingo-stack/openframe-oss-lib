'use client';

import type { ReactNode } from 'react';

import { cn } from '../utils/cn';
import { useAgentIdentityName } from './agent-identity';
import { AgentAvatar, AgentMark, type AgentName } from './agent-mark';
import { TextLineSkeleton } from './loading/unified-skeleton';
import { Button, type ButtonProps } from './ui/button/button';
import { useLoadingScope } from './ui/loading-scope';

const MINGO: AgentName = 'mingo';
/** The mark's size beside the label's line. */
const MARK_PX = 20;

export interface MingoLinkProps extends Pick<
  ButtonProps,
  'href' | 'openInNewTab' | 'linkProps' | 'onClick' | 'disabled' | 'className'
> {
  /**
   * The words. A label that names the assistant takes its name from here (`name => `See how ${name} fixes it``), never
   * typed: until the name is read, the link is its loading form.
   */
  children: ReactNode | ((agentName: string) => ReactNode);
  loading?: boolean;
}

/**
 * THE quiet way to Mingo: its own mark and words in its own colour, no surface. A link with `href` (or `linkProps`), a
 * button with `onClick` alone. The colour is the accent of a Mingo surface (`data-accent="mingo"`), so it is readable
 * in both themes and never follows the site's own accent.
 */
export function MingoLink({ children, loading: loadingProp, className, ...action }: MingoLinkProps) {
  const agentName = useAgentIdentityName(MINGO);
  const label = typeof children === 'function' ? agentName && children(agentName) : children;
  const loading = useLoadingScope() || !!loadingProp || !label;
  if (loading) {
    return (
      <span
        aria-hidden="true"
        className={cn('inline-flex w-fit items-center gap-[var(--spacing-system-xsf)] text-h6', className)}
      >
        <AgentAvatar agent={MINGO} size={MARK_PX} loading />
        <TextLineSkeleton type="h6" as="span" className="w-36" />
      </span>
    );
  }
  return (
    <Button
      {...action}
      variant="link"
      size="wrap"
      data-accent="mingo"
      data-tone="accent"
      // As wide as its words, also in a column that stretches its items. The line is 20px tall: the pointer's target reaches 2px past it on each side, the 24px a target needs.
      className={cn('w-fit text-h6 after:absolute after:-inset-y-0.5 after:inset-x-0', className)}
      leftIcon={<AgentMark agent={MINGO} className="h-5 w-5" />}
    >
      {label}
    </Button>
  );
}
