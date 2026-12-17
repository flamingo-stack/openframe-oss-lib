import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { ActionsMenu, ActionsMenuDropdown, type ActionsMenuItem } from '../actions-menu';

/** A link row first, then a plain row: the order of a menu like the account popover's. */
const items = (onLog = vi.fn()): ActionsMenuItem[] => [
  { id: 'settings', label: 'Settings', href: '/settings' },
  { id: 'log', label: 'Log activity', onClick: onLog },
];

async function openByKeyboard() {
  const trigger = screen.getByRole('button', { name: 'Account actions' });
  trigger.focus();
  fireEvent.keyDown(trigger, { key: 'Enter' });
  await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Settings' })).toHaveFocus());
}

describe('ActionsMenu link rows from the keyboard (CU-17tkuw6fm0v)', () => {
  it('makes a link row of an open dropdown one of its menu items, still a link', async () => {
    render(<ActionsMenuDropdown triggerAriaLabel="Account actions" groups={[{ items: items() }]} />);
    await openByKeyboard();
    const settings = screen.getByRole('menuitem', { name: 'Settings' });
    expect(settings.tagName).toBe('A');
    expect(settings).toHaveAttribute('href', '/settings');
  });

  it('moves between a link row and a plain row with the arrows', async () => {
    render(<ActionsMenuDropdown triggerAriaLabel="Account actions" groups={[{ items: items() }]} />);
    await openByKeyboard();
    fireEvent.keyDown(screen.getByRole('menuitem', { name: 'Settings' }), { key: 'ArrowDown' });
    expect(screen.getByRole('menuitem', { name: 'Log activity' })).toHaveFocus();
    fireEvent.keyDown(screen.getByRole('menuitem', { name: 'Log activity' }), { key: 'ArrowDown' });
    expect(screen.getByRole('menuitem', { name: 'Settings' })).toHaveFocus();
  });

  it('clicks a link row on Space, as a plain row is activated', async () => {
    const onClick = vi.fn();
    const linked: ActionsMenuItem[] = [{ id: 'settings', label: 'Settings', href: '/settings', onClick }];
    render(<ActionsMenuDropdown triggerAriaLabel="Account actions" groups={[{ items: linked }]} />);
    await openByKeyboard();
    fireEvent.keyDown(screen.getByRole('menuitem', { name: 'Settings' }), { key: ' ' });
    expect(onClick).toHaveBeenCalledOnce();
    await waitFor(() => expect(screen.queryByRole('menu')).toBeNull());
  });

  it('keeps a link row a plain link in a menu drawn on its own (no dropdown, no menu keys)', () => {
    render(<ActionsMenu groups={[{ items: items() }]} />);
    expect(screen.getByRole('link', { name: 'Settings' })).toHaveAttribute('href', '/settings');
    expect(screen.queryByRole('menuitem', { name: 'Settings' })).toBeNull();
  });
});
