import type { HTMLAttributes, ReactNode } from 'react';
import { TEXT_LINES_MIN } from '../../styles/component-sizes';
import { cn } from '../../utils/cn';

/** The cover, the title, its date on the right, a line under them; on a phone the date goes under the title. */
const ROW_CLASS =
  'relative flex items-center gap-[var(--spacing-system-m)] border-b border-ods-border py-[var(--spacing-system-mf)]';
const TEXT_CLASS =
  'flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)] content-md:flex-row content-md:items-baseline content-md:justify-between content-md:gap-[var(--spacing-system-lf)]';
const DATE_CLASS = cn(TEXT_LINES_MIN[1], 'shrink-0 text-ods-text-secondary text-h6');

export interface AuthoredRowProps extends Omit<HTMLAttributes<HTMLLIElement>, 'title'> {
  /** The record's `AuthoredCover`. */
  cover: ReactNode;
  /** The row's title, in `AUTHORED_TITLE_CLASS`. */
  title: ReactNode;
  date?: ReactNode;
}

/** The box of one row of what a person published: a record's, its loading form's and a blank one's. */
export function AuthoredRow({ cover, title, date, className, ...props }: AuthoredRowProps) {
  return (
    <li {...props} className={cn(ROW_CLASS, className)}>
      {cover}
      <span className={TEXT_CLASS}>
        {title}
        <span className={DATE_CLASS}>{date}</span>
      </span>
    </li>
  );
}
