'use client';

import type { ReactNode } from 'react';
import { InteractiveSkeleton, TextLineSkeleton } from '../loading/unified-skeleton';
import { Button } from './button';

/** The pill's button size, read by the pill and by its loading box (`InteractiveSkeleton.Button size`). */
const FILTER_PILL_SIZE = 'small-legacy';
const FILTER_PILL_CLASS = 'text-h3 shrink-0 whitespace-nowrap';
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
}: {
  label?: string;
  count?: number | null;
  icon?: ReactNode;
  selected?: boolean;
  onClick?: () => void;
  loading?: boolean;
  box?: boolean;
}) {
  // loading-standard-ok(PROP_ONLY_SWITCH): the row reads the scope; its skeleton keeps stated options real pills
  if (box) return <InteractiveSkeleton.Button size={FILTER_PILL_SIZE} />;
  // loading-standard-ok(PROP_ONLY_SWITCH): the row reads the scope; its skeleton keeps stated options real pills
  if (loading)
    return <InteractiveSkeleton.Button size={FILTER_PILL_SIZE} data-loading-item data-testid="filter-pill-loading" />;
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
