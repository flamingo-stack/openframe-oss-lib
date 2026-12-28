import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { SearchInput } from '../search-input';
import { TagSearchInput } from '../tag-search-input';

const NAMES = ['Acme Dental', 'A customer whose name is far longer than a phone screen', 'Contoso'];

const FIELDS = {
  TagSearchInput: () => (
    <TagSearchInput
      tags={NAMES.map(label => ({ label, value: label }))}
      searchValue=""
      onSearchChange={() => {}}
      onTagRemove={() => {}}
      limitTags={1}
    />
  ),
  SearchInput: () => (
    <SearchInput filterChips={NAMES.map(label => ({ label, id: label }))} onFilterRemove={() => {}} limitTags={1} />
  ),
};

/** jsdom lays nothing out: the field, its `+N` badge and the popup get their boxes here. */
function layOut({ fieldLeft, fieldWidth, badgeLeft, popupWidth }: Record<string, number>) {
  const isBadge = (el: Element) => el.textContent === '+2' && el.tagName === 'BUTTON';
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function rect(this: HTMLElement) {
    return new DOMRect(isBadge(this) ? badgeLeft : fieldLeft, 0, 0, 0);
  });
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(fieldWidth);
  vi.spyOn(HTMLElement.prototype, 'offsetWidth', 'get').mockImplementation(function width(this: HTMLElement) {
    return this.classList.contains('top-full') ? popupWidth : 0;
  });
}

function openPopup() {
  fireEvent.click(screen.getByText('+2'));
  return screen.getByRole('button', { name: 'Remove Contoso' }).closest<HTMLElement>('.top-full');
}

describe.each(Object.entries(FIELDS))('the popup of hidden tags in %s', (_, Field) => {
  afterEach(() => vi.restoreAllMocks());

  it('starts under its badge where there is room', () => {
    layOut({ fieldLeft: 100, fieldWidth: 900, badgeLeft: 340, popupWidth: 200 });
    render(<Field />);
    expect(openPopup()?.style.left).toBe('240px');
  });

  it("ends at the field's right edge where there is not", () => {
    layOut({ fieldLeft: 16, fieldWidth: 283, badgeLeft: 176, popupWidth: 220 });
    render(<Field />);
    expect(openPopup()?.style.left).toBe('63px');
  });

  it('takes the whole field for a name longer than it, and never more', () => {
    layOut({ fieldLeft: 16, fieldWidth: 283, badgeLeft: 176, popupWidth: 283 });
    render(<Field />);
    const popup = openPopup();
    expect(popup?.style.left).toBe('0px');
    expect(popup).toHaveClass('max-w-full');
  });
});
