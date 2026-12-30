import { expect, it } from 'vitest';
import { pageSizeAt } from '../search-params';

it.each([
  [null, 3, 12],
  [27, 1, 12],
  [27, 3, 3],
  [24, 2, 12],
  [1, 1, 1],
  [0, 1, 0],
  [5, 4, 0],
])('of %s rows, page %i holds %i', (total, page, rows) => {
  expect(pageSizeAt(total, page, 12)).toBe(rows);
});
