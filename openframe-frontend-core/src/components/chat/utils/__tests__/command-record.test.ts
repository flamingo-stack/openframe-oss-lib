import { expect, it } from 'vitest';
import { nameCommandRecord, withCommandRecords } from '../command-record';

const page = { uri: 'record://device/d1', name: 'ACME-LT-042' };
const item = { type: 'DEVICE', id: 'd1', label: 'ACME-LT-042' };
const named = '/disk-cleanup [ACME-LT-042](record://device/d1)';

it('names the record of the page in the command the hub wrote with its address', () => {
  const hub = '/disk-cleanup record://device/d1';
  expect(nameCommandRecord(hub, page)).toBe(named);
  // The page moved on, or gave no name: the address stays, it is still the right record.
  expect(nameCommandRecord(hub, null)).toBe(hub);
  expect(nameCommandRecord(hub, { ...page, name: null })).toBe(hub);
  expect(nameCommandRecord(hub, { ...page, uri: 'record://device/d2' })).toBe(hub);
  expect(nameCommandRecord(hub, { ...page, uri: 'record://ticket/d1' })).toBe(hub);
  expect(nameCommandRecord('Which devices are offline?', page)).toBe('Which devices are offline?');
});

it('attaches the record a command names, once', () => {
  expect(withCommandRecords(named, undefined)).toEqual([item]);
  expect(withCommandRecords(named, [item])).toEqual([item]);
  expect(withCommandRecords('/disk-cleanup record://device/d1', undefined)).toEqual([{ ...item, label: 'd1' }]);
});

it('attaches nothing for a plain message or a record of the hub', () => {
  expect(withCommandRecords('Look at [ACME](record://device/d1)', undefined)).toBeUndefined();
  expect(withCommandRecords('/release-email [1.9](record://product_release/v1.9.0)', undefined)).toBeUndefined();
});
