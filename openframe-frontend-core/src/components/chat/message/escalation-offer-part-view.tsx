import { EscalationOfferMessage } from '../escalation-offer-message';
import { boundTo } from './bound-action';
import type { PartViewProps } from './message-body.types';

/** The offer to hand the chat to a person, with what was decided about it. */
export function EscalationOfferPartView({ part, view: { actions } }: PartViewProps<'data-escalation-offer'>) {
  const { text, origin, status, resolvedByName } = part.data;
  return (
    <EscalationOfferMessage
      data={{ offerId: part.id, text: text ?? '', origin }}
      status={status}
      resolvedByName={resolvedByName}
      onApprove={boundTo(actions?.approveEscalation, part.id)}
      onReject={boundTo(actions?.rejectEscalation, part.id)}
    />
  );
}
