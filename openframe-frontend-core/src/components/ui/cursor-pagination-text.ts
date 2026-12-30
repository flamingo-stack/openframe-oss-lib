/** The info line of a paged list: the range when the page's position is known, the count otherwise. */
export function cursorPaginationText({
  currentCount,
  totalCount,
  hasNextPage,
  itemName,
  rangeStart,
}: {
  currentCount?: number;
  totalCount?: number | null;
  hasNextPage?: boolean;
  itemName: string;
  /**
   * 1-based position of the page's first row: "21–40 of 340 devices" ("21–40 devices" with no total). Without it, the
   * count ("Showing 20 of 340 devices").
   */
  rangeStart?: number;
}): string | null {
  if (!currentCount) return null;
  if (rangeStart !== undefined && rangeStart > 0) {
    const range = `${rangeStart}–${rangeStart + currentCount - 1}`;
    return totalCount ? `${range} of ${totalCount} ${itemName}` : `${range} ${itemName}`;
  }
  if (totalCount) return `Showing ${currentCount} of ${totalCount} ${itemName}`;
  if (hasNextPage) return `Showing ${currentCount}+ ${itemName}`;
  return `Showing ${currentCount} ${itemName}`;
}
