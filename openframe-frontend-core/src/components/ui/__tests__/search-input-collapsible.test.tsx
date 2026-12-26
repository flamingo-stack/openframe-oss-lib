import { act, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { LoadingScope } from '../loading-scope';
import { type FilterChipData, SearchInput, type SearchInputProps } from '../search-input';

const TAG: FilterChipData = { id: 'backup', label: 'Backup', variant: 'tag' };
const magnifier = () => screen.queryByRole('button', { name: 'Search stories' });
const field = () => screen.getByRole('textbox');

/** A host that holds the text, beside something else to focus. */
function Bar({ text = '', ...props }: Partial<SearchInputProps> & { text?: string }) {
  const [value, setValue] = useState(text);
  return (
    <>
      <SearchInput collapsible placeholder="Search stories" value={value} onChange={setValue} {...props} />
      <button type="button">Elsewhere</button>
    </>
  );
}
/** Focus moves on, as a Tab or a click elsewhere moves it. */
const leave = () => act(() => screen.getByRole('button', { name: 'Elsewhere' }).focus());

describe('a collapsible search bar', () => {
  it('is its magnifier until it is used, and opens with the cursor in the field', () => {
    render(<Bar />);
    expect(magnifier()).toHaveAttribute('aria-expanded', 'false');
    fireEvent.click(magnifier() as HTMLElement);
    expect(field()).toHaveFocus();
    expect(magnifier()).not.toBeInTheDocument();
  });

  it('does not open for a keyboard passing by', () => {
    render(<Bar />);
    fireEvent.focus(magnifier() as HTMLElement);
    expect(magnifier()).toBeInTheDocument();
  });

  it('closes when focus leaves it empty, and stays open with text in it', () => {
    render(<Bar />);
    fireEvent.click(magnifier() as HTMLElement);
    leave();
    expect(magnifier()).toBeInTheDocument();
    fireEvent.click(magnifier() as HTMLElement);
    fireEvent.change(field(), { target: { value: 'printer' } });
    leave();
    expect(field()).not.toHaveFocus();
    expect(magnifier()).not.toBeInTheDocument();
  });

  it('stays open when only the window loses focus', () => {
    render(<Bar />);
    fireEvent.click(magnifier() as HTMLElement);
    fireEvent.blur(field());
    expect(magnifier()).not.toBeInTheDocument();
  });

  it('gives focus back to the magnifier on Escape', () => {
    render(<Bar />);
    fireEvent.click(magnifier() as HTMLElement);
    fireEvent.keyDown(field(), { key: 'Escape' });
    expect(magnifier()).toHaveFocus();
  });

  it('leaves Escape to what it is in where the field always shows', () => {
    const closes = vi.fn();
    render(
      <div onKeyDown={closes}>
        <Bar />
      </div>,
    );
    fireEvent.click(magnifier() as HTMLElement);
    // On a wide page the magnifier is not drawn, so it cannot take the focus.
    const focus = vi.spyOn(HTMLButtonElement.prototype, 'focus').mockImplementation(() => undefined);
    fireEvent.keyDown(field(), { key: 'Escape' });
    focus.mockRestore();
    expect(closes).toHaveBeenCalledTimes(1);
    expect(field()).toHaveFocus();
    expect(magnifier()).not.toBeInTheDocument();
  });

  it('is open from the start while a filter is on, and closes once it is taken off elsewhere', () => {
    const { rerender } = render(<Bar filterChips={[TAG]} />);
    expect(magnifier()).not.toBeInTheDocument();
    fireEvent.keyDown(field(), { key: 'Escape' });
    expect(magnifier()).not.toBeInTheDocument();
    rerender(<Bar filterChips={[]} />);
    expect(magnifier()).toBeInTheDocument();
  });

  it('cannot be opened while disabled', () => {
    render(<Bar disabled />);
    expect(magnifier()).toBeDisabled();
  });

  it('is never collapsed without the prop', () => {
    render(<Bar collapsible={false} />);
    expect(magnifier()).not.toBeInTheDocument();
  });

  // The loading form is the bar's own box, so nothing moves when the list has been read.
  it('is closed while its page loads, as it will be', () => {
    render(<Bar />, { wrapper: LoadingScope });
    expect(screen.getByRole('button', { name: 'Search stories', hidden: true })).toBeInTheDocument();
  });

  it('is open while its page loads with a filter on, the tag still being named', () => {
    render(<Bar filterChips={[{ ...TAG, loading: true }]} />, { wrapper: LoadingScope });
    expect(screen.queryByRole('button', { name: 'Search stories', hidden: true })).not.toBeInTheDocument();
    expect(screen.queryByText('Backup')).not.toBeInTheDocument();
  });
});
