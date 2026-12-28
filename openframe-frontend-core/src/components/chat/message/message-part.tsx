import type { ReactNode } from 'react';

import type { ChatPart } from '../../../chat-protocol/chat-message';
import { AppliedRulesNote } from '../applied-rules-note';
import { ContextCompactionDisplay } from '../context-compaction-display';
import { ErrorMessageDisplay } from '../error-message-display';
import { PlaybookInputsCard } from '../playbook-inputs-card';
import { SuggestionsDisplay } from '../suggestions-display';
import { TicketEscalatedMessage } from '../ticket-escalated-message';
import { AskPartView } from './ask-part-view';
import { EscalationOfferPartView } from './escalation-offer-part-view';
import { FilePartView } from './file-part-view';
import type { MessageBodyView, PartViewProps } from './message-body.types';
import { PlaybookPartView } from './playbook-part-view';
import { ReasoningPartView } from './reasoning-part-view';
import { RecordCardsPartView } from './record-cards-part-view';
import { TextPartView } from './text-part-view';
import { TicketEventPartView } from './ticket-event-part-view';
import { ToolPartView } from './tool-part-view';

type DrawPart<T extends ChatPart['type']> = (props: PartViewProps<T>) => ReactNode;

/** What draws each kind of part. A kind that is not here draws nothing: a source is a chip, an email's envelope is drawn
 *  with its body. */
const DRAW_PART: { [T in ChatPart['type']]?: DrawPart<T> } = {
  text: props => <TextPartView {...props} />,
  'dynamic-tool': props => <ToolPartView {...props} />,
  'data-playbook-steps': props => <PlaybookPartView {...props} />,
  file: props => <FilePartView {...props} />,
  'data-ask': props => <AskPartView {...props} />,
  'data-suggestions': ({ part, view }) => <SuggestionsDisplay data={part.data} onPick={view.actions?.pickSuggestion} />,
  'data-applied-rules': ({ part }) => <AppliedRulesNote messageId={part.data.messageId} rules={part.data.rules} />,
  'data-playbook-inputs': ({ part, view }) => (
    <PlaybookInputsCard data={part.data} onStart={view.actions?.continuePlaybook} />
  ),
  'data-escalation-offer': props => <EscalationOfferPartView {...props} />,
  'data-ticket-escalated': ({ part, view }) => <TicketEscalatedMessage data={part.data} timestamp={view.timestamp} />,
  'data-ticket-event': props => <TicketEventPartView {...props} />,
  'data-error': ({ part }) => <ErrorMessageDisplay title={part.data.title} details={part.data.details} />,
  'data-context-compaction': ({ part }) => <ContextCompactionDisplay status={part.data.status} />,
  reasoning: props => <ReasoningPartView {...props} />,
  'data-record-cards': props => <RecordCardsPartView {...props} />,
};

/** One part of a message where it belongs: in the body, in its step, or in a fold. */
export function MessagePart({ index, view }: { index: number; view: MessageBodyView }) {
  const part = view.parts[index];
  const draw = DRAW_PART[part.type] as DrawPart<ChatPart['type']> | undefined;
  return draw?.({ part, index, view }) ?? null;
}
