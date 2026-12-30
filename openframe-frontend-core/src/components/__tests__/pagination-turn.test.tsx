import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { UnifiedPagination } from '../unified-pagination';

/** A list that reads each page: the pager is its skeleton until the page is answered. */
function List({ page = 1, loading = false }: { page?: number; loading?: boolean }) {
  return (
    <>
      <input aria-label="Search" />
      <UnifiedPagination currentPage={page} totalPages={9} onPageChange={() => {}} loading={loading} />
    </>
  );
}

const pressPageTwo = () => {
  const control = screen.getByRole('button', { name: 'Page 2' });
  control.focus();
  fireEvent.click(control);
};

describe('a turned page', () => {
  it('is said once it is there, and the keyboard is back on it', () => {
    const { rerender } = render(<List />);
    pressPageTwo();
    rerender(<List page={2} loading />);
    expect(document.body).toHaveFocus();
    expect(screen.queryByText('Page 2 of 9')).not.toBeInTheDocument();

    rerender(<List page={2} />);
    expect(screen.getByText('Page 2 of 9')).toHaveAttribute('aria-live', 'polite');
    expect(screen.getByRole('button', { name: 'Page 2' })).toHaveFocus();
  });

  it('leaves the focus where the person took it meanwhile', () => {
    const { rerender } = render(<List />);
    pressPageTwo();
    rerender(<List page={2} loading />);
    screen.getByLabelText('Search').focus();
    rerender(<List page={2} />);
    expect(screen.getByLabelText('Search')).toHaveFocus();
  });

  it('says nothing for a page nobody turned to', () => {
    const { rerender } = render(<List loading />);
    rerender(<List page={3} />);
    expect(screen.queryByText('Page 3 of 9')).not.toBeInTheDocument();
    expect(document.body).toHaveFocus();
  });
});
