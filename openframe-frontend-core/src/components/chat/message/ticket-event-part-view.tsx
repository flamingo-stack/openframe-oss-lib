import { TicketEventMessage } from '../ticket-event-message';
import type { PartViewProps } from './message-body.types';

/** A ticket's news, at the event's own time: the message's is its turn's FIRST row and lags every later event. */
export function TicketEventPartView({ part, view }: PartViewProps<'data-ticket-event'>) {
  const { occurredAt } = part.data;
  return <TicketEventMessage data={part.data} timestamp={occurredAt ? new Date(occurredAt) : view.timestamp} />;
}
