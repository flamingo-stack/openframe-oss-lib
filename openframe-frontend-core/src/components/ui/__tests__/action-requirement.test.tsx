import { fireEvent, render, screen, within } from '@testing-library/react';
import { beforeAll, describe, expect, it, vi } from 'vitest';
import { applyItemRequirement, unmetRequirement } from '../action-requirement';
import { ActionsMenu, type ActionsMenuItem } from '../actions-menu';
import { loadActionsMenuDropdown } from '../actions-menu-on-demand';
import { PageActions } from '../page-actions';

const NEEDS_MANAGE = { met: false, reason: 'Needs Manage on Devices' };
const MET = { met: true, reason: 'Needs Manage on Devices' };

beforeAll(async () => {
  await loadActionsMenuDropdown();
});

describe('unmetRequirement', () => {
  it('answers the first unmet requirement, nearest first', () => {
    const other = { met: false, reason: 'Needs Manage on Tickets' };
    expect(unmetRequirement(undefined, other, NEEDS_MANAGE)).toBe(other);
    expect(unmetRequirement(MET, undefined)).toBeUndefined();
    expect(unmetRequirement()).toBeUndefined();
  });
});

describe('applyItemRequirement', () => {
  it('leaves a row whose requirements are met untouched', () => {
    const item: ActionsMenuItem = { id: 'edit', label: 'Edit', requires: MET, submenu: [{ id: 'a', label: 'A' }] };
    expect(applyItemRequirement(item, MET)).toBe(item);
  });

  it('disables an unmet row and puts the reason in its secondary line', () => {
    const item: ActionsMenuItem = { id: 'edit', label: 'Edit', description: 'Change the name' };
    expect(applyItemRequirement(item, NEEDS_MANAGE)).toEqual({
      id: 'edit',
      label: 'Edit',
      description: 'Needs Manage on Devices',
      disabled: true,
    });
  });

  it("passes an unmet row's requirement to its submenu", () => {
    const item: ActionsMenuItem = {
      id: 'move',
      label: 'Move',
      requires: NEEDS_MANAGE,
      submenu: [{ id: 'a', label: 'A' }],
    };
    expect(applyItemRequirement(item).submenu?.[0]).toMatchObject({ disabled: true, description: NEEDS_MANAGE.reason });
  });

  it("disables an unmet row's second target too: opening it in a new tab is the same action", () => {
    const item: ActionsMenuItem = {
      id: 'edit',
      label: 'Edit',
      requires: NEEDS_MANAGE,
      iconAction: { icon: null, 'aria-label': 'Edit in a new tab', href: '/edit', openInNewTab: true },
    };
    expect(applyItemRequirement(item).iconAction).toMatchObject({ disabled: true, href: '/edit' });
    expect(applyItemRequirement({ ...item, requires: MET }).iconAction?.disabled).toBeUndefined();
  });

  it('applies a submenu row its own requirement under a met parent', () => {
    const item: ActionsMenuItem = {
      id: 'move',
      label: 'Move',
      submenu: [{ id: 'a', label: 'A', requires: NEEDS_MANAGE }],
    };
    const applied = applyItemRequirement(item);
    expect(applied).not.toBe(item);
    expect(applied.submenu?.[0]).toMatchObject({ disabled: true });
  });
});

describe('ActionsMenu requires', () => {
  it("draws every row of a group whose requirement is unmet disabled, with the reason, and doesn't run it", () => {
    const onEdit = vi.fn();
    render(
      <ActionsMenu
        groups={[
          { items: [{ id: 'open', label: 'Open' }] },
          { requires: NEEDS_MANAGE, items: [{ id: 'edit', label: 'Edit', onClick: onEdit }] },
        ]}
      />,
    );
    const edit = screen.getByRole('menuitem', { name: /Edit/ });
    expect(edit).toHaveAttribute('aria-disabled', 'true');
    expect(within(edit).getByText('Needs Manage on Devices')).toBeInTheDocument();
    fireEvent.click(edit);
    expect(onEdit).not.toHaveBeenCalled();
    expect(screen.getByRole('menuitem', { name: 'Open' })).not.toHaveAttribute('aria-disabled', 'true');
  });

  it('draws a group whose requirement is met as without it', () => {
    render(<ActionsMenu groups={[{ requires: MET, items: [{ id: 'edit', label: 'Edit' }] }]} />);
    const edit = screen.getByRole('menuitem', { name: 'Edit' });
    expect(edit).not.toHaveAttribute('aria-disabled', 'true');
    expect(screen.queryByText('Needs Manage on Devices')).not.toBeInTheDocument();
  });
});

describe('PageActions requires', () => {
  it('draws an unmet action disabled, its reason in a tooltip over it', async () => {
    const onAdd = vi.fn();
    render(
      <PageActions
        variant="primary-buttons"
        actions={[{ label: 'Add Device', onClick: onAdd, requires: NEEDS_MANAGE }]}
      />,
    );
    const buttons = screen.getAllByRole('button', { name: 'Add Device' });
    for (const button of buttons) expect(button).toBeDisabled();
    // A disabled button takes no pointer and no focus in a browser, so it is not the tooltip's trigger (Radix marks its
    // trigger with `data-state`): a focusable box around it is.
    expect(buttons[0]).not.toHaveAttribute('data-state');
    fireEvent.pointerMove(buttons[0], { pointerType: 'mouse' });
    expect((await screen.findAllByText('Needs Manage on Devices')).length).toBeGreaterThan(0);
    fireEvent.click(buttons[0]);
    expect(onAdd).not.toHaveBeenCalled();
  });

  it('names the tab stop around an unmet action after it, an icon-only one by its accessible name', () => {
    render(
      <PageActions
        variant="primary-buttons"
        actions={[
          { label: 'Add Device', onClick: () => {}, requires: NEEDS_MANAGE },
          { ariaLabel: 'Archive device', icon: <svg />, onClick: () => {}, requires: NEEDS_MANAGE },
        ]}
      />,
    );
    for (const name of ['Add Device', 'Archive device']) {
      const [box] = screen.getAllByRole('group', { name });
      expect(box).toHaveAttribute('tabindex', '0');
      expect(within(box).getByRole('button', { name })).toBeDisabled();
    }
  });

  it('draws a met action as without it', () => {
    render(
      <PageActions variant="primary-buttons" actions={[{ label: 'Add Device', onClick: () => {}, requires: MET }]} />,
    );
    for (const button of screen.getAllByRole('button', { name: 'Add Device' })) expect(button).toBeEnabled();
    expect(screen.queryByRole('group', { name: 'Add Device' })).not.toBeInTheDocument();
    expect(screen.queryByText('Needs Manage on Devices')).not.toBeInTheDocument();
  });

  it("keeps a met action's own tooltip on the button, with no tab stop around it", () => {
    render(
      <PageActions
        variant="primary-buttons"
        actions={[{ label: 'Add Device', tooltip: 'Install the agent', onClick: () => {}, requires: MET }]}
      />,
    );
    expect(screen.getAllByRole('button', { name: 'Add Device' })[0]).toHaveAttribute('data-state');
    expect(screen.queryByRole('group', { name: 'Add Device' })).not.toBeInTheDocument();
  });

  it('disables the unmet action in the mobile "..." menu, with the reason', () => {
    render(
      <PageActions
        variant="icon-buttons"
        actions={[
          { label: 'Archive', variant: 'outline', onClick: () => {} },
          { label: 'Add Device', onClick: () => {}, requires: NEEDS_MANAGE },
        ]}
      />,
    );
    const triggers = screen.getAllByLabelText('More actions');
    fireEvent.pointerDown(triggers[triggers.length - 1], { button: 0, pointerType: 'mouse' });
    const row = screen.getByRole('menuitem', { name: /Add Device/ });
    expect(row).toHaveAttribute('aria-disabled', 'true');
    expect(within(row).getByText('Needs Manage on Devices')).toBeInTheDocument();
  });
});
