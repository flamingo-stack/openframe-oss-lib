import { TEXT_LINES_MIN } from '../../styles/component-sizes';
import { cn } from '../../utils/cn';

/** The layout of what a person published, read by the loaded list and by its loading form. */
export const AUTHORED_GROUP_CLASS = 'flex flex-col gap-[var(--spacing-system-m)]';
export const AUTHORED_LIST_CLASS =
  'flex flex-col gap-[var(--spacing-system-xsf)] content-md:gap-[var(--spacing-system-lf)]';
/** A title keeps its room (two lines on a phone, one from `content-md`), so every page of the list is one height. */
export const AUTHORED_TITLE_CLASS = cn(
  TEXT_LINES_MIN[2],
  'line-clamp-2 min-w-0 text-ods-text-primary transition-colors text-h4 content-md:line-clamp-1 content-md:min-h-[1lh]',
);
