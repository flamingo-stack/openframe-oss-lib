/** The product screens' places: which customers, people and devices each one shows. Who fills them is the cast (`../cast`). */

/** A customer's place on a screen: six customers, then the two companies whose technicians do the work. */
export type DemoCustomerSeat = 0 | 1 | 2 | 3 | 4 | 5;
export type DemoTechnicianSeat = 0 | 1;
export const DEMO_CUSTOMER_SEATS = 6;
/** Companies a screen needs: its customers, and two more for the technicians (nobody works for a customer they look after). */
export const DEMO_COMPANIES_PER_SCREEN = DEMO_CUSTOMER_SEATS + 2;

type DemoOs = 'WINDOWS' | 'MAC_OS' | 'LINUX';

interface DemoDevicePlace {
  customer: DemoCustomerSeat;
  os: DemoOs;
  /** The part of its name that says whose it is or where it stands: one of `places`, or the first name of who uses it. */
  places?: readonly string[];
  /** The part that says which one: one of these. */
  models: readonly string[];
}

const WINDOWS_LAPTOPS = ['T14', 'XPS', 'X1', 'SURFACE', 'THINKPAD'];

/** The devices of the screens. `laptop<n>` and `mac3` are named after the person who uses them, at customer `n`. */
export const DEMO_DEVICES = {
  frontDesk: { customer: 2, os: 'WINDOWS', places: ['FRONTDESK'], models: ['LT01', 'LT02', 'LT03', 'LT04'] },
  reception: { customer: 0, os: 'WINDOWS', places: ['RECEPTION'], models: ['01', '02', '03'] },
  office: {
    customer: 5,
    os: 'WINDOWS',
    places: ['OFFICE', 'BACKOFFICE', 'MEETING', 'WORKROOM'],
    models: ['PC01', 'PC02', 'PC03', 'PC04'],
  },
  server: {
    customer: 5,
    os: 'LINUX',
    places: ['BUILD', 'FILE', 'APP', 'DB'],
    models: ['SRV-01', 'SRV-02', 'SRV-03'],
  },
  laptop0: { customer: 0, os: 'WINDOWS', models: WINDOWS_LAPTOPS },
  laptop1: { customer: 1, os: 'WINDOWS', models: WINDOWS_LAPTOPS },
  laptop2: { customer: 2, os: 'WINDOWS', models: WINDOWS_LAPTOPS },
  mac3: { customer: 3, os: 'MAC_OS', models: ['MBA', 'MBP'] },
  laptop4: { customer: 4, os: 'WINDOWS', models: WINDOWS_LAPTOPS },
} as const satisfies Record<string, DemoDevicePlace>;

export type DemoDeviceKey = keyof typeof DEMO_DEVICES;

/**
 * The fleet the Devices screen lists, in its order: each device with its kind, whether it is online now and how long
 * ago it was seen (every one is MANAGED). The fixture builds its rows from it, and the screen's loading state counts
 * its rows from it, so the two always draw the same number of rows.
 */
export const DEMO_FLEET = [
  { device: 'frontDesk', type: 'laptop', connectivity: 'ONLINE', lastSeenMinutesAgo: 2 },
  { device: 'reception', type: 'desktop', connectivity: 'OFFLINE', lastSeenMinutesAgo: 190 },
  { device: 'mac3', type: 'laptop', connectivity: 'ONLINE', lastSeenMinutesAgo: 1 },
  { device: 'server', type: 'server', connectivity: 'ONLINE', lastSeenMinutesAgo: 1 },
  { device: 'laptop2', type: 'laptop', connectivity: 'OFFLINE', lastSeenMinutesAgo: 64 },
  { device: 'laptop1', type: 'laptop', connectivity: 'ONLINE', lastSeenMinutesAgo: 3 },
  { device: 'laptop0', type: 'laptop', connectivity: 'ONLINE', lastSeenMinutesAgo: 6 },
  { device: 'laptop4', type: 'laptop', connectivity: 'ONLINE', lastSeenMinutesAgo: 2 },
] as const satisfies readonly {
  device: DemoDeviceKey;
  type: 'laptop' | 'desktop' | 'server';
  connectivity: 'ONLINE' | 'OFFLINE';
  lastSeenMinutesAgo: number;
}[];

/** The OS the Devices screen's search answers, and how many fleet devices run it (the rows the search shows). */
export const DEMO_FLEET_SEARCH_OS = 'WINDOWS';
export const DEMO_FLEET_SEARCH_ROWS = DEMO_FLEET.filter(
  entry => DEMO_DEVICES[entry.device].os === DEMO_FLEET_SEARCH_OS,
).length;

/**
 * A fixed "now" for relative times, so a screen reads the same on every render
 * and never drifts between the server and the browser.
 */
export const DEMO_NOW = '2026-10-06T14:05:00.000Z';

/** The demo day as a local calendar day, so a date field reads the same in every timezone. */
export function demoDay(): Date {
  const [year, month, day] = DEMO_NOW.slice(0, 10).split('-').map(Number);
  return new Date(year, month - 1, day);
}

/** An instant `minutes` before {@link DEMO_NOW}. */
export function demoMinutesAgo(minutes: number): string {
  return new Date(Date.parse(DEMO_NOW) - minutes * 60_000).toISOString();
}
