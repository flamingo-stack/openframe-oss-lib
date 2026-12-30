'use client';

import type { ReactNode } from 'react';
import { InteractiveSkeleton, TextLineSkeleton } from '../loading/unified-skeleton';
import { Button } from './button';

/** The pill's button size, read by the pill and by its loading box (`InteractiveSkeleton.Button size`). */
const FILTER_PILL_SIZE = 'small-legacy';
const FILTER_PILL_CLASS = 'text-h3 shrink-0 whitespace-nowrap';
/**
 * The small pill (a page's own short filter, a choice inside a section): 32px high, its label at body-small
 * (`text-h6`, sentence case), so the filter never reads louder than the headings around it.
 */
const FILTER_PILL_SMALL_SIZE = 'compact';
const FILTER_PILL_SMALL_CLASS = 'h-8 shrink-0 whitespace-nowrap font-medium';
/** A pill's size: its button size and its classes, one row each. */
const FILTER_PILL_SIZES = {
  default: { size: FILTER_PILL_SIZE, className: FILTER_PILL_CLASS },
  small: { size: FILTER_PILL_SMALL_SIZE, className: FILTER_PILL_SMALL_CLASS },
} as const;
export type FilterPillSize = keyof typeof FILTER_PILL_SIZES;
/** A count's place in a pill while it is read: about three digits and the brackets. */
const FILTER_PILL_COUNT_SKELETON_CLASS = 'ml-1 inline-block w-8 align-middle';

/**
 * One option of a filter row (`FilterPillRow`): a push button, "Label (n)" with an optional icon. `loading` draws it
 * as a box of its size: a read option not here yet; `box` a plain box of its size (a row that states no options).
 */
export function FilterPill({
  label = '',
  count,
  icon,
  selected = false,
  onClick,
  loading = false,
  box = false,
  size = 'default',
  disabled = false,
}: {
  label?: string;
  count?: number | null;
  icon?: ReactNode;
  selected?: boolean;
  onClick?: () => void;
  loading?: boolean;
  box?: boolean;
  /** `small`: 32px, `text-h6` (a page's own short filter); `default`: the filter row's pill. */
  size?: FilterPillSize;
  /** Shown, reached by the keyboard and announced as unavailable, its state kept (a read-only form's answer). */
  disabled?: boolean;
}) {
  const pill = FILTER_PILL_SIZES[size];
  // loading-standard-ok(PROP_ONLY_SWITCH): FilterPillRow reads the scope and draws its skeleton with `box` pills
  if (box)
    return <InteractiveSkeleton.Button size={pill.size} className={size === 'small' ? pill.className : undefined} />;
  // loading-standard-ok(PROP_ONLY_SWITCH): FilterPillRow reads the scope and hands its switch down as `loading`
  if (loading)
    return (
      <InteractiveSkeleton.Button
        size={pill.size}
        className={size === 'small' ? pill.className : undefined}
        data-loading-item
        data-testid="filter-pill-loading"
      />
    );
  return (
    <Button
      type="button"
      variant={selected ? 'accent' : 'outline'}
      size={pill.size}
      onClick={disabled ? undefined : onClick}
      tabIndex={onClick || disabled ? undefined : -1}
      aria-disabled={disabled || undefined}
      aria-pressed={selected}
      leftIcon={icon}
      className={pill.className}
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
