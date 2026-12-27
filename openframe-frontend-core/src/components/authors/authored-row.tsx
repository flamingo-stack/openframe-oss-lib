import type { HTMLAttributes, ReactNode } from 'react';
import { TEXT_LINES_MIN } from '../../styles/component-sizes';
import { cn } from '../../utils/cn';

/** A title on the left, its date on the right, a line under both; on a phone the date goes under the title. */
const ROW_CLASS =
  'flex flex-col gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-mf)] content-md:flex-row content-md:items-baseline content-md:justify-between content-md:gap-[var(--spacing-system-lf)]';
const DATE_CLASS = cn(TEXT_LINES_MIN[1], 'shrink-0 text-ods-text-secondary text-h6');

export interface AuthoredRowProps extends Omit<HTMLAttributes<HTMLLIElement>, 'title'> {
  /** The row's title, in `AUTHORED_TITLE_CLASS`. */
  title: ReactNode;
  date?: ReactNode;
}

/** The box of one row of what a person published: a record's, its loading form's and a blank one's. */
export function AuthoredRow({ title, date, className, ...props }: AuthoredRowProps) {
  return (
    <li {...props} className={cn(ROW_CLASS, className)}>
      {title}
      <span className={DATE_CLASS}>{date}</span>
    </li>
  );
}
