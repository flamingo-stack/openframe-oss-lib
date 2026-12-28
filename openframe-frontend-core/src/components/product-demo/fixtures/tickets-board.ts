import { columnFromTicketStatus, type BoardColumnDef, type BoardTicket } from '../../features/board';
import type { DemoCast, DemoPerson } from '../cast';
import type { DemoCustomerSeat, DemoDeviceKey } from './shared';

function ticket(
  id: string,
  title: string,
  status: string,
  rest: Omit<BoardTicket, 'id' | 'title' | 'status' | 'ticketNumber'> & { ticketNumber?: string },
): BoardTicket {
  return { id, title, status, ticketNumber: rest.ticketNumber ?? '', ...rest };
}

/** The device a ticket is about, with the customer it belongs to. */
const about = (cast: DemoCast, key: DemoDeviceKey) => {
  const { hostname, organization } = cast.device(key);
  return { deviceHostnames: [hostname], organizationName: organization.name };
};

const assignee = ({ id, name, initials, avatarUrl }: DemoPerson) => ({ id, name, initials, avatarUrl });

/**
 * A help desk mid-morning: Fae opened and closed most of it, one ticket waits
 * for a technician's approval, and the technicians hold what needs a person.
 */
export function buildTicketsBoardFixture(cast: DemoCast): BoardColumnDef[] {
  const customer = (seat: DemoCustomerSeat) => cast.organization(seat).name;
  const first = assignee(cast.technician(0));
  const second = assignee(cast.technician(1));
  return [
    columnFromTicketStatus('ACTIVE', [
      ticket('tk-1051', 'Printer offline at the front desk', 'ACTIVE', {
        ticketNumber: '1051',
        agent: 'fae',
        ...about(cast, 'frontDesk'),
        priority: 'medium',
        hasNewMessage: true,
        activity: { kind: 'ai-working' },
      }),
      ticket('tk-1052', 'New hire starts Monday', 'ACTIVE', {
        ticketNumber: '1052',
        agent: 'mingo',
        organizationName: customer(0),
        priority: 'low',
        tags: ['onboarding'],
      }),
    ]),
    columnFromTicketStatus('TECH_REQUIRED', [
      ticket('tk-1049', `Acrobat Pro for ${cast.device('mac3').organization.user.firstName}`, 'TECH_REQUIRED', {
        ticketNumber: '1049',
        agent: 'fae',
        ...about(cast, 'mac3'),
        priority: 'high',
        assignees: [first],
        pendingApproval: {
          id: 'approval-1049',
          approvalType: 'INSTALL',
          explanation: 'Install Adobe Acrobat Pro (paid license)',
        },
      }),
      ticket('tk-1050', 'VPN keeps dropping on the train', 'TECH_REQUIRED', {
        ticketNumber: '1050',
        agent: 'fae',
        ...about(cast, 'laptop1'),
        priority: 'medium',
        assignees: [second],
        escalatedByUser: true,
      }),
    ]),
    columnFromTicketStatus('ON_HOLD', [
      ticket('tk-1046', 'Replace the conference room display', 'ON_HOLD', {
        ticketNumber: '1046',
        organizationName: customer(4),
        priority: 'low',
        assignees: [second],
        activity: { kind: 'waiting-external' },
      }),
    ]),
    columnFromTicketStatus(
      'RESOLVED',
      [
        ticket('tk-1048', 'Slow laptop', 'RESOLVED', {
          ticketNumber: '1048',
          agent: 'fae',
          ...about(cast, 'laptop1'),
        }),
        ticket('tk-1047', 'Teams will not open', 'RESOLVED', {
          ticketNumber: '1047',
          agent: 'fae',
          ...about(cast, 'mac3'),
        }),
        ticket('tk-1045', 'Turned the firewall back on', 'RESOLVED', {
          ticketNumber: '1045',
          agent: 'mingo',
          ...about(cast, 'laptop2'),
        }),
      ],
      { total: 14 },
    ),
  ];
}
