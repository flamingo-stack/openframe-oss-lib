'use client';

import { agentLine } from '../../../utils/security-story-copy';
import { useAgentIdentityName } from '../../agent-identity';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { P } from '../../ui/typography';
import { MINGO } from './security-story-mingo-script';

/**
 * `<FixWithMingoNote>`: THE line under every Fix button: what the assistant is (`agentLine`, named by its identity), the host's price line and the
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
  const agentName = useAgentIdentityName(MINGO);
  if (!agentName) return <TextLineSkeleton type="h6" lines={2} className={className} />;
  return (
    <P tone="secondary" className={className}>
      {[agentLine(agentName), priceLine, disclosure].filter(Boolean).join(' ')}
    </P>
  );
}
