'use client';

import { FilterCheckboxItem } from './filter-checkbox-item';
import { LOADING_NOOP, LoadingItems } from './loading-scope';

/** Options each loading group draws: a typical three (a facet's option count is the data's). */
const FILTER_MODAL_SKELETON_OPTIONS = 3;

/**
 * A filter group's loading rows (`FilterModal`): the option rows themselves, blank. A group whose options are read
 * draws them, and so does the whole sheet while it loads.
 */
export function FilterGroupLoadingRows() {
  return (
    <LoadingItems count={FILTER_MODAL_SKELETON_OPTIONS}>
      {() => <FilterCheckboxItem data-loading-item label="" count={0} checked={false} onChange={LOADING_NOOP} />}
    </LoadingItems>
  );
}
