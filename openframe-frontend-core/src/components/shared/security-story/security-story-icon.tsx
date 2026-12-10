import { AVATAR_SIZE, type AvatarSize } from '../../../styles/component-sizes';
import { cn } from '../../../utils/cn';
import { SecurityStoryIconDrawing } from './security-story-icon-drawing';

/** THE story icon: its line paths on the avatar's tile, in the theme's text colour. */
export function SecurityStoryIcon({
  paths,
  size = 'sm',
  label,
}: {
  paths: readonly string[];
  size?: AvatarSize;
  label?: string;
}) {
  return (
    <span
      role={label ? 'img' : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
      className={cn(
        'flex shrink-0 items-center justify-center rounded-md border border-ods-border bg-ods-bg text-ods-text-primary',
        AVATAR_SIZE[size],
      )}
    >
      <SecurityStoryIconDrawing paths={paths} className="h-3/5 w-3/5" />
    </span>
  );
}
