import { TEXT_LINES_MIN } from '../../styles/component-sizes';
import { cn } from '../../utils/cn';
import { SECTION_HEADING_CLASS } from '../layout/page-heading';

/** The layout of a list of records, read by the loaded list and by its loading form. */
export const ENTITY_LIST_GROUP_CLASS = 'flex flex-col gap-[var(--spacing-system-m)]';
export const ENTITY_LIST_ROWS_CLASS = 'flex flex-col';
/** A title keeps its room (two lines on a phone, one from `content-md`), so every page of the list is one height. */
export const ENTITY_LIST_TITLE_CLASS = cn(
  TEXT_LINES_MIN[2],
  'line-clamp-2 min-w-0 text-ods-text-primary transition-colors text-h4 content-md:line-clamp-1 content-md:min-h-[1lh]',
);

/** A group's heading: a section of the page, or a part of a section that has a title of its own. */
export const ENTITY_LIST_HEADING = {
  section: { tag: 'h2', className: SECTION_HEADING_CLASS },
  nested: { tag: 'h3', className: 'text-h5 text-ods-text-secondary' },
} as const;
export type EntityListHeading = keyof typeof ENTITY_LIST_HEADING;
