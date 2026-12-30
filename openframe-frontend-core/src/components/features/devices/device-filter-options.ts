import { directorySourceLabel, directoryUserLinkLabel } from './device-directory';
import { getDeviceConnectivityConfig, getDeviceLifecycleConfig, getDeviceStatusConfig } from './device-status';
import type { DeviceStatusDisplay } from './device-status-display';
import {
  DEFAULT_VISIBLE_STATUSES,
  DEVICE_AGENT_VERSION_FILTER_SECTION,
  DEVICE_AGENT_VERSION_OPTIONS,
  DEVICE_CONNECTIVITY_FILTER_SECTION,
  DEVICE_CONNECTIVITY_VALUES,
  DEVICE_MDM_FILTER_OPTIONS,
  DEVICE_MDM_FILTER_SECTION,
  DEVICE_STATUS,
  joinStatusFilterValue,
  mergeStatusFacets,
  offersManagedStatus,
} from './device-statuses';
import type { DeviceFilters } from './types';

/** Filter options by id, first one wins: the backend can repeat a customer. */
function uniqueById<T extends { id: string }>(options: T[]): T[] {
  const seen = new Map<string, T>();
  for (const option of options) {
    if (!seen.has(option.id)) seen.set(option.id, option);
  }
  return Array.from(seen.values());
}

export interface DeviceFilterColumn {
  key: string;
  label: string;
  filterable?: boolean;
  filterOptions?: DeviceFilterOption[];
  /** Filters in the filter window from `lg` until `xl` too: its column's header has no funnel there. */
  inWindowLgToXl?: boolean;
}

/** A device filter dropdown entry: `meta.filter.options` plus the facet count. */
export interface DeviceFilterOption {
  id: string;
  label: string;
  value: string;
  count?: number;
}

/** The OS, customer and directory options: the same in either status display. */
function buildOtherFilterOptions(deviceFilters: DeviceFilters | null | undefined) {
  const os = (deviceFilters?.osTypes ?? []).map(o => ({ id: o.value, label: o.value, value: o.value, count: o.count }));

  const organization = uniqueById(
    (deviceFilters?.organizationIds ?? []).map(org => ({
      id: org.value,
      label: org.label,
      value: org.value,
      count: org.count,
    })),
  );

  const user = (deviceFilters?.userLinks ?? []).map(link => ({
    id: link.value,
    label: directoryUserLinkLabel(link.value),
    value: link.value,
    count: link.count,
  }));

  const sources = (deviceFilters?.directorySources ?? []).map(source => ({
    id: source.value,
    label: directorySourceLabel(source.value),
    value: source.value,
    count: source.count,
  }));

  return { os, organization, user, sources };
}

/**
 * A status as a filter option reads it: its tag's word in sentence case ("PENDING DELETION" → "Pending deletion"), as
 * the funnel in Figma 5263:161987 does. The tag keeps its capitals.
 */
function statusOptionLabel(tagLabel: string): string {
  const lower = tagLabel.toLowerCase();
  return lower.charAt(0).toUpperCase() + lower.slice(1);
}

/**
 * Status / OS / customer options, shared by the table headers and the grid row.
 * @param statusOptions The lifecycle statuses the STATUS filter offers (UI values). A set without MANAGED (the Trash's
 * `TRASH_STATUSES`) gets no Agent version, Connectivity or MDM group: none narrows devices on their way out.
 */
export function buildDeviceFilterOptions(
  deviceFilters: DeviceFilters | null | undefined,
  statusDisplay: DeviceStatusDisplay,
  statusOptions: readonly string[] = DEFAULT_VISIBLE_STATUSES,
): {
  status: DeviceFilterOption[];
  connectivity: DeviceFilterOption[];
  agentVersion: DeviceFilterOption[];
  mdm: DeviceFilterOption[];
  os: DeviceFilterOption[];
  organization: DeviceFilterOption[];
  user: DeviceFilterOption[];
  sources: DeviceFilterOption[];
} {
  // Show only `statusOptions`. MANAGED, ONLINE and OFFLINE are one option, "Managed", with their counts summed: the UI
  // value MANAGED stands for all three, as DELETED does for the legacy ARCHIVED.
  const offersManaged = offersManagedStatus(statusOptions);
  const status = mergeStatusFacets(deviceFilters?.statuses ?? [])
    .filter(s => statusOptions.includes(s.value))
    .map(s => ({
      id: s.value,
      label: statusOptionLabel(getDeviceLifecycleConfig(s.value).label),
      value: s.value,
      count: s.count,
    }));

  // Outdated / Up to date, a group of their own in either display, counted by the `clientOutdated` facet's "true" and
  // "false" rows. A host without that facet gets no group.
  const outdatedRows = offersManaged ? deviceFilters?.clientOutdated : undefined;
  const agentVersion = outdatedRows
    ? DEVICE_AGENT_VERSION_OPTIONS.map(({ value, label, facetValue }) => ({
        id: value,
        label,
        value,
        count: outdatedRows.find(row => row.value === facetValue)?.count ?? 0,
      }))
    : [];

  // Locked / Wiped, a group of their own in either display. A host without the `mdmStatuses` facet gets no group.
  const mdmRows = offersManaged ? deviceFilters?.mdmStatuses : undefined;
  const mdm = mdmRows
    ? DEVICE_MDM_FILTER_OPTIONS.map(({ value, label }) => ({
        id: value,
        label,
        value,
        count: mdmRows.find(row => row.value === value)?.count ?? 0,
      }))
    : [];

  // Online / Offline, in that order, from the connectivity facet (none from a backend without one).
  const connectivityRows = offersManaged ? (deviceFilters?.connectivity ?? []) : [];
  const connectivity = DEVICE_CONNECTIVITY_VALUES.flatMap(value => {
    const row = connectivityRows.find(r => r.value.toUpperCase() === value);
    return row ? [{ id: value, label: getDeviceConnectivityConfig(value).label, value, count: row.count }] : [];
  });

  // The legacy display (`DeviceStatusDisplay`) has no Connectivity group: ONLINE and OFFLINE are STATUS options again,
  // in place of MANAGED, and still filter on connectivity (`connectivity:ONLINE`, split out where the query is built).
  // A backend with no connectivity facet has nothing to split MANAGED by: MANAGED stays, or managed devices could not
  // be picked at all.
  if (statusDisplay === 'legacy') {
    const legacyStatus = [
      ...connectivity.map(option => {
        const [value] = joinStatusFilterValue([], [option.value]);
        return { ...option, id: value, value, label: statusOptionLabel(getDeviceStatusConfig(option.value).label) };
      }),
      ...status
        .filter(option => connectivity.length === 0 || option.value !== DEVICE_STATUS.MANAGED)
        .map(option => ({ ...option, label: statusOptionLabel(getDeviceStatusConfig(option.value).label) })),
    ];
    return { ...buildOtherFilterOptions(deviceFilters), status: legacyStatus, connectivity: [], agentVersion, mdm };
  }

  return { ...buildOtherFilterOptions(deviceFilters), status, connectivity, agentVersion, mdm };
}

/**
 * The status funnel's extra groups, after its statuses and in the order of Figma 6158:252565: Agent version,
 * Connectivity, then MDM. Each only when the backend counts it: an empty group would offer nothing to pick. The table
 * header draws them as sections of the status funnel, the filter window as columns of their own.
 */
export function statusExtraGroups(
  agentVersion: DeviceFilterOption[],
  connectivity: DeviceFilterOption[],
  mdm: DeviceFilterOption[],
): { id: string; title: string; options: DeviceFilterOption[] }[] {
  return [
    { id: DEVICE_AGENT_VERSION_FILTER_SECTION, title: 'Agent version', options: agentVersion },
    { id: DEVICE_CONNECTIVITY_FILTER_SECTION, title: 'Connectivity', options: connectivity },
    { id: DEVICE_MDM_FILTER_SECTION, title: 'MDM', options: mdm },
  ].filter(group => group.options.length > 0);
}

/** The status funnel's own group: "Management" over the lifecycle statuses (Figma 5263:161987), "Status" in legacy. */
export const STATUS_FILTER_TITLE = { lifecycle: 'Management', legacy: 'Status' } as const satisfies Record<
  DeviceStatusDisplay,
  string
>;

/** The directory columns of a device list: the table and its filter window take the same ones. */
export interface DeviceDirectoryColumnOptions {
  directoryColumns?: boolean;
  roomyDirectory?: boolean;
  /** The host's status display (`useDeviceStatusDisplay()`): the STATUS options follow it. Default `lifecycle`. */
  statusDisplay?: DeviceStatusDisplay;
  /** The statuses the STATUS filter offers (`buildDeviceFilterOptions`). Default `DEFAULT_VISIBLE_STATUSES`. */
  statusOptions?: readonly string[];
}

// Filter column metadata used by the external filter modal (useTagFilterModal).
// Kept separate from the table ColumnDef because DataTable doesn't carry the
// filter metadata that the external mobile filter modal needs.
// `roomyDirectory` is the table's own (`getDeviceTableColumns`): beside the customer column SOURCES shows only from
// `xl`, and the header has no funnel for it from `lg` until then, so the window carries it there.
export function getDeviceFilterColumns(
  deviceFilters?: DeviceFilters | null,
  {
    directoryColumns = false,
    roomyDirectory = false,
    statusDisplay = 'lifecycle',
    statusOptions,
  }: DeviceDirectoryColumnOptions = {},
): DeviceFilterColumn[] {
  const options = buildDeviceFilterOptions(deviceFilters, statusDisplay, statusOptions);
  return [
    {
      key: 'device',
      label: 'DEVICE',
    },
    ...(directoryColumns
      ? [
          { key: 'user', label: 'USER', filterable: true, filterOptions: options.user },
          {
            key: 'sources',
            label: 'SOURCES',
            filterable: true,
            filterOptions: options.sources,
            inWindowLgToXl: !roomyDirectory,
          },
        ]
      : []),
    {
      key: 'status',
      label: STATUS_FILTER_TITLE[statusDisplay].toUpperCase(),
      filterable: true,
      filterOptions: options.status,
    },
    ...statusExtraGroups(options.agentVersion, options.connectivity, options.mdm).map(group => ({
      key: group.id,
      label: group.title.toUpperCase(),
      filterable: true,
      filterOptions: group.options,
    })),
    { key: 'os', label: 'OS', filterable: true, filterOptions: options.os },
    { key: 'organization', label: 'CUSTOMER', filterable: true, filterOptions: options.organization },
  ];
}
