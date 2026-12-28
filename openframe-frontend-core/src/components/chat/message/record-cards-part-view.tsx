import { CHAT_MESSAGE_SEGMENTS_CLASS } from '../chat-message-layout';
import type { PartViewProps } from './message-body.types';

/** The records an answer shows, drawn where it called for them: between the text around the call. */
export function RecordCardsPartView({ index, view }: PartViewProps<'data-record-cards'>) {
  const cards = view.recordCards.get(index);
  if (!cards) return null;
  return (
    <div className={CHAT_MESSAGE_SEGMENTS_CLASS} data-testid="chat-record-cards">
      {cards.map(card => (
        <div key={`r-${card.key}`}>{card.node}</div>
      ))}
    </div>
  );
}
