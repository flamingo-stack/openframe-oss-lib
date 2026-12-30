import type { SecurityStoryFixExample } from '../../../types/security-story';
import { FIX_EXAMPLE_RESULTS } from '../../../utils/security-story-copy';
import { StatusBadge } from '../../ui/status-badge';

/** How an example ended, as its tag; the tag's loading form while there is no example. */
export function SecurityStoryFixResult({ example }: { example?: Pick<SecurityStoryFixExample, 'result'> }) {
  if (!example) return <StatusBadge text="" loading className="w-24" />;
  const { label, colorScheme } = FIX_EXAMPLE_RESULTS[example.result];
  return <StatusBadge text={label} colorScheme={colorScheme} className="shrink-0" />;
}
