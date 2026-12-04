'use client';

import { BRAND_NAME } from '../../../utils/platform-identity';
import { FlamingoMarkIcon } from '../../icons-v2-generated/logos/flamingo-mark-icon';
import { OpenframeLogoIcon } from '../../icons-v2-generated/logos/openframe-logo-icon';

/** OpenFrame logo + wordmark, shown at the top of the auth screens. */
export function OpenFrameWordmark() {
  return (
    <div className="flex items-center gap-[var(--spacing-system-xs)]">
      <OpenframeLogoIcon
        secondaryColor="var(--color-accent-primary)"
        className="h-10 w-10"
        color="var(--color-text-primary)"
      />
      <span className="tracking-[-0.64px] text-ods-text-primary text-h2">OpenFrame</span>
    </div>
  );
}

export interface PoweredByFlamingoProps {
  /** Keep the small size at every breakpoint (default grows from tablet up). */
  compact?: boolean;
}

/**
 * "Powered by flamingo" footer mark: the mark, then the name as TEXT in the wordmark font (`BRAND_NAME`), never a
 * picture of the word, so a rename or a font change reaches it with no new artwork.
 */
export function PoweredByFlamingo({ compact = false }: PoweredByFlamingoProps) {
  return (
    <div className="flex items-center gap-[var(--spacing-system-xs)] text-ods-text-secondary">
      <span className="text-h6">Powered by</span>
      <FlamingoMarkIcon className={compact ? 'h-4 w-4' : 'h-4 w-4 md:h-5 md:w-5'} color="currentColor" />
      <span className="text-wordmark">{BRAND_NAME}</span>
    </div>
  );
}
