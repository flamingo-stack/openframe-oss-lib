import { expect, it } from 'vitest';
import { CONTENT_REF_GROUPS, GROUP_PAGE_SIZE } from '../content-ref-groups';
import { RECORD_RELATED_TYPES, RELATED_OTHER_TYPES_COUNT, RELATED_SAME_TYPE_COUNT } from '../record-suggestions';

it('fits every suggested kind on one page, so a record page never shows a pager', () => {
  expect(Math.max(RELATED_SAME_TYPE_COUNT, RELATED_OTHER_TYPES_COUNT)).toBeLessThanOrEqual(GROUP_PAGE_SIZE);
});

it('names only kinds a list has a heading for, none twice, so no page draws a nameless or a repeated group', () => {
  for (const kinds of Object.values(RECORD_RELATED_TYPES)) {
    expect(kinds.filter(kind => !CONTENT_REF_GROUPS[kind])).toEqual([]);
    expect(new Set(kinds).size).toBe(kinds.length);
  }
});
