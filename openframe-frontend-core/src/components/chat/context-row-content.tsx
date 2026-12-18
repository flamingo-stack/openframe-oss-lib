'use client';

/** What every row of the chat's menus draws (`ContextMenuRow`, `ContextMenuActiveRow`), and the classes of its parts. */

import type { ReactNode } from 'react';
import { TextLineSkeleton } from '../loading/unified-skeleton';

export const CONTEXT_ICON_CLASS =
  'flex size-4 shrink-0 items-center justify-center text-ods-text-secondary md:size-6 [&_svg]:size-4 md:[&_svg]:size-6';
export const CONTEXT_LABEL_CLASS = 'flex-1 truncate text-h4 font-medium leading-6 text-ods-text-primary';
/** A row's second line: what it is, under its name. */
export const CONTEXT_DESCRIPTION_CLASS = 'truncate text-h6 text-ods-text-secondary';
/** What every row of a menu draws: its glyph, its name (a bar while its item is read), what it is, and its trailing edge. */
export function ContextRowContent({
  icon,
  label,
  description,
  trailing,
  loading,
}: {
  icon?: ReactNode;
  label: ReactNode;
  description?: ReactNode;
  trailing?: ReactNode;
  loading: boolean;
}) {
  const labelLine = (
    <span className={CONTEXT_LABEL_CLASS} title={typeof label === 'string' ? label : undefined}>
      {/* loading-standard-ok(PROP_ONLY_SWITCH): the row decides (`ContextMenuRow` reads the scope; a row with a label of its own stays real in one), this draws what it decided */}
      {loading ? <TextLineSkeleton type="inherit" as="span" className="w-1/2" /> : label}
    </span>
  );
  return (
    <>
      {icon != null && <span className={CONTEXT_ICON_CLASS}>{icon}</span>}
      {description != null && !loading ? (
        <span className="flex min-w-0 flex-1 flex-col">
          {labelLine}
          <span className={CONTEXT_DESCRIPTION_CLASS}>{description}</span>
        </span>
      ) : (
        labelLine
      )}
      {!loading && trailing}
    </>
  );
}
