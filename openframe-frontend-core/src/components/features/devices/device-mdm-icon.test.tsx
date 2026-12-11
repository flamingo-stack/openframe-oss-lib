import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it } from 'vitest';
import { EraserIcon, LockIcon } from '../../icons-v2-generated';
import { DeviceMdmIcon, showsDeviceMdmMark } from './device-mdm-icon';
import { DeviceStatusDisplayProvider } from './device-status-display';
import { DevicesTableBody } from './devices-table-body';
import { DeviceNameGridCell } from './devices-table-columns';
import { DevicesViewConfigProvider } from './devices-view-config';
import type { DeviceRow } from './types';

/**
 * The Windows MDM mark after a device's name (Figma 5582-182531, 5994-231820): a lock or a wipe, sent or done. Only the
 * locks have a tooltip in the design; the erasers' copy is not drawn yet.
 */

const LOCKED_HINT = 'Locked with BitLocker: waiting for the recovery key.';
const LOCK_SENT_HINT = "Lock sent: NW-LT-011 locks the next time it's online.";
/** The name as its own text node: the sent lock's label names the device too, so a bare search finds the mark. */
const NAME_TEXT = '>NW-LT-011<';
const OUTDATED_HINT = 'Outdated agent. Reinstall it to keep this device connected.';

const MARKS = [
  { status: 'LOCKED', name: LOCKED_HINT, Icon: LockIcon, tone: 'text-ods-error', tooltip: true },
  { status: 'LOCK_PENDING', name: LOCK_SENT_HINT, Icon: LockIcon, tone: 'text-ods-warning', tooltip: true },
  { status: 'WIPED', name: 'Wiped', Icon: EraserIcon, tone: 'text-ods-text-panel-secondary', tooltip: false },
  { status: 'WIPE_PENDING', name: 'Wipe sent', Icon: EraserIcon, tone: 'text-ods-warning', tooltip: false },
] as const;

/** Every other `MdmStatus`, a value this build does not know, prototype keys and a case it does not match. */
const NO_MARK = [
  'ENROLLED',
  'PENDING',
  'LEAVING',
  'REMOVED',
  'NOT_SUPPORTED',
  'OTHER_MDM',
  'SOMETHING_NEW',
  'locked',
  'toString',
  'constructor',
  '',
  null,
  undefined,
];

function device(overrides: Partial<DeviceRow> = {}): DeviceRow {
  return {
    id: 'd-1',
    machineId: 'm-1',
    hostname: 'nw-lt-011-host',
    nickname: 'NW-LT-011',
    status: 'MANAGED',
    connectivity: 'OFFLINE',
    last_seen: '2026-11-27T09:41:00Z',
    ...overrides,
  };
}

/** The rendered markup: what a role-less part (the name's line, the mark's slot) is checked in. */
function markup(container: HTMLElement): string {
  return container.innerHTML;
}

const legacy = ({ children }: { children: ReactNode }) => (
  <DeviceStatusDisplayProvider display="legacy">{children}</DeviceStatusDisplayProvider>
);

const withHref = ({ children }: { children: ReactNode }) => (
  <DevicesViewConfigProvider value={{ getDeviceHref: d => `/devices/${d.machineId}` }}>
    {children}
  </DevicesViewConfigProvider>
);

describe('DeviceMdmIcon', () => {
  it('draws nothing for a status without a mark', () => {
    for (const status of NO_MARK) {
      expect(showsDeviceMdmMark(status)).toBe(false);
      const { container, unmount } = render(<DeviceMdmIcon mdmStatus={status} deviceName="NW-LT-011" />);
      expect(markup(container)).toBe('');
      unmount();
    }
  });

  for (const { status, name, Icon, tone } of MARKS) {
    it(`${status}: a 16px ${Icon.name} in ${tone}, named "${name}"`, async () => {
      expect(showsDeviceMdmMark(status)).toBe(true);
      const expected = markup(render(<Icon size={16} />).container);
      render(<DeviceMdmIcon mdmStatus={status} deviceName="NW-LT-011" />);
      const icon = screen.getByRole('img', { name });
      expect(icon.className).toContain(tone);
      // Loaded by name: a 16px box until the icon's module arrives.
      await waitFor(() => expect(icon.innerHTML).toBe(expected));
    });
  }

  for (const { status, name } of MARKS.filter(mark => mark.tooltip)) {
    it(`${status}: its tooltip, its name, opens on keyboard focus`, async () => {
      render(<DeviceMdmIcon mdmStatus={status} deviceName="NW-LT-011" />);
      const icon = screen.getByRole('img', { name });
      expect(icon.tabIndex).toBe(0);
      fireEvent.focusIn(icon);
      expect(await screen.findByRole('tooltip')).toHaveTextContent(name);
    });
  }

  for (const { status, name } of MARKS.filter(mark => !mark.tooltip)) {
    it(`${status}: no tooltip and no focus stop`, () => {
      render(<DeviceMdmIcon mdmStatus={status} deviceName="NW-LT-011" />);
      const icon = screen.getByRole('img', { name });
      expect(icon).not.toHaveAttribute('tabindex');
      fireEvent.focusIn(icon);
      fireEvent.pointerDown(icon, { pointerType: 'touch' });
      expect(screen.queryByRole('tooltip')).toBeNull();
    });
  }

  it("names the device in a sent lock's tooltip", async () => {
    render(<DeviceMdmIcon mdmStatus="LOCK_PENDING" deviceName="HL-WS-210" />);
    fireEvent.pointerDown(screen.getByRole('img'), { pointerType: 'touch' });
    expect(await screen.findByRole('tooltip')).toHaveTextContent(
      "Lock sent: HL-WS-210 locks the next time it's online.",
    );
  });
});

describe('the DEVICE cell in the lifecycle display, both renderers', () => {
  for (const layout of ['cards', 'grid'] as const) {
    for (const { status, name } of MARKS) {
      it(`${layout}: ${status} draws its mark after the name`, () => {
        const { container } = render(<DevicesTableBody devices={[device({ mdmStatus: status })]} layout={layout} />);
        const html = markup(container);
        expect(screen.getByRole('img', { name })).toBeTruthy();
        expect(html.indexOf(NAME_TEXT)).not.toBe(-1);
        expect(html.indexOf(NAME_TEXT)).toBeLessThan(html.indexOf(`data-device-mdm="${status}"`));
      });
    }

    it(`${layout}: names a device without a nickname by its hostname, as its row does`, () => {
      const { container } = render(
        <DevicesTableBody devices={[device({ mdmStatus: 'LOCK_PENDING', nickname: null })]} layout={layout} />,
      );
      expect(markup(container)).toContain('>nw-lt-011-host<');
      expect(
        screen.getByRole('img', { name: "Lock sent: nw-lt-011-host locks the next time it's online." }),
      ).toBeTruthy();
    });

    it(`${layout}: the name, then the tag, then the MDM mark, then the outdated mark`, () => {
      const { container } = render(
        <DevicesTableBody
          devices={[device({ status: 'PENDING', mdmStatus: 'LOCKED', clientOutdated: true })]}
          layout={layout}
        />,
      );
      const html = markup(container);
      const order = [
        html.indexOf(NAME_TEXT),
        html.indexOf('>PENDING<'),
        html.indexOf('data-device-mdm="LOCKED"'),
        html.indexOf('data-device-outdated'),
      ];
      expect(order.every(index => index !== -1)).toBe(true);
      expect(order).toEqual([...order].sort((a, b) => a - b));
      expect(screen.getByRole('img', { name: LOCKED_HINT })).toBeTruthy();
      expect(screen.getByRole('img', { name: OUTDATED_HINT })).toBeTruthy();
    });

    it(`${layout}: a status without a mark draws none`, () => {
      const { container } = render(<DevicesTableBody devices={[device({ mdmStatus: 'ENROLLED' })]} layout={layout} />);
      expect(markup(container)).not.toContain('data-device-mdm');
    });

    it(`${layout}: a click on a lock does not follow the row's link`, () => {
      render(<DevicesTableBody devices={[device({ mdmStatus: 'LOCKED' })]} layout={layout} />, { wrapper: withHref });
      // `fireEvent` answers false when the click's default (following the link) was prevented.
      expect(fireEvent.click(screen.getByRole('img', { name: LOCKED_HINT }))).toBe(false);
    });

    it(`${layout}: the legacy display draws no MDM mark, as it draws no name marks`, () => {
      const { container } = render(<DevicesTableBody devices={[device({ mdmStatus: 'LOCKED' })]} layout={layout} />, {
        wrapper: legacy,
      });
      expect(markup(container)).not.toContain('data-device-mdm');
    });
  }

  it('grid: keeps the unread mark last, after the MDM mark', () => {
    const { container } = render(
      <DevicesTableBody devices={[device({ mdmStatus: 'WIPED', unreadNotificationCount: 1 })]} layout="grid" />,
    );
    const html = markup(container).slice(markup(container).indexOf('data-grid-body'));
    expect(html).toMatch(/data-part="mark"[\s\S]*data-device-mdm="WIPED"[\s\S]*data-part="trailing"/);
  });

  it('a list with its own status column (`statusAdornments={false}`) draws no MDM mark', () => {
    const { container } = render(
      <DeviceNameGridCell device={device({ mdmStatus: 'LOCKED' })} statusAdornments={false} />,
    );
    expect(markup(container)).not.toContain('data-device-mdm');
  });
});
