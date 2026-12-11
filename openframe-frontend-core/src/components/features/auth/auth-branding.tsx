'use client';

import { OpenframeLogoIcon } from '../../icons-v2-generated/logos/openframe-logo-icon';
import { Span } from '../../ui/typography';

/** OpenFrame logo + wordmark, shown at the top of the auth screens. */
export function OpenFrameWordmark() {
  return (
    <div className="flex items-center gap-[var(--spacing-system-xs)]">
      <OpenframeLogoIcon
        secondaryColor="var(--color-accent-primary)"
        className="h-10 w-10"
        color="var(--color-text-primary)"
      />
      <Span size="h2" className="tracking-[-0.64px]">
        OpenFrame
      </Span>
    </div>
  );
}
