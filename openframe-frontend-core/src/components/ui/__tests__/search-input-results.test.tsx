import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { SearchInput, type SearchInputProps } from '../search-input';

const RESULTS = [
  { id: 'a', title: 'First', type: 'x' },
  { id: 'b', title: 'Second', type: 'y' },
  { id: 'c', title: 'Third', type: 'x' },
];
const field = () => screen.getByRole('textbox');
const draw = (props: Partial<SearchInputProps> = {}) =>
  render(
    <SearchInput
      placeholder="Search"
      value="se"
      onChange={() => undefined}
      results={RESULTS}
      showDropdown
      {...props}
    />,
  );

describe('the results of a search bar', () => {
  it.each([undefined, (r: { type?: string }) => r.type ?? ''])(
    'tell a screen reader which one the arrow keys are on',
    groupBy => {
      draw({ groupBy });
      expect(field()).toHaveAttribute('aria-autocomplete', 'list');
      expect(field()).toHaveAttribute('aria-controls', screen.getByRole('listbox').id);
      expect(field()).not.toHaveAttribute('aria-activedescendant');
      const options = screen.getAllByRole('option');
      expect(new Set(options.map(({ id }) => id).filter(Boolean)).size).toBe(options.length);
      for (const option of options) {
        fireEvent.keyDown(field(), { key: 'ArrowDown' });
        // The row a screen reader is told of.
        expect(field()).toHaveAttribute('aria-activedescendant', option.id);
        expect(option).toHaveAttribute('aria-selected', 'true');
      }
    },
  );

  it('are named only while they are there', () => {
    draw({ isLoading: true });
    fireEvent.keyDown(field(), { key: 'ArrowDown' });
    expect(field()).not.toHaveAttribute('aria-controls');
    expect(field()).not.toHaveAttribute('aria-activedescendant');
  });

  it('are not promised by a bar that offers none', () => {
    draw({ showDropdown: false });
    expect(field()).not.toHaveAttribute('aria-autocomplete');
  });
});
