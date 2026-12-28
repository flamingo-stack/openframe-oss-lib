import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { TagSearchInput, type TagSearchInputProps } from '../tag-search-input';

const TAGS = [
  { label: 'Acme Dental', value: 'a' },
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
