import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { TagSearchInput, type TagSearchInputProps } from '../tag-search-input';

const TAGS = [
  { label: 'Acme Dental', value: 'a' },
  { label: 'A customer whose name is far longer than a phone screen', value: 'b' },
  { label: 'Contoso', value: 'c' },
];

function Box(props: Partial<TagSearchInputProps>) {
  return (
    <TagSearchInput
      tags={TAGS}
      searchValue=""
      onSearchChange={() => {}}
      onTagRemove={() => {}}
      placeholder="Search for Log"
      limitTags={1}
      {...props}
    />
  );
}

describe('TagSearchInput for assistive tech', () => {
  it('keeps the given name, with and without tags', () => {
    const { rerender } = render(<Box tags={[]} aria-label="Search device logs" />);
    expect(screen.getByRole('textbox')).toHaveAccessibleName('Search device logs');
    rerender(<Box aria-label="Search device logs" />);
    expect(screen.getByRole('textbox')).toHaveAccessibleName('Search device logs');
  });

  it("ties the page's error to the field", () => {
    render(
      <>
        <Box aria-invalid aria-describedby="search-error" />
        <p id="search-error">Close the quote</p>
      </>,
    );
    expect(screen.getByRole('textbox')).toBeInvalid();
    expect(screen.getByRole('textbox')).toHaveAccessibleDescription('Close the quote');
  });

  it('writes none of the attributes for a caller that passes none', () => {
    render(<Box />);
    const written = screen.getByRole('textbox').getAttributeNames();
    expect(written.filter(name => name.startsWith('aria-'))).toEqual([]);
  });
});

/** jsdom lays nothing out: the field, its `+N` badge and the popup get their boxes here. */
function layOut({ fieldLeft, fieldWidth, badgeLeft, popupWidth }: Record<string, number>) {
  const isPopup = (el: Element) => el.classList.contains('top-full');
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function rect(this: HTMLElement) {
    return new DOMRect(this.hasAttribute('aria-expanded') ? badgeLeft : fieldLeft, 0, 0, 0);
  });
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(fieldWidth);
  vi.spyOn(HTMLElement.prototype, 'offsetWidth', 'get').mockImplementation(function width(this: HTMLElement) {
    return isPopup(this) ? popupWidth : 0;
  });
}

function openPopup() {
  fireEvent.click(screen.getByRole('button', { name: '+2' }));
  return screen.getByRole('button', { name: 'Remove Contoso' }).closest<HTMLElement>('.top-full');
}

describe('the popup of hidden tags', () => {
  afterEach(() => vi.restoreAllMocks());

  it('starts under its badge where there is room', () => {
    layOut({ fieldLeft: 100, fieldWidth: 900, badgeLeft: 340, popupWidth: 200 });
    render(<Box />);
    expect(openPopup()?.style.left).toBe('240px');
  });

  it("ends at the field's right edge where there is not", () => {
    layOut({ fieldLeft: 16, fieldWidth: 283, badgeLeft: 176, popupWidth: 220 });
    render(<Box />);
    expect(openPopup()?.style.left).toBe('63px');
  });

  it('takes the whole field for a name longer than it, and never more', () => {
    layOut({ fieldLeft: 16, fieldWidth: 283, badgeLeft: 176, popupWidth: 283 });
    render(<Box />);
    const popup = openPopup();
    expect(popup?.style.left).toBe('0px');
    expect(popup).toHaveClass('max-w-full');
  });
});
