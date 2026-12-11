'use client';

/**
 * THE filter row: a label with its filter icon, then push-button options, then an optional count line.
 *
 * ONE line at every width and in every state. The label and the count stay where they are; the options sit on one
 * line and scroll sideways INSIDE the row when they do not fit, faded at the edge they continue past. So the row is
 * the same height loading and loaded, whatever the labels and counts read, and a page never jumps when the options
 * or their counts change. The selected option is scrolled into view.
 */

import type { ReactNode } from 'react';
import { FilterPill, type FilterPillSize } from './filter-pill';
import { FilterPillRowFrame } from './filter-pill-row-frame';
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

/** How a filter row looks, beyond its default framed row of default pills. */
export interface FilterPillRowAppearance {
  /** No frame of its own: the row sits on the page (a list framed card by card). */
  bare?: boolean;
  /** What the options mean, as a hint beside the label (a legend the row would otherwise need below the list). */
  labelHint?: ReactNode;
  /** `small`: 32px pills at `text-h6` (a page's own short filter, beside headings it must not outshout). */
  size?: FilterPillSize;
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
  /** Custom content in the options' place (a select, a date range): placed in the row as it is, never scrolled. */
  children?: ReactNode;
  /** The whole row is read on the client and has not arrived: the row draws its skeleton, as in a loading scope. */
  loading?: boolean;
  /** How the row looks: no frame (`bare`), a hint beside the label (`labelHint`), smaller pills (`size`). */
  appearance?: FilterPillRowAppearance;
}

/** The read options not here yet: `count` pills in their loading form, the one place they are drawn. */
const LoadingPills = ({ count, size }: { count: number; size?: FilterPillSize }) => (
  <>
    {Array.from({ length: count }, (_, i) => (
      <FilterPill key={`loading-${i}`} loading size={size} />
    ))}
  </>
);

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
  appearance = {},
}: FilterPillRowProps) {
  const { bare = false, labelHint, size } = appearance;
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
        appearance={appearance}
      />
    );
  }
  return (
    <FilterPillRowFrame
      label={label}
      selectedValue={selectedValue}
      custom={!!children}
      bare={bare}
      labelHint={labelHint}
      count={countLabel === undefined ? undefined : { label: countLabel, loading: countLoading }}
    >
      {children ||
        options.map(opt => (
          <FilterPill
            key={opt.value}
            label={opt.label}
            count={opt.count}
            icon={opt.icon}
            size={size}
            selected={selectedValue === opt.value}
            onClick={() => onValueChange(opt.value)}
          />
        ))}
      {!children && optionsLoading && <LoadingPills count={skeletonOptionCount} size={size} />}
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
  appearance: { bare = false, labelHint, size } = {},
}: {
  label: string;
  /** Options the page states itself: real pills in place of the boxes (a count, read data, is its bar). */
  options?: FilterPillRowOption[];
  pills?: number;
  /** Boxes after the stated options: the read options not here yet (`skeletonOptionCount`). */
  extraPills?: number;
  count?: boolean;
  appearance?: FilterPillRowAppearance;
}) {
  return (
    <FilterPillRowFrame
      label={label}
      inert
      bare={bare}
      labelHint={labelHint}
      count={count ? { label: '', loading: true } : undefined}
    >
      {options
        ? options.map(option => (
            <FilterPill
              key={option.value}
              label={option.label}
              icon={option.icon}
              size={size}
              count={option.count === undefined ? undefined : null}
              selected={false}
            />
          ))
        : Array.from({ length: pills }, (_, i) => <FilterPill key={i} box size={size} />)}
      {options && <LoadingPills count={extraPills} size={size} />}
    </FilterPillRowFrame>
  );
}
