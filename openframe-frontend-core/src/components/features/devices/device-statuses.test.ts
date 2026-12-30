import { describe, expect, it } from 'vitest';
import { getDeviceConnectivityConfig, getDeviceLifecycleConfig } from './device-status';
import {
  agentVersionStatuses,
  ARCHIVE_LIFECYCLE_STATUSES,
  clientOutdatedFilter,
  expandDeviceStatuses,
  isArchiveLifecycle,
  isArchiveLifecycleStatus,
  isDeviceConnected,
  isManagedStatus,
  joinStatusFilterValue,
  mergeStatusFacets,
  splitStatusFilterValue,
  toUiDeviceStatus,
} from './device-statuses';

describe('expandDeviceStatuses', () => {
  it('sends MANAGED with the legacy ONLINE / OFFLINE when the backend knows MANAGED', () => {
    expect(expandDeviceStatuses(['MANAGED', 'PENDING_DELETION'], true)).toEqual([
      'MANAGED',
      'ONLINE',
      'OFFLINE',
      'PENDING_DELETION',
    ]);
  });

  it('never sends MANAGED to a backend without it', () => {
    expect(expandDeviceStatuses(['MANAGED', 'PENDING'], false)).toEqual(['ONLINE', 'OFFLINE', 'PENDING']);
  });

  it('drops duplicates and keeps other statuses as they are', () => {
    expect(expandDeviceStatuses(['ONLINE', 'MANAGED', 'PENDING_DELETION'], false)).toEqual([
      'ONLINE',
      'OFFLINE',
      'PENDING_DELETION',
    ]);
  });

  it('sends DELETED with the legacy ARCHIVED, once', () => {
    expect(expandDeviceStatuses(['PENDING_DELETION', 'DELETED', 'ARCHIVED'], true)).toEqual([
      'PENDING_DELETION',
      'DELETED',
      'ARCHIVED',
    ]);
  });
});

describe('managed status', () => {
  it('reads MANAGED, ONLINE and OFFLINE as managed, in any case', () => {
    expect(['MANAGED', 'online', 'OFFLINE'].every(isManagedStatus)).toBe(true);
    expect(isManagedStatus('PENDING')).toBe(false);
    expect(isManagedStatus(null)).toBe(false);
  });

  it('maps the legacy statuses to the UI value MANAGED', () => {
    expect(toUiDeviceStatus('ONLINE')).toBe('MANAGED');
    expect(toUiDeviceStatus('PENDING_DELETION')).toBe('PENDING_DELETION');
  });

  it('maps the legacy ARCHIVED to the UI value DELETED', () => {
    expect(toUiDeviceStatus('ARCHIVED')).toBe('DELETED');
    expect(toUiDeviceStatus('DELETED')).toBe('DELETED');
  });

  it('sums the DELETED and ARCHIVED facet rows into one DELETED row', () => {
    expect(
      mergeStatusFacets([
        { value: 'PENDING_DELETION', count: 2 },
        { value: 'ARCHIVED', count: 4 },
        { value: 'DELETED', count: 1 },
      ]),
    ).toEqual([
      { value: 'PENDING_DELETION', count: 2 },
      { value: 'DELETED', count: 5 },
    ]);
  });

  it('sums the MANAGED, ONLINE and OFFLINE facet rows into one', () => {
    expect(
      mergeStatusFacets([
        { value: 'ONLINE', count: 3 },
        { value: 'PENDING', count: 1 },
        { value: 'OFFLINE', count: 2 },
        { value: 'MANAGED', count: 5 },
      ]),
    ).toEqual([
      { value: 'MANAGED', count: 10 },
      { value: 'PENDING', count: 1 },
    ]);
  });
});

describe('connectivity', () => {
  it('is online only for ONLINE; null reads as offline', () => {
    expect(isDeviceConnected('ONLINE')).toBe(true);
    expect(isDeviceConnected('OFFLINE')).toBe(false);
    expect(isDeviceConnected(null)).toBe(false);
    expect(getDeviceConnectivityConfig(undefined)).toEqual({ online: false, label: 'Offline' });
    expect(getDeviceConnectivityConfig('online')).toEqual({ online: true, label: 'Online' });
  });

  it('round-trips through the STATUS column filter value', () => {
    const value = joinStatusFilterValue(['MANAGED'], ['ONLINE']);
    expect(value).toEqual(['MANAGED', 'connectivity:ONLINE']);
    expect(splitStatusFilterValue(value)).toEqual({
      statuses: ['MANAGED'],
      connectivity: ['ONLINE'],
      agentVersion: [],
      mdmStatuses: [],
    });
    expect(splitStatusFilterValue(undefined)).toEqual({
      statuses: [],
      connectivity: [],
      agentVersion: [],
      mdmStatuses: [],
    });
  });
});

describe('MDM status', () => {
  it('round-trips through the STATUS column filter value beside the other groups', () => {
    const value = joinStatusFilterValue(['MANAGED'], ['ONLINE'], ['OUTDATED'], ['LOCKED', 'WIPED']);
    expect(value).toEqual([
      'MANAGED',
      'connectivity:ONLINE',
      'agentVersion:OUTDATED',
      'mdmStatuses:LOCKED',
      'mdmStatuses:WIPED',
    ]);
    expect(splitStatusFilterValue(value)).toEqual({
      statuses: ['MANAGED'],
      connectivity: ['ONLINE'],
      agentVersion: ['OUTDATED'],
      mdmStatuses: ['LOCKED', 'WIPED'],
    });
  });
});

describe('agent version', () => {
  it('round-trips through the STATUS column filter value beside connectivity', () => {
    const value = joinStatusFilterValue(['MANAGED'], ['ONLINE'], ['OUTDATED']);
    expect(value).toEqual(['MANAGED', 'connectivity:ONLINE', 'agentVersion:OUTDATED']);
    expect(splitStatusFilterValue(value)).toEqual({
      statuses: ['MANAGED'],
      connectivity: ['ONLINE'],
      agentVersion: ['OUTDATED'],
      mdmStatuses: [],
    });
  });

  it('narrows the server by one side only: Outdated true, Up to date false, neither or both not at all', () => {
    expect(clientOutdatedFilter(['OUTDATED'])).toBe(true);
    expect(clientOutdatedFilter(['UP_TO_DATE'])).toBe(false);
    expect(clientOutdatedFilter([])).toBeUndefined();
    expect(clientOutdatedFilter(['UP_TO_DATE', 'OUTDATED'])).toBeUndefined();
    expect(clientOutdatedFilter(['SOMETHING_ELSE'])).toBeUndefined();
  });

  it('drops the archive statuses in the lifecycle display, where their devices never show the mark', () => {
    expect(agentVersionStatuses(['MANAGED', 'PENDING_DELETION'], 'lifecycle')).toEqual(['MANAGED']);
    expect(agentVersionStatuses(['PENDING', 'MANAGED', 'DELETED', 'ARCHIVED'], 'lifecycle')).toEqual([
      'PENDING',
      'MANAGED',
    ]);
  });

  it('keeps archive statuses that are all there is: an empty list would read as no status filter', () => {
    expect(agentVersionStatuses(['PENDING_DELETION'], 'lifecycle')).toEqual(['PENDING_DELETION']);
    expect(agentVersionStatuses([], 'lifecycle')).toEqual([]);
  });

  it('keeps every status in the legacy display, which reads OUTDATED on archive devices too', () => {
    expect(agentVersionStatuses(['MANAGED', 'PENDING_DELETION'], 'legacy')).toEqual(['MANAGED', 'PENDING_DELETION']);
  });
});

describe('getDeviceLifecycleConfig', () => {
  it.each([
    ['MANAGED', 'MANAGED', 'success'],
    ['ONLINE', 'MANAGED', 'success'],
    ['OFFLINE', 'MANAGED', 'success'],
    ['PENDING', 'PENDING', 'warning'],
    ['PENDING_DELETION', 'PENDING DELETION', 'error'],
    ['DELETED', 'DELETED', 'grey'],
    ['ARCHIVED', 'DELETED', 'grey'],
  ])('%s reads %s (%s)', (status, label, variant) => {
    const config = getDeviceLifecycleConfig(status);
    expect(config.label).toBe(label);
    expect(config.variant).toBe(variant);
  });

  it('never crashes on a missing status', () => {
    expect(getDeviceLifecycleConfig(undefined)).toEqual({ label: '', variant: 'grey' });
  });
});

describe('the archive lifecycle statuses', () => {
  it('are the record that is an archive or about to become one, as the app had them', () => {
    expect([...ARCHIVE_LIFECYCLE_STATUSES].sort()).toEqual([
      'ARCHIVED',
      'DECOMMISSIONED',
      'DELETED',
      'PENDING_DELETION',
    ]);
  });

  it('match in any case, and nothing else (absent included)', () => {
    expect(isArchiveLifecycleStatus('pending_deletion')).toBe(true);
    expect(isArchiveLifecycleStatus('Decommissioned')).toBe(true);
    for (const status of ['MANAGED', 'ONLINE', 'OFFLINE', 'PENDING', 'ACTIVE', '', null, undefined]) {
      expect(isArchiveLifecycleStatus(status)).toBe(false);
    }
  });

  it('isArchiveLifecycle reads the device record', () => {
    expect(isArchiveLifecycle({ status: 'DELETED' })).toBe(true);
    expect(isArchiveLifecycle({ status: 'MANAGED' })).toBe(false);
    expect(isArchiveLifecycle({})).toBe(false);
  });
});
