'use client';

import { cn } from '../../utils/cn';
import { Menu01Icon } from '../icons-v2-generated/interface/menu-01-icon';
import { XmarkIcon } from '../icons-v2-generated/signs-and-symbols/xmark-icon';
import { Button } from '../ui/button';
import { MOBILE_NAV_SHEET_ID } from './mobile-nav-sheet-id';
import { NAV_FOCUS_CLASS } from './site-nav-link';

export interface SiteMenuButtonProps {
  isOpen: boolean;
  onClick: () => void;
  /** The sheet's DOM id. Default: `MobileNavSheet`'s own. */
  controlsId?: string;
}

/**
 * The 40px button that opens the mobile sheet (in the header) and closes it (in the sheet's own bar): one component, so
 * the close button lies exactly where the menu button was. A quiet glyph: its surface shows on hover and press only, so
 * its 24px icon, not the 40px box around it, stands on the bar's side inset, as the logo does on the other side.
 */
export function SiteMenuButton({ isOpen, onClick, controlsId = MOBILE_NAV_SHEET_ID }: SiteMenuButtonProps) {
  const Icon = isOpen ? XmarkIcon : Menu01Icon;
  return (
    <Button
      type="button"
      variant="transparent"
      size="wrap"
      onClick={onClick}
      aria-label={isOpen ? 'Close menu' : 'Open menu'}
      aria-expanded={isOpen}
      // Conditional: the sheet unmounts when closed, so an unconditional reference would dangle (axe
      // aria-valid-attr-value).
      aria-controls={isOpen ? controlsId : undefined}
      className={cn('-mr-[var(--spacing-system-xsf)] h-10 w-10 shrink-0 [&_svg]:h-6 [&_svg]:w-6', NAV_FOCUS_CLASS)}
    >
      <Icon aria-hidden="true" />
    </Button>
  );
}
