'use client';

import { Filter } from 'lucide-react';
import type { ReactNode } from 'react';
import { useScrollSelectedIntoView } from '../../hooks/ui/use-scroll-selected-into-view';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { InfoHint } from './info-hint';
import { Span } from './typography';

/** The row's shell: one line holding the label, the options and the count. */
const FILTER_ROW_CLASS = 'flex flex-nowrap items-center gap-3 rounded-lg border border-ods-border bg-ods-card p-4';
/** The row's shell around custom content: the content lays itself out, wrapping when it needs to. */
const FILTER_ROW_CUSTOM_CLASS = 'flex flex-wrap items-center gap-3 rounded-lg border border-ods-border bg-ods-card p-4';
const FILTER_LABEL_CLASS = 'flex shrink-0 items-center gap-2';
/** A bare row: the same line with no frame of its own (a page whose list is already framed card by card). */
const FILTER_ROW_BARE_CLASS = 'flex flex-nowrap items-center gap-3';
/** The options' line: scrolls sideways inside the row, faded where it continues (the fade is the scroll's hint). */
const FILTER_OPTIONS_CLASS =
  'flex min-w-0 flex-1 flex-nowrap items-center gap-3 overflow-x-auto [scrollbar-width:thin] ' +
  '[mask-image:linear-gradient(90deg,transparent,black_var(--spacing-system-sf),black_calc(100%-var(--spacing-system-lf)),transparent)] ' +
  'px-[var(--spacing-system-sf)] -mx-[var(--spacing-system-sf)]';

const FILTER_COUNT_CLASS = 'ml-auto shrink-0 whitespace-nowrap text-ods-text-secondary text-h6';

/** The count line at the row's end ("Showing 1-10 of 42"), a bar while it is read. */
function FilterCount({ label, loading }: { label: string; loading: boolean }) {
  // loading-standard-ok(PROP_ONLY_SWITCH): FilterPillRow reads the scope and hands its switch down as `count.loading`
  return <div className={FILTER_COUNT_CLASS}>{loading ? <TextLineSkeleton type="h6" className="w-40" /> : label}</div>;
}

/**
 * A filter row's frame: the label with its filter icon, then the options on ONE line that scrolls sideways inside the
 * row (the selected option kept in view), then the count. With `custom`, the content is the caller's own (a select, a
 * date range): it is placed in the row as it is, never clipped into the scrolling line.
 */
export function FilterPillRowFrame({
  label,
  children,
  count,
  inert,
  selectedValue,
  custom = false,
  bare = false,
  labelHint,
}: {
  label: string;
  children: ReactNode;
  /** The count line at the row's end; none without it. */
  count?: { label: string; loading: boolean };
  inert?: boolean;
  /** The selected option's value: the line scrolls it into view when it changes. */
  selectedValue?: string;
  custom?: boolean;
  /** No frame of its own: the row sits on the page (never with `custom`). */
  bare?: boolean;
  /** What the options mean, an `InfoHint` beside the label. */
  labelHint?: ReactNode;
}) {
  const optionsRef = useScrollSelectedIntoView(selectedValue);
  return (
    <div
      className={custom ? FILTER_ROW_CUSTOM_CLASS : bare ? FILTER_ROW_BARE_CLASS : FILTER_ROW_CLASS}
      aria-hidden={inert || undefined}
      inert={inert || undefined}
    >
      <div className={FILTER_LABEL_CLASS}>
        <Filter className="h-4 w-4 text-ods-accent" />
        <Span size="h5" tone="secondary" className="whitespace-nowrap">
          {label}
        </Span>
        {labelHint && <InfoHint label={`What ${label.toLowerCase()} means`}>{labelHint}</InfoHint>}
      </div>
      {custom ? (
        children
      ) : (
        <div ref={optionsRef} className={FILTER_OPTIONS_CLASS} role="group" aria-label={label}>
          {children}
        </div>
      )}
      {count ? <FilterCount label={count.label} loading={count.loading} /> : null}
    </div>
  );
}
