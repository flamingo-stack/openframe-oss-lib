import { describe, expect, it } from 'vitest';
import { getDeviceFilterColumns } from './device-filter-options';
import { getDeviceRowStatusConfig, getDeviceStatusConfig } from './device-status';
import { DEVICE_FILTER_OUTDATED, TRASH_STATUSES } from './device-statuses';
import type { DeviceFilters } from './types';

describe('getDeviceRowStatusConfig', () => {
  it('shows OUTDATED in place of the status when the server flags the client', () => {
    expect(getDeviceRowStatusConfig({ status: 'ONLINE', clientOutdated: true })).toEqual({
      label: 'OUTDATED',
      variant: 'warning',
      cardStatus: 'warning',
    });
    expect(getDeviceRowStatusConfig({ status: 'OFFLINE', clientOutdated: true }).label).toBe('OUTDATED');
  });

  it('shows the status when the client is supported, unknown or the field is absent', () => {
    expect(getDeviceRowStatusConfig({ status: 'ONLINE', clientOutdated: false })).toEqual(
      getDeviceStatusConfig('ONLINE'),
    );
    expect(getDeviceRowStatusConfig({ status: 'OFFLINE' })).toEqual(getDeviceStatusConfig('OFFLINE'));
  });

  it('labels the OUTDATED filter value like the tag', () => {
    expect(getDeviceStatusConfig(DEVICE_FILTER_OUTDATED).label).toBe('OUTDATED');
  });

  it('reads the legacy ARCHIVED as DELETED', () => {
    expect(getDeviceStatusConfig('ARCHIVED')).toEqual(getDeviceStatusConfig('DELETED'));
  });
});

const facets: DeviceFilters = {
  statuses: [
    { value: 'ONLINE', count: 7 },
    { value: 'OFFLINE', count: 3 },
  ],
  deviceTypes: [],
  osTypes: [],
  organizationIds: [],
  tagKeys: [],
  filteredCount: 10,
};

function statusOptions(filters: DeviceFilters) {
  return getDeviceFilterColumns(filters).find(column => column.key === 'status')?.filterOptions ?? [];
}

function agentVersionColumn(filters: DeviceFilters) {
  return getDeviceFilterColumns(filters).find(column => column.key === 'agentVersion');
}

describe('the MDM group of the device funnel (Figma 6158:252565)', () => {
  // The facet has a row per status that occurs, the sent commands and the enrolled devices among them.
  const withMdmFacet: DeviceFilters = {
    ...facets,
    connectivity: [{ value: 'ONLINE', count: 9 }],
    clientOutdated: [{ value: 'true', count: 4 }],
    mdmStatuses: [
      { value: 'ENROLLED', count: 5 },
      { value: 'WIPED', count: 1 },
      { value: 'LOCK_PENDING', count: 3 },
      { value: 'WIPE_PENDING', count: 7 },
      { value: 'LOCKED', count: 2 },
    ],
  };
  const mdmColumn = (filters: DeviceFilters, options?: Parameters<typeof getDeviceFilterColumns>[1]) =>
    getDeviceFilterColumns(filters, options).find(column => column.key === 'mdmStatuses');

  it('offers Locked, then Wiped, in either display, a command only sent counted under neither', () => {
    for (const statusDisplay of ['lifecycle', 'legacy'] as const) {
      expect(mdmColumn(withMdmFacet, { statusDisplay })).toMatchObject({
        label: 'MDM',
        filterOptions: [
          { id: 'LOCKED', label: 'Locked', value: 'LOCKED', count: 2 },
          { id: 'WIPED', label: 'Wiped', value: 'WIPED', count: 1 },
        ],
      });
    }
  });

  it('comes last of the funnel groups, after Connectivity', () => {
    const keys = getDeviceFilterColumns(withMdmFacet).map(column => column.key);
    expect(keys).toEqual(['device', 'status', 'agentVersion', 'connectivity', 'mdmStatuses', 'os', 'organization']);
  });

  it('counts 0 for a status the facet does not list', () => {
    expect(mdmColumn({ ...facets, mdmStatuses: [] })?.filterOptions?.map(option => option.count)).toEqual([0, 0]);
  });

  it('is not there without the facet, nor in the Trash', () => {
    expect(mdmColumn(facets)).toBeUndefined();
    expect(mdmColumn(withMdmFacet, { statusOptions: TRASH_STATUSES })).toBeUndefined();
  });
});

describe('the device funnel groups (Figma 5263:161987)', () => {
  const withOutdatedFacet: DeviceFilters = {
    ...facets,
    statuses: [...facets.statuses, { value: 'PENDING_DELETION', count: 1 }, { value: 'PENDING', count: 2 }],
    connectivity: [{ value: 'ONLINE', count: 9 }],
    clientOutdated: [
      { value: 'true', count: 4 },
      { value: 'false', count: 6 },
    ],
  };

  it('offers the lifecycle statuses only, in sentence case, and leaves Pending deletion to the Trash', () => {
    // The lifecycle display reads the ONLINE / OFFLINE statuses as one MANAGED option (`mergeStatusFacets`).
    expect(statusOptions(withOutdatedFacet).map(option => [option.value, option.label])).toEqual([
      ['MANAGED', 'Managed'],
      ['PENDING', 'Pending'],
    ]);
  });

  it('offers Pending deletion and Deleted in the Trash, the legacy ARCHIVED counted as Deleted, and no other group', () => {
    const trash = getDeviceFilterColumns(
      {
        ...withOutdatedFacet,
        statuses: [
          { value: 'PENDING_DELETION', count: 1 },
          { value: 'DELETED', count: 2 },
          { value: 'ARCHIVED', count: 3 },
        ],
      },
      { statusOptions: TRASH_STATUSES },
    );
    expect(trash.find(column => column.key === 'status')?.filterOptions).toEqual([
      { id: 'PENDING_DELETION', label: 'Pending deletion', value: 'PENDING_DELETION', count: 1 },
      { id: 'DELETED', label: 'Deleted', value: 'DELETED', count: 5 },
    ]);
    expect(trash.map(column => column.key)).not.toContain('agentVersion');
    expect(trash.map(column => column.key)).not.toContain('connectivity');
  });

  it('offers Outdated and Up to date with the "true" and "false" counts of the clientOutdated facet', () => {
    expect(agentVersionColumn(withOutdatedFacet)?.filterOptions).toEqual([
      { id: 'OUTDATED', label: 'Outdated', value: 'OUTDATED', count: 4 },
      { id: 'UP_TO_DATE', label: 'Up to date', value: 'UP_TO_DATE', count: 6 },
    ]);
  });

  it('puts Agent version between the statuses and Connectivity', () => {
    const keys = getDeviceFilterColumns(withOutdatedFacet).map(column => column.key);
    expect(keys.slice(keys.indexOf('status'), keys.indexOf('connectivity') + 1)).toEqual([
      'status',
      'agentVersion',
      'connectivity',
    ]);
  });

  it('counts 0 for a side the facet does not list', () => {
    const options = agentVersionColumn({ ...facets, clientOutdated: [{ value: 'false', count: 10 }] })?.filterOptions;
    expect(options?.map(option => option.count)).toEqual([0, 10]);
  });

  it('has no Agent version group when the host does not ask for the facet', () => {
    expect(agentVersionColumn(facets)).toBeUndefined();
    expect(statusOptions(facets).map(option => option.value)).toEqual(['MANAGED']);
  });
});
