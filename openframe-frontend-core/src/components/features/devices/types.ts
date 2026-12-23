import type { DeviceNameSource } from './device-name';

/** A tag on a device: one key and the values the device carries for it. */
export interface DeviceTag {
  tagId: string;
  key: string;
  description?: string;
  color?: string;
  values: string[];
  createdAt?: string;
}

/**
 * A device as the list views draw it: the plain fields a row, a card and a
 * picker read, and nothing a details page needs. The product's full device
 * record is a superset of this, so it is passed as is.
 */
export interface DeviceRow extends DeviceNameSource {
  id: string;
  /** The agent's id. Empty when the agent is not connected. */
  machineId: string;
  /** The lifecycle status: PENDING, MANAGED (legacy ONLINE / OFFLINE), PENDING_DELETION, ARCHIVED, DELETED. */
  status: string;
  /** ONLINE / OFFLINE right now, apart from the lifecycle. Absent or null reads as OFFLINE. */
  connectivity?: string | null;
  /** When the device was last seen, ISO. Two spellings, one per source. */
  last_seen?: string;
  lastSeen?: string;
  /** desktop / laptop / server / mobile / tablet. */
  type?: string;
  osType?: string;
  operating_system?: string;
  organizationId?: string;
  organization?: string;
  /** Primary contact of the customer: the CUSTOMER column's second line in the picker. */
  organizationEmail?: string;
  organizationImageUrl?: string | null;
  organizationImageHash?: string | null;
  tags?: DeviceTag[];
  /** Who the device is tied to in a directory: PRIMARY, SHARED or NONE. The USER column reads it. */
  directoryUserLink?: string;
  /** The primary user's name; only PRIMARY has one. */
  directoryUserName?: string | null;
  /** How many users are tied to it: "N recent users" when SHARED. */
  directoryUserCount?: number;
  /** The directories that know the device besides the agent. The SOURCES column reads it. */
  directorySources?: readonly string[];
  /** The viewer's unread notifications about this device. Absent or 0: no indicator. */
  unreadNotificationCount?: number;
  /**
   * The server's verdict that the device's OpenFrame client is below the supported version
   * (`Machine.clientOutdated`). The lists then show OUTDATED in place of the status. The
   * threshold is the server's: never derive this from a version string here.
   */
  clientOutdated?: boolean;
  /**
   * The device's MDM status (`Machine.mdm.status`), as the server derives it from enrollment, lock and wipe. A lock
   * or a wipe, sent or done (`DEVICE_MDM_MARK_STATUS`), draws a mark after the name in the lifecycle display; any
   * other value, or none, draws nothing.
   */
  mdmStatus?: string | null;
}

export interface DeviceFilterValue {
  value: string;
  count: number;
}

export interface DeviceFilterTag {
  value: string;
  label: string;
  count: number;
}

export interface TagFilterOption {
  key: string;
  value: string;
  count: number;
}

/** The facets behind the device filters, as the server counts them. */
export interface DeviceFilters {
  statuses: DeviceFilterValue[];
  /** ONLINE / OFFLINE counts; absent from a backend that has no connectivity facet. */
  connectivity?: DeviceFilterValue[];
  deviceTypes: DeviceFilterValue[];
  osTypes: DeviceFilterValue[];
  organizationIds: DeviceFilterTag[];
  tagKeys: TagFilterOption[];
  filteredCount: number;
  /** Behind the USER funnel; only hosts that draw the directory columns read it. */
  userLinks?: DeviceFilterValue[];
  /** Behind the SOURCES funnel; only hosts that draw the directory columns read it. */
  directorySources?: DeviceFilterValue[];
  /**
   * The outdated-client facet: the `"true"` and `"false"` options. Present only where the host asks
   * for it; the funnel then offers the Agent version group, Outdated with the `"true"` count and Up to date with the
   * `"false"` one.
   */
  clientOutdated?: DeviceFilterValue[];
  /**
   * The MDM status facet, by `DeviceMdm.status`. Present only where the host asks for it; the funnel then offers the
   * MDM group, Locked and Wiped, and leaves the facet's other rows out.
   */
  mdmStatuses?: DeviceFilterValue[];
}

/** What narrows a device list, in the backend's field names. */
export interface DeviceFilterInput {
  statuses?: string[];
  connectivity?: string[];
  deviceTypes?: string[];
  osTypes?: string[];
  organizationIds?: string[];
  tagKeys?: string[];
  tagValues?: string[];
  userLinks?: string[];
  directorySources?: string[];
  /** `true`: outdated clients only. `false`: supported or unknown versions only. Absent: no narrowing. */
  clientOutdated?: boolean;
  mdmStatuses?: string[];
}
