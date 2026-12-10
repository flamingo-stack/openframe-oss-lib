import { fireEvent, render, screen, within } from '@testing-library/react';
import { useEffect } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { AppLayoutDrawerContainerContext } from '../../../navigation/app-layout-context';
import { NotificationDrawer } from '../notification-drawer';
import { NotificationsProvider, useNotifications } from '../notifications-context';

function OpenOnMount() {
  const { open } = useNotifications();
  useEffect(() => open(), [open]);
  return null;
}

function renderDrawer(onShowPopupsChange = vi.fn()) {
  render(
    <NotificationsProvider onShowPopupsChange={onShowPopupsChange}>
      <OpenOnMount />
      <NotificationDrawer />
    </NotificationsProvider>,
  );
  return onShowPopupsChange;
}

// The pop-up settings are set once and rarely touched again: they sit behind the header's settings button, in a
// popover over the drawer, so they take none of the list's height and opening them moves nothing.
describe('NotificationDrawer settings', () => {
  it('keeps the settings folded away until the settings button opens them', async () => {
    renderDrawer();

    const trigger = await screen.findByRole('button', { name: 'Notification settings' });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByRole('switch')).not.toBeInTheDocument();

    fireEvent.click(trigger);

    expect(trigger).toHaveAttribute('aria-expanded', 'true');
    const settings = screen.getByRole('dialog', { name: 'Notification settings' });
    expect(within(settings).getByRole('switch', { name: 'Show Notifications' })).toBeChecked();
  });

  it('names each switch by its visible title and describes it by its hint', async () => {
    renderDrawer();
    fireEvent.click(await screen.findByRole('button', { name: 'Notification settings' }));

    expect(screen.getByRole('switch', { name: 'Show Notifications' })).toHaveAccessibleDescription(
      'Show pop-up messages for new alerts',
    );
  });

  it('switches pop-ups from inside the popover', async () => {
    const onShowPopupsChange = renderDrawer();
    fireEvent.click(await screen.findByRole('button', { name: 'Notification settings' }));

    fireEvent.click(screen.getByRole('switch', { name: 'Show Notifications' }));

    expect(onShowPopupsChange).toHaveBeenCalledWith(false);
  });

  it('opens the popover inside the in-layout drawer, over its panel', async () => {
    const container = document.createElement('div');
    document.body.appendChild(container);
    render(
      <AppLayoutDrawerContainerContext.Provider value={container}>
        <NotificationsProvider>
          <OpenOnMount />
          <NotificationDrawer />
        </NotificationsProvider>
      </AppLayoutDrawerContainerContext.Provider>,
    );

    fireEvent.click(await screen.findByRole('button', { name: 'Notification settings' }));

    expect(container).toContainElement(screen.getByRole('dialog', { name: 'Notification settings' }));
  });
});
