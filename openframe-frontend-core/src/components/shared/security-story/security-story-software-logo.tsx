import type { AvatarSize } from '../../../styles/component-sizes';
import { securityStoryIconPaths } from '../../../utils/security-story-copy';
import { VendorIcon } from '../../vendor-icon';
import { SecurityStoryIcon } from './security-story-icon';

/**
 * THE software logo, wherever a story or OpenSec names a piece of software: the directory's logo drawn the way every
 * vendor's is (`VendorIcon`), the story's own icon when the directory has no logo, else the name's letter.
 */
export function SecurityStorySoftwareLogo({
  name,
  url,
  icon,
  size = 'sm',
  loading,
}: {
  name: string;
  url?: string | null;
  /** The story's own icon (`SecurityStorySummary.icon`), drawn where the software has no logo. */
  icon?: readonly string[] | null;
  size?: AvatarSize;
  loading?: boolean;
}) {
  const paths = securityStoryIconPaths(icon);
  if (!url && paths && !loading) return <SecurityStoryIcon paths={paths} size={size} label={name} />;
  return <VendorIcon vendor={{ title: name, logo: url ?? null }} size={size} loading={loading} />;
}
