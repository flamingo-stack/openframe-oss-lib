import type { AvatarSize } from '../../../styles/component-sizes';
import type { SecurityStoryKind } from '../../../types/security-story';
import { VendorIcon } from '../../vendor-icon';
import { SecurityStoryIcon } from './security-story-icon';

/**
 * THE software logo, wherever a story or OpenSec names a piece of software: the directory's logo, drawn the way every
 * vendor's is (`VendorIcon`), else the story kind's library icon (`SecurityStoryIcon`). Nothing is drawn for a story.
 */
export function SecurityStorySoftwareLogo({
  name,
  url,
  kind,
  size = 'sm',
  loading,
}: {
  name: string;
  url?: string | null;
  /** The story's kind: its icon stands in where the software has no logo. */
  kind: SecurityStoryKind;
  size?: AvatarSize;
  loading?: boolean;
}) {
  if (url || loading) return <VendorIcon vendor={{ title: name, logo: url ?? null }} size={size} loading={loading} />;
  return <SecurityStoryIcon kind={kind} size={size} />;
}
