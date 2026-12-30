import { logSeverityVariant, type LogDrawerProps, type LogsTableViewProps, type UiLogEntry } from '../../features/logs';
import type { DeviceCardProps } from '../../ui/device-card';
import type { DemoCast, DemoOrganization } from '../cast';
import { type DemoDeviceKey, demoMinutesAgo } from './shared';

const DAY = new Intl.DateTimeFormat('en-US', { dateStyle: 'short', timeZone: 'UTC' });
const TIME = new Intl.DateTimeFormat('en-US', { timeStyle: 'short', timeZone: 'UTC' });

/** The table's own date and time rendering, pinned to one locale and zone so it never drifts. */
function displayTime(iso: string): string {
  const date = new Date(iso);
  return `${DAY.format(date)} ${TIME.format(date)}`;
}

function entry(
  logId: string,
  minutesAgo: number,
  severity: 'INFO' | 'WARNING' | 'ERROR',
  toolType: string,
  device: UiLogEntry['device'],
  summary: string,
): UiLogEntry {
  return {
    id: logId,
    logId,
    timestamp: displayTime(demoMinutesAgo(minutesAgo)),
    status: { label: severity, variant: logSeverityVariant(severity) },
    source: { name: toolType, toolType },
    device,
    description: { title: summary },
  };
}

/** A system event has no device: the API sends the literal the table maps to "System". */
const system = (organization: DemoOrganization) => ({ name: 'null', organization: organization.name });

/** What the Logs page is searched for in the picture: the rows below are what answers it. */
export const LOGS_FIXTURE_SEARCH = 'sign-in';

/** The device of the entry that is open. */
const SELECTED_DEVICE = 'laptop1';

/** A day of sign-ins across the customers: one worth a look, a burst of failures, the rest routine. */
function signIns(cast: DemoCast): UiLogEntry[] {
  const on = (key: DemoDeviceKey) => {
    const { hostname, organization } = cast.device(key);
    return { name: hostname, organization: organization.name };
  };
  return [
    entry('evt-8f3a61c2', 52, 'ERROR', 'FLEET_MDM', on(SELECTED_DEVICE), 'Sign-in from new country'),
    entry(
      'evt-8f3a5d07',
      96,
      'WARNING',
      'OPENFRAME_RMM',
      system(cast.organization(1)),
      '27 failed sign-ins for one account in 10 minutes',
    ),
    entry('evt-8f3a4b90', 171, 'INFO', 'FLEET_MDM', on('mac3'), 'Sign-in from a new device, approved with MFA'),
    entry(
      'evt-8f3a3e15',
      233,
      'INFO',
      'OPENFRAME_RMM',
      system(cast.organization(0)),
      'Sign-in blocked: the source address is on the block list',
    ),
    entry('evt-8f3a2c44', 318, 'INFO', 'FLEET_MDM', on('frontDesk'), 'Sign-in after a password reset'),
    entry('evt-8f3a1a02', 402, 'INFO', 'MESHCENTRAL', on('server'), 'Technician sign-in to a remote session'),
    entry('evt-8f3a0b7e', 487, 'INFO', 'FLEET_MDM', on('laptop2'), 'Sign-in from the office network'),
    entry('evt-8f39f951', 561, 'INFO', 'FLEET_MDM', on('reception'), 'Sign-in from the office network'),
  ];
}

export interface LogsFixture {
  entries: UiLogEntry[];
  /** The filters the column headers offer. */
  facets: NonNullable<LogsTableViewProps['facets']>;
  /** The entry open in the Log Details drawer. */
  selected: UiLogEntry;
  /** The drawer's text for it, as the product prints a log: what happened and to whom (its id, source and device are the fields under it). */
  selectedDetails: Extract<LogDrawerProps['description'], string>;
  /** The device card pinned under it. */
  selectedDevice: Pick<DeviceCardProps, 'device' | 'statusTag'>;
}

export function buildLogsFixture(cast: DemoCast): LogsFixture {
  const entries = signIns(cast);
  const { id, hostname, organization } = cast.device(SELECTED_DEVICE);
  const customers = ([0, 1, 2, 3, 5] as const).map(cast.organization);
  return {
    entries,
    facets: {
      severities: ['ERROR', 'WARNING', 'INFO'],
      toolTypes: ['FLEET_MDM', 'OPENFRAME_RMM', 'MESHCENTRAL'],
      organizations: customers.map(customer => ({ id: customer.id, label: customer.name, value: customer.id })),
    },
    selected: entries[0],
    selectedDetails: [
      'Event Type: sign-in',
      'Message: Sign-in from new country',
      `Details: ${organization.user.name} signed in on ${hostname} from a country not seen for this account before.`,
    ].join('\n'),
    selectedDevice: {
      device: {
        id,
        machineId: id,
        name: hostname,
        organization: organization.name,
        lastSeen: demoMinutesAgo(3),
        operatingSystem: 'windows',
      },
      statusTag: { label: 'ONLINE', variant: 'success' },
    },
  };
}
