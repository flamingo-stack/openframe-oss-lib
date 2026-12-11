import type { ComponentType } from 'react';

import { AVATAR_SIZE, type AvatarSize } from '../../../styles/component-sizes';
import type { SecurityStoryKind } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_KIND_LABELS } from '../../../utils/security-story-copy';
import { BuildingsIcon } from '../../icons-v2-generated/buildings/buildings-icon';
import { BugIcon } from '../../icons-v2-generated/coding/bug-icon';
import { PackageXmarkIcon } from '../../icons-v2-generated/coding/package-xmark-icon';
import { MessageExclamationIcon } from '../../icons-v2-generated/communication/message-exclamation-icon';
import { FileLockIcon } from '../../icons-v2-generated/documents/file-lock-icon';
import { Span } from '../../ui/typography';

/** Each kind of story's library icon: what a story shows where its software has no logo. */
export const SECURITY_STORY_KIND_ICON: Record<SecurityStoryKind, ComponentType<{ className?: string }>> = {
  weakness: BugIcon,
  ransomware: FileLockIcon,
  supplier_breach: BuildingsIcon,
  malicious_update: PackageXmarkIcon,
  scam: MessageExclamationIcon,
};

/** THE story kind icon: its kind's library icon on the avatar's tile, in the theme's text colour. */
export function SecurityStoryIcon({ kind, size = 'sm' }: { kind: SecurityStoryKind; size?: AvatarSize }) {
  const Icon = SECURITY_STORY_KIND_ICON[kind];
  return (
    <Span
      role="img"
      aria-label={SECURITY_STORY_KIND_LABELS[kind]}
      size="inherit"
      className={cn(
        'flex shrink-0 items-center justify-center rounded-md border border-ods-border bg-ods-bg',
        AVATAR_SIZE[size],
      )}
    >
      <Icon className="h-3/5 w-3/5" />
    </Span>
  );
}
