import { filterSectionValue, splitFilterSectionValues } from '../../ui/data-table/types';
import type { DeviceStatusDisplay } from './device-status-display';
import type { DeviceFilterInput, DeviceFilterValue } from './types';

export const DEVICE_STATUS = {
  // The lifecycle status of a device the agent, Fleet and MeshCentral have all
  // reached at least once. Replaces ONLINE / OFFLINE, which become connectivity
  // (`DEVICE_CONNECTIVITY`) and stay on unmigrated devices until phase 3.
  MANAGED: 'MANAGED',
  ONLINE: 'ONLINE',
  OFFLINE: 'OFFLINE',
  ACTIVE: 'ACTIVE',
  INACTIVE: 'INACTIVE',
  MAINTENANCE: 'MAINTENANCE',
  DECOMMISSIONED: 'DECOMMISSIONED',
  PENDING: 'PENDING',
  // Filter values are sanitized against the generated `DeviceStatus` enum
  // (`toRelayDeviceFilter`) before hitting GraphQL, so PENDING_DELETION is
  // silently dropped from queries until the backend adds it to the schema and
  // `schema.graphql` / schema-enums are refreshed. Safe to ship ahead of BE.
  PENDING_DELETION: 'PENDING_DELETION',
  // No archive action exists anymore, ARCHIVED survives only as a legacy
  // status on devices archived before the delete/archive rework. The UI reads
  // it as DELETED (`toUiDeviceStatus`, `expandDeviceStatuses`).
  ARCHIVED: 'ARCHIVED',
  DELETED: 'DELETED',
} as const;

export type DeviceStatus = (typeof DEVICE_STATUS)[keyof typeof DEVICE_STATUS];

/**
 * The statuses the UI value MANAGED stands for. A device migrated by the backend
 * is MANAGED; one not migrated yet (or a backend without MANAGED) is still
 * ONLINE or OFFLINE, and the UI shows all three as "Managed". Expand with
 * `expandDeviceStatuses` where a query is built; never send MANAGED on its own.
 */
export const MANAGED_STATUSES = [DEVICE_STATUS.MANAGED, DEVICE_STATUS.ONLINE, DEVICE_STATUS.OFFLINE] as const;

/** Whether a device's lifecycle status is the managed one (MANAGED, or the legacy ONLINE / OFFLINE). */
export function isManagedStatus(status: string | null | undefined): boolean {
  return (MANAGED_STATUSES as readonly string[]).includes((status ?? '').toUpperCase());
}

/**
 * The statuses the UI value DELETED stands for: a device deleted before the delete/archive rework is still ARCHIVED
 * until the backend migrates it, and the UI shows both as "Deleted".
 */
const DELETED_STATUSES = [DEVICE_STATUS.DELETED, DEVICE_STATUS.ARCHIVED] as const;

/** The UI value of a lifecycle status: the legacy ONLINE / OFFLINE read as MANAGED, the legacy ARCHIVED as DELETED. */
export function toUiDeviceStatus(status: string): string {
  if (isManagedStatus(status)) return DEVICE_STATUS.MANAGED;
  return status.toUpperCase() === DEVICE_STATUS.ARCHIVED ? DEVICE_STATUS.DELETED : status;
}

/**
 * The statuses a query sends for UI statuses: MANAGED becomes ONLINE and OFFLINE,
 * plus MANAGED itself only when the backend's enum has it (`managedSupported`;
 * a phase-1 backend rejects the value); DELETED becomes DELETED and the legacy
 * ARCHIVED. Order kept, duplicates dropped.
 */
export function expandDeviceStatuses(statuses: readonly string[], managedSupported: boolean): string[] {
  const out: string[] = [];
  for (const status of statuses) {
    const values = isManagedStatus(status)
      ? managedSupported
        ? MANAGED_STATUSES
        : [DEVICE_STATUS.ONLINE, DEVICE_STATUS.OFFLINE]
      : status === DEVICE_STATUS.DELETED
        ? DELETED_STATUSES
        : [status];
    for (const value of values) if (!out.includes(value)) out.push(value);
  }
  return out;
}

/**
 * The status facet in UI values: the MANAGED, ONLINE and OFFLINE rows summed into one MANAGED row, and the DELETED
 * and ARCHIVED rows into one DELETED row, where the first of each was.
 */
export function mergeStatusFacets(statuses: readonly DeviceFilterValue[]): DeviceFilterValue[] {
  const out: DeviceFilterValue[] = [];
  for (const row of statuses) {
    const value = toUiDeviceStatus(row.value);
    const existing = out.find(o => o.value === value);
    if (existing) existing.count += row.count;
    else out.push({ value, count: row.count });
  }
  return out;
}

/** Whether a device is reachable right now, apart from its lifecycle status. Absent reads as OFFLINE. */
export const DEVICE_CONNECTIVITY = {
  ONLINE: 'ONLINE',
  OFFLINE: 'OFFLINE',
} as const;

export type DeviceConnectivity = (typeof DEVICE_CONNECTIVITY)[keyof typeof DEVICE_CONNECTIVITY];

/**
 * The id of the STATUS funnel's "Connectivity" group. Its picks ride in the status column's filter value as
 * `connectivity:ONLINE` (`filterSectionValue`); split them out with `splitFilterSectionValues(values, [this])`.
 */
export const DEVICE_CONNECTIVITY_FILTER_SECTION = 'connectivity';

/**
 * The Agent version filter (Figma 5263:161987): whether the device's OpenFrame client is below the server's supported
 * version. Not a lifecycle status: the server filters it with its own `clientOutdated` input (`clientOutdatedFilter`).
 */
export const DEVICE_AGENT_VERSION = {
  OUTDATED: 'OUTDATED',
  UP_TO_DATE: 'UP_TO_DATE',
} as const;

export type DeviceAgentVersion = (typeof DEVICE_AGENT_VERSION)[keyof typeof DEVICE_AGENT_VERSION];

/** The Agent version filter's options, in order, each with the `clientOutdated` facet row that counts it. */
export const DEVICE_AGENT_VERSION_OPTIONS = [
  { value: DEVICE_AGENT_VERSION.OUTDATED, label: 'Outdated', facetValue: 'true' },
  { value: DEVICE_AGENT_VERSION.UP_TO_DATE, label: 'Up to date', facetValue: 'false' },
] as const;

/**
 * The id of the device funnel's "Agent version" group. Its picks ride in the status column's filter value as
 * `agentVersion:OUTDATED` (`joinStatusFilterValue`), like Connectivity's.
 */
export const DEVICE_AGENT_VERSION_FILTER_SECTION = 'agentVersion';

/**
 * The Agent version filter's Outdated value. Before the group existed it was an option of the Status funnel, so
 * addresses saved then carry it in `statuses` (`?statuses=OUTDATED`): a host reads it there as the Outdated pick. It
 * is also the key of the legacy display's OUTDATED tag (`getDeviceStatusConfig`).
 */
export const DEVICE_FILTER_OUTDATED = DEVICE_AGENT_VERSION.OUTDATED;

/**
 * The server's `clientOutdated` input for the Agent version picks: `true` for Outdated alone, `false` for Up to date
 * alone, absent when neither or both are picked (both sides together are every device).
 */
export function clientOutdatedFilter(agentVersion: readonly string[]): boolean | undefined {
  const outdated = agentVersion.includes(DEVICE_AGENT_VERSION.OUTDATED);
  const upToDate = agentVersion.includes(DEVICE_AGENT_VERSION.UP_TO_DATE);
  return outdated === upToDate ? undefined : outdated;
}

/**
 * The MDM filter's options, in order: a lock or a wipe that is done. One only sent (`LOCK_PENDING`, `WIPE_PENDING`) is
 * another status, which neither option counts or matches.
 */
export const DEVICE_MDM_FILTER_OPTIONS = [
  { value: 'LOCKED', label: 'Locked' },
  { value: 'WIPED', label: 'Wiped' },
] as const;

/**
 * The MDM group's id: its key in a filter window, and the prefix of its picks in the STATUS column's filter value,
 * `mdmStatuses:LOCKED` (`joinStatusFilterValue`), like Connectivity's.
 */
export const DEVICE_MDM_FILTER_SECTION = 'mdmStatuses';

/**
 * The STATUS column's filter value for lifecycle statuses plus the picks of its other groups: connectivity
 * (`connectivity:ONLINE`), agent version (`agentVersion:OUTDATED`) and MDM (`mdmStatuses:LOCKED`).
 */
export function joinStatusFilterValue(
  statuses: readonly string[],
  connectivity: readonly string[] = [],
  agentVersion: readonly string[] = [],
  mdmStatuses: readonly string[] = [],
): string[] {
  return [
    ...statuses,
    ...connectivity.map(value => filterSectionValue(DEVICE_CONNECTIVITY_FILTER_SECTION, value)),
    ...agentVersion.map(value => filterSectionValue(DEVICE_AGENT_VERSION_FILTER_SECTION, value)),
    ...mdmStatuses.map(value => filterSectionValue(DEVICE_MDM_FILTER_SECTION, value)),
  ];
}

/** The STATUS column's filter value split back into lifecycle statuses, connectivity, agent version and MDM picks. */
export function splitStatusFilterValue(values: readonly string[] | undefined): {
  statuses: string[];
  connectivity: string[];
  agentVersion: string[];
  mdmStatuses: string[];
} {
  const { own, sections } = splitFilterSectionValues(values, [
    DEVICE_CONNECTIVITY_FILTER_SECTION,
    DEVICE_AGENT_VERSION_FILTER_SECTION,
    DEVICE_MDM_FILTER_SECTION,
  ]);
  return {
    statuses: own,
    connectivity: sections[DEVICE_CONNECTIVITY_FILTER_SECTION] ?? [],
    agentVersion: sections[DEVICE_AGENT_VERSION_FILTER_SECTION] ?? [],
    mdmStatuses: sections[DEVICE_MDM_FILTER_SECTION] ?? [],
  };
}

/**
 * The STATUS, Connectivity, Agent version and MDM picks as a filter window or the grid's dropdowns take them, by group.
 * The lifecycle display has a Connectivity group of its own; the legacy one (`DeviceStatusDisplay`) offers Online /
 * Offline inside STATUS, so its picks ride there as `connectivity:ONLINE`, as they do in the table's funnel. Agent
 * version and MDM are groups of their own in either display; MDM's only for a host that passes `mdmStatuses`.
 */
export function deviceStatusFilterGroups(
  statuses: readonly string[],
  connectivity: readonly string[],
  display: DeviceStatusDisplay,
  agentVersion: readonly string[] = [],
  mdmStatuses?: readonly string[],
): {
  status: string[];
  [DEVICE_CONNECTIVITY_FILTER_SECTION]?: string[];
  [DEVICE_AGENT_VERSION_FILTER_SECTION]: string[];
  [DEVICE_MDM_FILTER_SECTION]?: string[];
} {
  return {
    ...(display === 'legacy'
      ? { status: joinStatusFilterValue(statuses, connectivity) }
      : { status: [...statuses], [DEVICE_CONNECTIVITY_FILTER_SECTION]: [...connectivity] }),
    [DEVICE_AGENT_VERSION_FILTER_SECTION]: [...agentVersion],
    ...(mdmStatuses && { [DEVICE_MDM_FILTER_SECTION]: [...mdmStatuses] }),
  };
}

/** The connectivity filter's options, in order. */
export const DEVICE_CONNECTIVITY_VALUES = [DEVICE_CONNECTIVITY.ONLINE, DEVICE_CONNECTIVITY.OFFLINE] as const;

/** Whether a device is online right now: only `connectivity` says so, never the lifecycle status. */
export function isDeviceConnected(connectivity: string | null | undefined): boolean {
  return (connectivity ?? '').toUpperCase() === DEVICE_CONNECTIVITY.ONLINE;
}

// The lists below are UI values: MANAGED stands for MANAGED_STATUSES and is
// expanded where the query is built (`expandDeviceStatuses`).

/** The lifecycle options the devices list's status filter offers (PENDING_DELETION and DELETED live in the Trash). */
export const DEFAULT_VISIBLE_STATUSES = [DEVICE_STATUS.PENDING, DEVICE_STATUS.MANAGED] as const satisfies string[];

/**
 * What the Trash (/devices/trash) lists and its status filter offers: devices waiting to be deleted, and read-only
 * records of deleted ones (DELETED stands for the legacy ARCHIVED too).
 */
export const TRASH_STATUSES = [DEVICE_STATUS.PENDING_DELETION, DEVICE_STATUS.DELETED] as const satisfies string[];

/** Whether these status options include MANAGED: the list can show managed devices. Default: the devices list's. */
export function offersManagedStatus(statusOptions: readonly string[] = DEFAULT_VISIBLE_STATUSES): boolean {
  return statusOptions.includes(DEVICE_STATUS.MANAGED);
}

// PENDING_DELETION + DELETED + legacy ARCHIVED feed the dashboard's "Trash"
// card, mirroring what the Trash lists.
export const DEFAULT_DASHBOARD_STATUSES = [
  DEVICE_STATUS.PENDING,
  DEVICE_STATUS.MANAGED,
  DEVICE_STATUS.PENDING_DELETION,
  DEVICE_STATUS.ARCHIVED,
  DEVICE_STATUS.DELETED,
] as const satisfies string[];

// PENDING is intentionally not part of the default list view, pending
// (still-enrolling) devices appear only when the user explicitly checks the
// PENDING status filter. The option itself stays in DEFAULT_VISIBLE_STATUSES.
// PENDING_DELETION is not here either: a device scheduled for uninstall is in
// the Trash (TRASH_STATUSES) until the uninstall completes.
export const DEFAULT_DEVICES_LIST_STATUSES = [DEVICE_STATUS.MANAGED] as const satisfies string[];

// Statuses fetched when the device list is used as an enrichment registry
// (e.g. monitoring query/policy tables mapping fleet hosts → device metadata).
// Includes DELETED (and legacy ARCHIVED) so archived-but-monitored hosts keep
// their org/OS/image instead of degrading to bare host rows.
export const DEVICE_ENRICHMENT_STATUSES = [
  DEVICE_STATUS.MANAGED,
  DEVICE_STATUS.ARCHIVED,
  DEVICE_STATUS.DELETED,
] as const satisfies string[];

/**
 * The device-registry filter the monitoring tables read: the enrichment statuses
 * as a ready `DeviceFilterInput`. Shared so the policy and query tables ask for
 * the same fleet and therefore share one cached fetch.
 */
export const DEVICE_ENRICHMENT_FILTER: DeviceFilterInput = { statuses: [...DEVICE_ENRICHMENT_STATUSES] };

export type DefaultVisibleStatus = (typeof DEFAULT_VISIBLE_STATUSES)[number];

/**
 * The statuses of a device record that is an archive, or about to become one. Nothing on such a device asks for its
 * agent to be (re)installed: a missing tool connection there is teardown, not a first install, and reinstalling would
 * bring a deleted device back. Upper case; compare with `isArchiveLifecycleStatus`, which ignores case.
 */
export const ARCHIVE_LIFECYCLE_STATUSES = [
  DEVICE_STATUS.ARCHIVED,
  DEVICE_STATUS.DELETED,
  DEVICE_STATUS.PENDING_DELETION,
  DEVICE_STATUS.DECOMMISSIONED,
] as const satisfies string[];

/** Whether a lifecycle status is one of `ARCHIVE_LIFECYCLE_STATUSES`, in any case. Absent reads as not. */
export function isArchiveLifecycleStatus(status: string | null | undefined): boolean {
  return (ARCHIVE_LIFECYCLE_STATUSES as readonly string[]).includes((status ?? '').toUpperCase());
}

/** The device record is an archive, or about to become one (`ARCHIVE_LIFECYCLE_STATUSES`). */
export function isArchiveLifecycle(device: { status?: string | null }): boolean {
  return isArchiveLifecycleStatus(device.status);
}

/**
 * Whether a device shows the outdated-agent mark (`DeviceOutdatedIcon`): the server flags its client as outdated, and
 * the device is not an archive or about to become one, where a reinstall would bring it back. The one rule every view
 * reads, the mark itself included.
 */
export function showsOutdatedAgentMark(
  clientOutdated: boolean | null | undefined,
  status: string | null | undefined,
): boolean {
  return clientOutdated === true && !isArchiveLifecycleStatus(status);
}

/**
 * The statuses a list narrowed by agent version asks for, and that its Outdated / Up to date counts are taken under.
 *
 * The server's `clientOutdated` reads the version alone, but in the lifecycle display an archive device never shows
 * the outdated mark (`showsOutdatedAgentMark`): a pending-deletion device on an old client would be listed as Outdated
 * with no mark in its row. So the archive statuses are dropped, from both sides, and the two counts add up to the
 * devices the narrowing can list. Statuses that are ALL archive ones stay as they are: the server reads an empty list
 * as no status filter at all, which would list every device. The legacy display tags every outdated device OUTDATED,
 * archive ones included (`deviceLifecycleTagProps`), so its statuses stay too.
 *
 * UI values in, UI values out (MANAGED stays MANAGED; `expandDeviceStatuses` runs where the query is built).
 */
export function agentVersionStatuses(statuses: readonly string[], display: DeviceStatusDisplay): string[] {
  if (display === 'legacy') return [...statuses];
  const markable = statuses.filter(status => showsOutdatedAgentMark(true, status));
  return markable.length > 0 ? markable : [...statuses];
}

/**
 * Statuses that are hidden by default (for documentation/reference)
 */
export const HIDDEN_DEVICE_STATUSES = [DEVICE_STATUS.ARCHIVED, DEVICE_STATUS.DELETED] as const;

export type HiddenDeviceStatus = (typeof HIDDEN_DEVICE_STATUSES)[number];
