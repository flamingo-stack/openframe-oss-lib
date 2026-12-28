import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { SideMenu } from '../side-menu';

const ITEMS = [
  { id: 'profile', label: 'Profile', href: '/profile', iconName: 'user' },
  { id: 'recap', label: 'Email & recap', href: '/profile/recap', iconName: 'email' },
];

describe('SideMenu', () => {
  it('is a named navigation of real links, the open page marked', () => {
    render(<SideMenu label="Profile" items={ITEMS} activeId="recap" />);
    expect(screen.getByRole('navigation', { name: 'Profile' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Profile' })).toHaveAttribute('href', '/profile');
    expect(screen.getByRole('link', { name: 'Profile' })).not.toHaveAttribute('aria-current');
    expect(screen.getByRole('link', { name: 'Email & recap' })).toHaveAttribute('aria-current', 'page');
  });

  it('draws an action as a button after the pages', () => {
    const onSelect = vi.fn();
    render(
      <SideMenu
        label="Profile"
        items={ITEMS}
        activeId="profile"
        actions={[{ id: 'sign-out', label: 'Sign out', onSelect }]}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(onSelect).toHaveBeenCalledTimes(1);
    expect(screen.getAllByRole('listitem')[2]).toHaveTextContent('Sign out');
  });

  it('does nothing while an action is disabled', () => {
    const onSelect = vi.fn();
    render(
      <SideMenu
        label="Profile"
        items={ITEMS}
        activeId="profile"
        actions={[{ id: 'sign-out', label: 'Sign out', onSelect, disabled: true }]}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(onSelect).not.toHaveBeenCalled();
  });

  it("brings the open page into view when it is past the row's edge, and leaves a row that fits alone", () => {
    // jsdom lays nothing out: the row is 300 wide and the open page ends at 420.
    const box = (right: number) => ({ right }) as DOMRect;
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (this: HTMLElement) {
      return box(this.getAttribute('aria-current') === 'page' ? 420 : 300);
    });
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(300);
    const width = vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(500);
    const scrolled = vi.spyOn(HTMLElement.prototype, 'scrollLeft', 'set');

    const { unmount } = render(<SideMenu label="Profile" items={ITEMS} activeId="recap" />);
    expect(scrolled).toHaveBeenCalledWith(120);
    unmount();

    scrolled.mockClear();
    width.mockReturnValue(300);
    render(<SideMenu label="Profile" items={ITEMS} activeId="recap" />);
    expect(scrolled).not.toHaveBeenCalled();
    vi.restoreAllMocks();
  });
});
