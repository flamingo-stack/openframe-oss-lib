'use client';

import { cn } from '../../../utils/cn';
import { type IconRef, NamedIcon } from '../../chat/utils/icon-loading';
import { DEVICE_HINT_FOCUS_CLASS, DeviceStatusHint } from './device-status-hint';

/**
 * The MDM statuses (`DeviceMdm.status`) that draw a mark after a device's name: a lock or a wipe, sent or done
 * (Figma 5582-182531, 5994-231820). Every other status draws none.
 */
export const DEVICE_MDM_MARK_STATUS = {
  LOCK_PENDING: 'LOCK_PENDING',
  LOCKED: 'LOCKED',
  WIPE_PENDING: 'WIPE_PENDING',
  WIPED: 'WIPED',
} as const;

export type DeviceMdmMarkStatus = (typeof DEVICE_MDM_MARK_STATUS)[keyof typeof DEVICE_MDM_MARK_STATUS];

interface DeviceMdmMark {
  /** By name: its module loads the first time this mark is drawn. */
  icon: IconRef;
  /**
   * Locked is the error red and wiped the design's grey (system-greys/grey, the panel's secondary text). A sent lock
   * or wipe is the design's orange, which ODS does not have: it is drawn in the warning color, as the outdated-agent
   * mark the design draws in the same orange.
   */
  toneClass: string;
  /** The mark's accessible name; also its tooltip where the design draws one. */
  label: (deviceName: string) => string;
  /** The design draws no tooltip for either eraser: their accessible names are the device page's words for them. */
  tooltip: boolean;
}

const DEVICE_MDM_MARKS = {
  LOCK_PENDING: {
    icon: { set: 'LockIcon' },
    toneClass: 'text-ods-warning',
    label: deviceName => `Lock sent: ${deviceName} locks the next time it's online.`,
    tooltip: true,
  },
  LOCKED: {
    icon: { set: 'LockIcon' },
    toneClass: 'text-ods-error',
    label: () => 'Locked with BitLocker: waiting for the recovery key.',
    tooltip: true,
  },
  WIPE_PENDING: {
    icon: { set: 'EraserIcon' },
    toneClass: 'text-ods-warning',
    label: () => 'Wipe sent',
    tooltip: false,
  },
  WIPED: {
    icon: { set: 'EraserIcon' },
    toneClass: 'text-ods-text-panel-secondary',
    label: () => 'Wiped',
    tooltip: false,
  },
} satisfies Record<DeviceMdmMarkStatus, DeviceMdmMark>;

const MARK_STATUSES: readonly string[] = Object.values(DEVICE_MDM_MARK_STATUS);

function isMarkStatus(status: string | null | undefined): status is DeviceMdmMarkStatus {
  return status != null && MARK_STATUSES.includes(status);
}

/** Whether a device's MDM status draws a mark after its name. */
export function showsDeviceMdmMark(mdmStatus: string | null | undefined): boolean {
  return isMarkStatus(mdmStatus);
}

export interface DeviceMdmIconProps {
  /** The device's MDM status (`DeviceRow.mdmStatus`). Only a lock or a wipe, sent or done, draws a mark. */
  mdmStatus: string | null | undefined;
  /** The device's name as the list shows it (`getDeviceName`): a sent lock's tooltip names the device. */
  deviceName: string;
  className?: string;
}

/**
 * The MDM mark after a device's name (Figma 5582-182531, 5994-231820): a lock, red once locked and orange while the
 * lock is sent, or an eraser, grey once wiped and orange while the wipe is sent. A lock's tooltip opens on hover,
 * keyboard focus or tap and is its accessible name; a click or tap on it never opens the row or the card it sits in.
 * An eraser has no tooltip yet, so it takes no focus.
 */
export function DeviceMdmIcon({ mdmStatus, deviceName, className }: DeviceMdmIconProps) {
  if (!isMarkStatus(mdmStatus)) return null;
  const mark: DeviceMdmMark = DEVICE_MDM_MARKS[mdmStatus];
  const label = mark.label(deviceName);
  const icon = (
    <span
      role="img"
      // Focusable only with a tooltip, so a keyboard opens it as hover does.
      tabIndex={mark.tooltip ? 0 : undefined}
      aria-label={label}
      data-device-mdm={mdmStatus}
      className={cn(
        'inline-flex shrink-0 rounded-sm',
        mark.toneClass,
        mark.tooltip && DEVICE_HINT_FOCUS_CLASS,
        className,
      )}
    >
      <NamedIcon icon={mark.icon} size={16} />
    </span>
  );
  if (!mark.tooltip) return icon;
  return (
    <DeviceStatusHint content={label} side="top">
      {icon}
    </DeviceStatusHint>
  );
}
