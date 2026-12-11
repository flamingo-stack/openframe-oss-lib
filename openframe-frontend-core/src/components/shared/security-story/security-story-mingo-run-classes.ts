/** The boxes of Mingo's window header (`SecurityStoryMingoRunBody`), shared by its loaded and loading forms. */
/** The header's first line: the small button's height (`Button size="small"`), so the avatar, the name and the toggle share one centre. */
export const FIRST_LINE_CLASS = 'flex h-6 shrink-0 items-center md:h-8';

/**
 * The story's slug under the first line: one line of the mono family at the badge scale (smaller than the command
 * beside Mingo's name), cut with an ellipsis, whole in its tooltip. Its line box is the same loading and loaded.
 */
export const SLUG_CLASS = 'block truncate font-mono text-badge text-ods-text-secondary';

export const HEADER_CLASS =
  'flex shrink-0 items-start gap-[var(--spacing-system-sf)] border-b border-ods-border px-[var(--spacing-system-mf)] py-[var(--spacing-system-sf)]';
