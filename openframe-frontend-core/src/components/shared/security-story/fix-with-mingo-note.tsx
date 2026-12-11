import { MINGO_LINE } from '../../../utils/security-story-copy';
import { P } from '../../ui/typography';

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
    <P tone="secondary" className={className}>
      {[MINGO_LINE, priceLine, disclosure].filter(Boolean).join(' ')}
    </P>
  );
}
