'use client';

import type React from 'react';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { UnreadDot } from './unread-dot';

export interface HeaderButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  /** Whether the button is in active/pressed state */
  isActive?: boolean;
  /** Icon to display in the button */
  icon: React.ReactNode;
  /** Render the shared `UnreadDot` at the icon's top-right (the
   *  notifications-bell treatment, promoted to the cell primitive so
   *  indicator cells never copy the dot markup). */
  showUnreadDot?: boolean;
  /**
   * - `cell` (default): a full-height cell of a top bar, as wide as the bar's
   *   `--top-nav-cell` (56px standalone).
   * - `compact`: for the grouped navigation sidebar's foot (`footerSlot`). In the
   *   56px rail it is a row's cell — the rail's width, 44px tall, the rows' hover,
   *   its glyph 8px in — so the foot's icons sit on the tree's icon line; from
   *   140px of sidebar width, a 32px rounded icon button beside the account row.
   *   Pass a 20px icon.
   */
  size?: 'cell' | 'compact';
  /** Additional class names */
  className?: string;
}

export function HeaderButton({
  isActive = false,
  icon,
  showUnreadDot = false,
  size = 'cell',
  className,
  ...props
}: HeaderButtonProps) {
  const compact = size === 'compact';
  return (
    <Button
      variant="cell"
      data-state={isActive ? 'active' : undefined}
      className={cn(
        compact
          ? cn(
              // A row's cell of the sidebar rail, its glyph on the rows' icon line (8px in), a 32px rounded
              // icon button from 140px; its 20px glyph kept. `min-h-0` drops the bar cell's full-height
              // floor, so the rail's height never stretches it.
              'h-11 min-h-0 w-full justify-start rounded-md pl-[var(--spacing-system-xsf)] pr-0 [&_svg]:h-5 [&_svg]:w-5',
              '@[140px]/of-nav-sidebar:size-8 @[140px]/of-nav-sidebar:justify-center @[140px]/of-nav-sidebar:px-0',
              'disabled:cursor-not-allowed disabled:opacity-50 disabled:hover:bg-transparent',
            )
          : // Square cell width follows the TopNavigation size (56px small /
            // 64 or 72px big) via the shell's --top-nav-cell var; 56px fallback for
            // standalone use.
            'w-[var(--top-nav-cell,3.5rem)]',
        className,
      )}
      {...props}
    >
      {showUnreadDot ? (
        <span className="relative inline-flex">
          {icon}
          {/* A 20px glyph takes the sidebar's fixed dot, not the bar's responsive one. */}
          <UnreadDot size={compact ? 'fixed' : 'responsive'} />
        </span>
      ) : (
        icon
      )}
    </Button>
  );
}

export default HeaderButton;
