import type { DeviceRow } from '../../features/devices';
import type { SelectedPackage, SoftwareActionFormProps, SoftwareScheduleTiming } from '../../features/software';
import type { DemoCast } from '../cast';
import { buildDevicesFixture } from './devices';
import { type DemoDeviceKey, demoDay } from './shared';

/** The catalog entry the row holds: WinGet's Google Chrome. */
const chrome: SelectedPackage = {
  id: 'Google.Chrome',
  name: 'Google Chrome',
  description: 'A fast, secure web browser built for the modern web',
  version: '141.0.7390.66',
  packageType: null,
};

const TONIGHT_11_PM = { value: '23:00', label: '11:00 PM' };

/** A fixed reading of the schedule fields: tonight's late slots, nothing in the past. */
export const SOFTWARE_DEMO_TIMING: SoftwareScheduleTiming = {
  timeReferenceOptions: [
    { value: 'SERVER', label: 'Your account timezone' },
    { value: 'DEVICE_LOCAL', label: 'Device local timezone' },
  ],
  getTimeOptions: () => [
    { value: '22:00', label: '10:00 PM' },
    { value: '22:30', label: '10:30 PM' },
    TONIGHT_11_PM,
    { value: '23:30', label: '11:30 PM' },
  ],
  getEarliestDay: demoDay,
  getStartError: () => undefined,
};

const initialValues: SoftwareActionFormProps['initialValues'] = {
  rows: [{ key: 'row-0', packageManager: 'WINGET', pkg: chrome }],
  mode: 'schedule',
  date: demoDay(),
  time: TONIGHT_11_PM.value,
  timeReference: 'SERVER',
};

/** The devices picked for the update. */
const PICKED: readonly DemoDeviceKey[] = ['reception', 'laptop1', 'frontDesk'];

/**
 * Chrome updated tonight at 11 PM on the Windows devices picked for it (WinGet
 * installs on Windows, so the picker offers the fleet's Windows devices), one
 * of them offline until it reconnects.
 */
export function buildSoftwareUpdateFixture(cast: DemoCast) {
  const devices: DeviceRow[] = buildDevicesFixture(cast).devices.filter(device => device.osType === 'WINDOWS');
  return {
    action: 'UPDATE',
    package: chrome,
    timing: SOFTWARE_DEMO_TIMING,
    initialValues,
    devices,
    selectedIds: new Set<string>(PICKED.map(key => cast.device(key).id)),
  } as const;
}
