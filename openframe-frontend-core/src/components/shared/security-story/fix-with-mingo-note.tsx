import { cn } from '../../../utils/cn';
import { MINGO_LINE } from '../../../utils/security-story-copy';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';

/**
 * `<FixWithMingoNote>`: THE line under every Fix button: what Mingo is (`MINGO_LINE`), the host's price line and the
 * host's disclosure (that every step works without it), the same words wherever the button is, so the reassurance sits
 * beside the button it qualifies.
 */
export function FixWithMingoNote({
  priceLine,
  disclosure,
  className,
}: {
  priceLine?: string | null;
  disclosure?: string | null;
  className?: string;
}) {
  return (
    <p className={cn(SECURITY_STORY_SECONDARY_CLASS, className)}>
      {[MINGO_LINE, priceLine, disclosure].filter(Boolean).join(' ')}
    </p>
  );
}
