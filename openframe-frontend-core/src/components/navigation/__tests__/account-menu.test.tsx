import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ThemeProvider } from '../../providers/theme-provider';
import { LoadingScope } from '../../ui/loading-scope';
import { AccountAvatarButton } from '../account-avatar-button';
import { AccountMenu } from '../account-menu';
import { useThemeAccountItem } from '../use-theme-account-item';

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

  it('is the avatar alone and does not open while who is signed in is being read', () => {
    render(<AccountMenu loading items={[{ id: 'profile', label: 'Profile', href: '/profile' }]} />);
    const trigger = screen.getByRole('button', { name: 'Account', hidden: true });
    fireEvent.keyDown(trigger, { key: 'Enter' });
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
  });

  it('runs Sign out and closes', async () => {
    const { trigger, onSignOut } = renderMenu();
    fireEvent.keyDown(trigger, { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Sign out' }));
    expect(onSignOut).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
  });
});

describe('useThemeAccountItem', () => {
  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute('data-theme');
  });

  it('switches the theme from the menu, says which one, and names the way back', async () => {
    const onThemeChange = vi.fn();
    function Menu() {
      return <AccountMenu name="Ada Lovelace" items={[useThemeAccountItem(onThemeChange)]} />;
    }
    render(<Menu />, { wrapper: ThemeProvider });
    const trigger = screen.getByRole('button', { name: 'Account: Ada Lovelace' });

    fireEvent.keyDown(trigger, { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Switch to light mode' }));
    expect(document.documentElement).toHaveAttribute('data-theme', 'light');
    expect(onThemeChange).toHaveBeenCalledExactlyOnceWith('light');

    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    fireEvent.keyDown(trigger, { key: 'Enter' });
    expect(await screen.findByRole('menuitem', { name: 'Switch to dark mode' })).toBeInTheDocument();
  });
});

describe('AccountAvatarButton', () => {
  it('is a named link with no initials while the person is still being read', () => {
    render(<AccountAvatarButton href="/profile" />);
    const link = screen.getByRole('link', { name: 'Account' });
    expect(link).toHaveAttribute('href', '/profile');
    expect(link).toHaveTextContent('');
  });

  it('is its skeleton while loading, also with a name at hand, and in a loading scope', () => {
    const { rerender } = render(<AccountAvatarButton name="Ada Lovelace" loading />);
    expect(screen.getByRole('button', { name: 'Account' })).toHaveAttribute('aria-busy', 'true');
    expect(screen.queryByText('AL')).toBeNull();
    rerender(<AccountAvatarButton name="Ada Lovelace" />);
    expect(screen.getByRole('button', { name: 'Account: Ada Lovelace' })).toHaveTextContent('AL');
    rerender(
      <LoadingScope>
        <AccountAvatarButton name="Ada Lovelace" />
      </LoadingScope>,
    );
    expect(screen.queryByText('AL')).toBeNull();
  });
});
