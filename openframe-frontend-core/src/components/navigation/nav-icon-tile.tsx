import type { ReactNode } from 'react';
import { cn } from '../../utils/cn';

/** A row's box in the mobile sheet: a link's, and an account action's. */
export const MOBILE_NAV_ROW_CLASS =
  'flex w-full items-start gap-[var(--spacing-system-sf)] rounded-md text-left text-ods-text-primary';

/** `panel`: a header menu's row (36px). `sheet`: the mobile sheet's (40px). */
export type NavIconTileSize = 'panel' | 'sheet';

const TILE_CLASS: Record<NavIconTileSize, { box: string; frame: string }> = {
  panel: { box: 'h-9 w-9', frame: 'rounded-lg border border-ods-border bg-ods-bg' },
  sheet: { box: 'h-10 w-10', frame: 'rounded-md border border-ods-border bg-ods-card' },
};

export interface NavIconTileProps {
  size: NavIconTileSize;
  /** A picture that fills a circle (an agent's avatar) instead of a glyph in a framed box. */
  round?: boolean;
  children: ReactNode;
}

/** The icon at the start of a navigation row: a glyph in its framed box, or a round picture. */
export function NavIconTile({ size, round = false, children }: NavIconTileProps) {
  const { box, frame } = TILE_CLASS[size];
  return (
    <span
      aria-hidden="true"
      className={cn(
        'flex shrink-0 items-center justify-center text-ods-text-primary',
        box,
        round ? 'overflow-hidden rounded-full' : frame,
      )}
    >
      {children}
    </span>
  );
}
