import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { Autocomplete, type AutocompleteOption } from '../autocomplete';

/** The arrow at the field's right edge opens the list and closes it; the rest of the field only opens it. */

const LEVELS: AutocompleteOption[] = [
  { value: 'info', label: 'Info' },
  { value: 'warn', label: 'Warning' },
  { value: 'error', label: 'Error' },
];

const list = () => screen.queryByRole('listbox');
const arrow = () => screen.getByRole('button', { name: /options$/ });

/** A real click's order: the press can move the focus before the click is reported. */
const clickArrow = () => {
  const pressed = fireEvent.mouseDown(arrow());
  fireEvent.mouseUp(arrow());
  fireEvent.click(arrow());
  return { keepsFocus: !pressed };
};

describe('Autocomplete arrow', () => {
  it('opens the list, closes it on the second click and opens it again on the third', () => {
    render(<Autocomplete multiple options={LEVELS} value={[]} onChange={() => {}} />);

    clickArrow();
    expect(list()).toBeInTheDocument();
    expect(screen.getByRole('textbox')).toHaveFocus();

    expect(clickArrow().keepsFocus).toBe(true);
    expect(list()).not.toBeInTheDocument();
    expect(screen.getByRole('textbox')).toHaveFocus();

    clickArrow();
    expect(list()).toBeInTheDocument();
  });

  it('closes a list opened from the field, and names what the click does', () => {
    render(<Autocomplete options={LEVELS} value={null} onChange={() => {}} />);
    expect(arrow()).toHaveAccessibleName('Show options');

    fireEvent.click(screen.getByRole('textbox'));
    expect(arrow()).toHaveAccessibleName('Hide options');

    clickArrow();
    expect(list()).not.toBeInTheDocument();
  });

  it('drops the typed query on closing, as a click outside does', () => {
    const onSearchChange = vi.fn();
    render(<Autocomplete options={LEVELS} value={null} onChange={() => {}} onSearchChange={onSearchChange} />);
    fireEvent.change(screen.getByRole('textbox'), { target: { value: 'wa' } });

    clickArrow();
    expect(screen.getByRole<HTMLInputElement>('textbox').value).toBe('');
    expect(onSearchChange.mock.calls).toEqual([['wa'], ['']]);
  });

  it('still opens and closes with the pick limit reached, where there is no text field', () => {
    render(<Autocomplete multiple maxItems={1} options={LEVELS} value={['info']} onChange={() => {}} />);
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();

    clickArrow();
    expect(list()).toBeInTheDocument();
    clickArrow();
    expect(list()).not.toBeInTheDocument();
  });

  it('closes while the options load, with the spinner in its place', () => {
    render(<Autocomplete options={LEVELS} value={null} onChange={() => {}} onSearchChange={() => {}} loading />);
    clickArrow();
    expect(list()).toBeInTheDocument();
    clickArrow();
    expect(list()).not.toBeInTheDocument();
  });

  it('stays out of the tab order, is off with the field, and is absent without a chevron', () => {
    const { rerender } = render(<Autocomplete options={LEVELS} value={null} onChange={() => {}} disabled />);
    expect(arrow()).toBeDisabled();
    expect(arrow()).toHaveAttribute('tabindex', '-1');

    rerender(<Autocomplete options={LEVELS} value={null} onChange={() => {}} showChevron={false} />);
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });
});
