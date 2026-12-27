'use client';

import { Menu01Icon } from '../icons-v2-generated/interface/menu-01-icon';
import { XmarkIcon } from '../icons-v2-generated/signs-and-symbols/xmark-icon';
import { Button } from '../ui/button';
import { MOBILE_NAV_SHEET_ID } from './mobile-nav-sheet-id';

export interface SiteMenuButtonProps {
  isOpen: boolean;
  onClick: () => void;
  /** The sheet's DOM id. Default: `MobileNavSheet`'s own. */
  controlsId?: string;
}

/**
 * The 40px button that opens the mobile sheet (in the header) and closes it (in the sheet's own bar): one component, so
 * the close button lies exactly where the menu button was.
 */
export function SiteMenuButton({ isOpen, onClick, controlsId = MOBILE_NAV_SHEET_ID }: SiteMenuButtonProps) {
  const Icon = isOpen ? XmarkIcon : Menu01Icon;
  return (
    <Button
      type="button"
      variant="outline"
      size="wrap"
      onClick={onClick}
      aria-label={isOpen ? 'Close menu' : 'Open menu'}
      aria-expanded={isOpen}
      // Conditional: the sheet unmounts when closed, so an unconditional reference would dangle (axe
      // aria-valid-attr-value).
      aria-controls={isOpen ? controlsId : undefined}
      className="h-10 w-10 shrink-0"
    >
      <Icon aria-hidden="true" />
    </Button>
  );
}
