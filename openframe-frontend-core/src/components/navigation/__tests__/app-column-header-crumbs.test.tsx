import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { AppColumnHeader } from '../app-column-header';

/** The cell the breadcrumbs (or the title) sit in: its start padding is where the first crumb starts. */
const titleCell = () => screen.getByTestId('column-header-title-cell');

/** A page column's header draws the page's breadcrumbs in place of a Back (CU-17tkuw6dnq7). */
describe('AppColumnHeader crumbs', () => {
  it('draws the breadcrumbs in place of the title and the Back', () => {
    render(
      <AppColumnHeader
        title="ignored"
        back={{ onClick: vi.fn() }}
        crumbs={{ parents: [{ label: 'Devices', href: '/devices' }], current: 'Printer' }}
        buttons={{ close: { onClick: vi.fn() } }}
      />,
    );
    expect(screen.queryByRole('button', { name: 'Back' })).toBeNull();
    expect(screen.queryByText('ignored')).toBeNull();
    expect(screen.getByRole('link', { name: 'Devices' })).toBeInTheDocument();
    expect(screen.getByRole('link', { current: 'page' })).toHaveTextContent('Printer');
    // The close cell is the first button now.
    expect(screen.getAllByRole('button')[0]).toBe(screen.getByRole('button', { name: 'Close' }));
  });

  it('starts the first crumb at 24px (16px on a phone), the same for a page with levels and one without', () => {
    const { rerender } = render(<AppColumnHeader crumbs={{ parents: [], current: 'Devices' }} />);
    const listCell = titleCell().className;
    expect(listCell).toContain('pl-[var(--spacing-system-lf)]');
    expect(listCell).toContain('max-md:pl-[var(--spacing-system-mf)]');
    rerender(<AppColumnHeader crumbs={{ parents: [{ label: 'Devices', href: '/devices' }], current: 'Printer' }} />);
    expect(titleCell().className).toBe(listCell);
  });

  it('puts the cell class on the layout and close cells (hidden where the column cannot split)', () => {
    render(
      <AppColumnHeader
        crumbs={{ parents: [], current: 'Devices' }}
        buttons={{
          layout: { action: 'fullscreen', onClick: vi.fn() },
          close: { onClick: vi.fn() },
          className: 'max-[911px]:hidden',
        }}
      />,
    );
    expect(screen.getByRole('button', { name: 'Full screen' }).className).toContain('max-[911px]:hidden');
    expect(screen.getByRole('button', { name: 'Close' }).className).toContain('max-[911px]:hidden');
  });

  it('changes nothing without crumbs: the title at 24px, the Back first', () => {
    render(<AppColumnHeader title="Chat" back={{ onClick: vi.fn() }} />);
    expect(screen.queryByRole('navigation')).toBeNull();
    expect(screen.getAllByRole('button')[0]).toBe(screen.getByRole('button', { name: 'Back' }));
    expect(titleCell()).toHaveTextContent('Chat');
    expect(titleCell().className).toContain('pl-[var(--spacing-system-lf)]');
    expect(titleCell().className).not.toContain('max-md:');
  });
});
