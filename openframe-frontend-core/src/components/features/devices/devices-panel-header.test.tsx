import { describe, expect, it } from 'vitest';
import { buildDevicePanelActions } from './devices-panel-header';

describe('buildDevicePanelActions', () => {
  it('links the Trash button to the Trash, before Add Device', () => {
    const actions = buildDevicePanelActions({ trashHref: '/devices/trash/', onAddDevice: () => {} });
    expect(actions.map(action => action.label)).toEqual(['Trash', 'Add Device']);
    expect(actions[0]).toMatchObject({ href: '/devices/trash/', variant: 'outline' });
  });

  it('draws no Trash button without a destination', () => {
    expect(buildDevicePanelActions({ onAddDevice: () => {} }).map(action => action.label)).toEqual(['Add Device']);
  });

  it('keeps the loading Trash button inert, with no destination', () => {
    const [trash] = buildDevicePanelActions({ trashHref: '/devices/trash/', disabled: true });
    expect(trash).toMatchObject({ label: 'Trash', disabled: true });
    expect(trash).not.toHaveProperty('href');
  });

  it('carries what Add Device and Add Customer need, so an unmet one is drawn disabled with its reason', () => {
    const addDevice = { met: false, reason: 'Needs Manage on Devices' };
    const addCustomer = { met: false, reason: 'Needs Manage on Customers' };
    const actions = buildDevicePanelActions({
      noOrganizations: true,
      addCustomerHref: '/customers/new/',
      onAddDevice: () => {},
      addDeviceRequires: addDevice,
      addCustomerRequires: addCustomer,
    });
    expect(actions.find(action => action.label === 'Add Device')?.requires).toBe(addDevice);
    expect(actions.find(action => action.label === 'Add Customer')?.requires).toBe(addCustomer);
  });
});
