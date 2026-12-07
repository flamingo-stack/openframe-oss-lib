'use client';

/**
 * THE filter row: a label with its filter icon, then push-button options, then an optional count line.
 *
 * ONE line at every width and in every state. The label and the count stay where they are; the options sit on one
 * line and scroll sideways INSIDE the row when they do not fit, faded at the edge they continue past. So the row is
 * the same height loading and loaded, whatever the labels and counts read, and a page never jumps when the options
 * or their counts change. The selected option is scrolled into view.
 */

import { Filter } from 'lucide-react';
import { useEffect, useRef, type ReactNode } from 'react';
import { InteractiveSkeleton, TextLineSkeleton } from '../loading/unified-skeleton';
import { Button } from './button';
import { useLoadingScope } from './loading-scope';

export interface FilterPillRowOption {
  value: string;
  label: string;
  /**
   * How many records the option holds, drawn as "Label (n)". `null` while it is read: the pill keeps the count's
   * place (a bar), so the pills do not widen when the counts land. Leave it out for a pill with no count.
   */
  count?: number | null;
  /** The option's icon, drawn before its label (a system's logo, a level's glyph). */
  icon?: ReactNode;
}

export interface FilterPillRowProps {
  /** Label shown next to the filter icon, e.g. "Section", "Platform". */
  label: string;
  /** The currently selected filter value. */
  selectedValue: string;
  /** Callback when a filter option is selected. */
  onValueChange: (value: string) => void;
  /** Available filter options. */
  options: FilterPillRowOption[];
  /** Optional count label at the row's end, e.g. "Showing 1-10 of 42 items". */
  countLabel?: string;
  /** The count is not known yet (its rows are loading): a bar in its place. */
  countLoading?: boolean;
  /**
   * The read options (facet values) are not here yet: the options passed (static ones such as "All") stay real,
   * followed by `skeletonOptionCount` option boxes.
   */
  optionsLoading?: boolean;
  /** How many read options the row draws while `optionsLoading`: the facet's known value count. */
  skeletonOptionCount?: number;
  /** Custom content in the options' place, scrolled like them. */
  children?: ReactNode;
  /** The whole row is read on the client and has not arrived: the row draws its skeleton, as in a loading scope. */
  loading?: boolean;
}

/** The row's shell, label, scrolling options and count line, read by the row and by its skeleton. */
const FILTER_ROW_CLASS = 'flex flex-nowrap items-center gap-3 rounded-lg border border-ods-border bg-ods-card p-4';
const FILTER_LABEL_CLASS = 'flex shrink-0 items-center gap-2';
/** The options' line: scrolls sideways inside the row, faded where it continues (the fade is the scroll's hint). */
const FILTER_OPTIONS_CLASS =
  'flex min-w-0 flex-1 flex-nowrap items-center gap-3 overflow-x-auto [scrollbar-width:thin] ' +
  '[mask-image:linear-gradient(90deg,transparent,black_var(--spacing-system-sf),black_calc(100%-var(--spacing-system-lf)),transparent)] ' +
  'px-[var(--spacing-system-sf)] -mx-[var(--spacing-system-sf)]';
const FILTER_COUNT_CLASS = 'ml-auto shrink-0 whitespace-nowrap text-ods-text-secondary text-h6';
/** The pill's button size, read by the pill and by its skeleton (`InteractiveSkeleton.Button size`). */
const FILTER_PILL_SIZE = 'small-legacy';
const FILTER_PILL_CLASS = 'text-h3 shrink-0 whitespace-nowrap';

function FilterPillRowFrame({
  label,
  children,
  count,
  inert,
  selectedValue,
}: {
  label: string;
  children: ReactNode;
  count?: ReactNode;
  inert?: boolean;
  /** The selected option's value: the line scrolls it into view when it changes. */
  selectedValue?: string;
}) {
  const optionsRef = useRef<HTMLDivElement>(null);
  // Bring the selected option into the line's view, by scrolling the line only (never the page).
  useEffect(() => {
    const line = optionsRef.current;
    const selected = line?.querySelector<HTMLElement>('[aria-pressed="true"]');
    if (!line || !selected) return;
    const start = selected.offsetLeft - line.offsetLeft;
    const end = start + selected.offsetWidth;
    if (start < line.scrollLeft) line.scrollLeft = start;
    else if (end > line.scrollLeft + line.clientWidth) line.scrollLeft = end - line.clientWidth;
  }, [selectedValue]);
  return (
    <div className={FILTER_ROW_CLASS} aria-hidden={inert || undefined} inert={inert || undefined}>
      <div className={FILTER_LABEL_CLASS}>
        <Filter className="h-4 w-4 text-ods-accent" />
        <span className="whitespace-nowrap text-ods-text-secondary text-h5">{label}</span>
      </div>
      <div ref={optionsRef} className={FILTER_OPTIONS_CLASS} role="group" aria-label={label}>
        {children}
      </div>
      {count}
    </div>
  );
}

/** A count's place in a pill while it is read: about three digits and the brackets. */
const FILTER_PILL_COUNT_SKELETON_CLASS = 'ml-1 inline-block w-8 align-middle';

function FilterPill({
  label,
  count,
  icon,
  selected,
  onClick,
}: {
  label: string;
  count?: number | null;
  icon?: ReactNode;
  selected: boolean;
  onClick?: () => void;
}) {
  return (
    <Button
      type="button"
      variant={selected ? 'accent' : 'outline'}
      size={FILTER_PILL_SIZE}
      onClick={onClick}
      tabIndex={onClick ? undefined : -1}
      aria-pressed={selected}
      leftIcon={icon}
      className={FILTER_PILL_CLASS}
    >
      {label}
      {count === null ? (
        <span className={FILTER_PILL_COUNT_SKELETON_CLASS}>
          <TextLineSkeleton type="inherit" />
        </span>
      ) : count !== undefined ? (
        ` (${count})`
      ) : null}
    </Button>
  );
}

function FilterCount({ label, loading }: { label?: string; loading: boolean }) {
  if (label === undefined) return null;
  return loading ? (
    <div className={FILTER_COUNT_CLASS}>
      <TextLineSkeleton type="h6" className="w-40" />
    </div>
  ) : (
    <div className={FILTER_COUNT_CLASS}>{label}</div>
  );
}

export function FilterPillRow({
  label,
  selectedValue,
  onValueChange,
  options,
  countLabel,
  countLoading = false,
  optionsLoading = false,
  skeletonOptionCount = 0,
  children,
  loading = false,
}: FilterPillRowProps) {
  const scope = useLoadingScope();
  // In a page's loading state the row is its skeleton: options the page states are its own words (drawn for
  // real), read ones arrive empty (boxes), and a count label is read data (a bar).
  if ((scope || loading) && !children) {
    return (
      <FilterPillRowSkeleton
        label={label}
        options={options.length > 0 ? options : undefined}
        pills={skeletonOptionCount || undefined}
        extraPills={skeletonOptionCount}
        count={countLabel !== undefined}
      />
    );
  }
  return (
    <FilterPillRowFrame
      label={label}
      selectedValue={selectedValue}
      count={<FilterCount label={countLabel} loading={countLoading} />}
    >
      {children ||
        options.map(opt => (
          <FilterPill
            key={opt.value}
            label={opt.label}
            count={opt.count}
            icon={opt.icon}
            selected={selectedValue === opt.value}
            onClick={() => onValueChange(opt.value)}
          />
        ))}
      {!children &&
        optionsLoading &&
        Array.from({ length: skeletonOptionCount }, (_, i) => (
          <InteractiveSkeleton.Button
            key={`loading-${i}`}
            size={FILTER_PILL_SIZE}
            data-loading-item
            data-testid="filter-pill-loading"
          />
        ))}
    </FilterPillRowFrame>
  );
}

/** Pill boxes a loading row draws when the page states no options: a typical facet. */
const FILTER_PILL_ROW_SKELETON_PILLS = 5;

/**
 * The loading state of a SERVED pill row (facets that arrive with the data): the same row shell, its label real,
 * the `options` it states as real pills, else `pills` boxes of a pill's size, so the filters never pop in under the
 * content. With `count` the count line is a bar.
 */
function FilterPillRowSkeleton({
  label,
  options,
  pills = FILTER_PILL_ROW_SKELETON_PILLS,
  extraPills = 0,
  count = false,
}: {
  label: string;
  /** Options the page states itself: real pills in place of the boxes (a count, read data, is its bar). */
  options?: FilterPillRowOption[];
  pills?: number;
  /** Boxes after the stated options: the read options not here yet (`skeletonOptionCount`). */
  extraPills?: number;
  count?: boolean;
}) {
  return (
    <FilterPillRowFrame label={label} inert count={count ? <FilterCount label="" loading /> : undefined}>
      {options
        ? options.map(option => (
            <FilterPill
              key={option.value}
              label={option.label}
              icon={option.icon}
              count={option.count === undefined ? undefined : null}
              selected={false}
            />
          ))
        : Array.from({ length: pills }, (_, i) => <InteractiveSkeleton.Button key={i} size={FILTER_PILL_SIZE} />)}
      {options &&
        Array.from({ length: extraPills }, (_, i) => (
          <InteractiveSkeleton.Button
            key={`loading-${i}`}
            size={FILTER_PILL_SIZE}
            data-loading-item
            data-testid="filter-pill-loading"
          />
        ))}
    </FilterPillRowFrame>
  );
}
