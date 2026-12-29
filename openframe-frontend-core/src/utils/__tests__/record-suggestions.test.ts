import { expect, it } from 'vitest';
import { GROUP_PAGE_SIZE } from '../content-ref-groups';
import { RELATED_OTHER_TYPES_COUNT, RELATED_SAME_TYPE_COUNT } from '../record-suggestions';

it('fits every suggested kind on one page, so a record page never shows a pager', () => {
  expect(Math.max(RELATED_SAME_TYPE_COUNT, RELATED_OTHER_TYPES_COUNT)).toBeLessThanOrEqual(GROUP_PAGE_SIZE);
});
