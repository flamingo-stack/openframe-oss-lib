import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { AccountAvatarButton } from '../account-avatar-button';
import { AccountMenu } from '../account-menu';

describe('AccountMenu', () => {
  const renderMenu = () => {
    const onSignOut = vi.fn();
    render(
      <AccountMenu
        name="Ada Lovelace"
        email="ada@example.com"
        items={[
          { id: 'profile', label: 'Profile', href: '/profile' },
          { type: 'divider', id: 'end' },
          { id: 'sign-out', label: 'Sign out', onSelect: onSignOut },
        ]}
      />,
    );
    return { onSignOut, trigger: screen.getByRole('button', { name: 'Account: Ada Lovelace' }) };
  };

  it('shows the initials, and opens on the name, the email and the items', async () => {
    const { trigger } = renderMenu();
    expect(trigger).toHaveTextContent('AL');
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    // Radix opens a menu trigger on pointerdown or Enter; jsdom has no PointerEvent.
    fireEvent.keyDown(trigger, { key: 'Enter' });
    const menu = await screen.findByRole('menu');
    expect(menu).toHaveTextContent('Ada Lovelace');
    expect(menu).toHaveTextContent('ada@example.com');
    expect(screen.getByRole('menuitem', { name: 'Profile' })).toHaveAttribute('href', '/profile');
  });

  it('runs Sign out and closes', async () => {
    const { trigger, onSignOut } = renderMenu();
    fireEvent.keyDown(trigger, { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Sign out' }));
    expect(onSignOut).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
  });
});

describe('AccountAvatarButton', () => {
  it('is a named link with no initials while the person is still being read', () => {
    render(<AccountAvatarButton href="/profile" />);
    const link = screen.getByRole('link', { name: 'Account' });
    expect(link).toHaveAttribute('href', '/profile');
    expect(link).toHaveTextContent('');
  });
});
