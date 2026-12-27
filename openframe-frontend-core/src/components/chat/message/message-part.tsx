import type { ComponentType } from 'react';

import type { ChatPart } from '../../../chat-protocol/chat-message';
import { AppliedRulesNote } from '../applied-rules-note';
import { AskDisplay } from '../ask-display';
import {
  CHAT_MESSAGE_SEGMENTS_CLASS,
  CHAT_MESSAGE_USER_BUBBLE_CLASS,
  CHAT_MESSAGE_USER_ROW_CLASS,
} from '../chat-message-layout';
import { ContextCompactionDisplay } from '../context-compaction-display';
import { ErrorMessageDisplay } from '../error-message-display';
import { EscalationOfferMessage } from '../escalation-offer-message';
import { PlaybookInputsCard } from '../playbook-inputs-card';
import { SuggestionsDisplay } from '../suggestions-display';
import { ThinkingDisplay } from '../thinking-display';
import { TicketEscalatedMessage } from '../ticket-escalated-message';
import { TicketEventMessage } from '../ticket-event-message';
import { boundTo } from './bound-action';
import { ChatFileParts } from './file-parts';
import type { MessageBodyView, PartViewProps } from './message-body.types';
import { PlaybookPartView } from './playbook-part-view';
import { TextPartView } from './text-part-view';
import { ToolPartView } from './tool-part-view';

/** How each kind of part is drawn. A kind that is not here draws nothing: a source is a chip, an email's envelope is
 *  drawn with its body. */
const PART_VIEWS: { [T in ChatPart['type']]?: ComponentType<PartViewProps<T>> } = {
  text: TextPartView,
  'dynamic-tool': ToolPartView,
  'data-playbook-steps': PlaybookPartView,
  // In the bubble of the text beside it. A message of attachments alone has a bubble of its own.
  file: ({ part, view: { files, lastTextIndex, markdown } }) =>
    lastTextIndex !== -1 || part !== files[0] ? null : (
      <div className={CHAT_MESSAGE_USER_ROW_CLASS}>
        <div className={CHAT_MESSAGE_USER_BUBBLE_CLASS}>
          <ChatFileParts files={files} componentOverrides={markdown} />
        </div>
      </div>
    ),
  // Only a run's head draws: the tail parts are pages of the card already drawn above them.
  'data-ask': ({ index, view }) => {
    const run = view.askRuns.get(index);
    return run ? <AskDisplay cards={run} onSelect={view.actions?.selectAsk} /> : null;
  },
  'data-suggestions': ({ part, view }) => <SuggestionsDisplay data={part.data} onPick={view.actions?.pickSuggestion} />,
  'data-applied-rules': ({ part }) => <AppliedRulesNote messageId={part.data.messageId} rules={part.data.rules} />,
  'data-playbook-inputs': ({ part, view }) => (
    <PlaybookInputsCard data={part.data} onStart={view.actions?.continuePlaybook} />
  ),
  'data-escalation-offer': ({ part, view: { actions } }) => (
    <EscalationOfferMessage
      data={{ offerId: part.id, text: part.data.text ?? '', origin: part.data.origin }}
      status={part.data.status}
      resolvedByName={part.data.resolvedByName}
      onApprove={boundTo(actions?.approveEscalation, part.id)}
      onReject={boundTo(actions?.rejectEscalation, part.id)}
    />
  ),
  'data-ticket-escalated': ({ part, view }) => <TicketEscalatedMessage data={part.data} timestamp={view.timestamp} />,
  // The card's own event time: the message's is its turn's FIRST row and lags every later lifecycle event.
  'data-ticket-event': ({ part, view }) => (
    <TicketEventMessage
      data={part.data}
      timestamp={part.data.occurredAt ? new Date(part.data.occurredAt) : view.timestamp}
    />
  ),
  'data-error': ({ part }) => <ErrorMessageDisplay title={part.data.title} details={part.data.details} />,
  'data-context-compaction': ({ part }) => <ContextCompactionDisplay status={part.data.status} />,
  // How the assistant reasons is the operator's to read, never the end client's.
  reasoning: ({ part, index, view }) =>
    view.approvalVariant === 'client' ? null : (
      <ThinkingDisplay text={part.text} isStreaming={view.isTyping && index === view.parts.length - 1} />
    ),
  // Drawn where it sits: between the text around the call.
  'data-record-cards': ({ index, view }) => {
    const cards = view.recordCards.get(index);
    return cards ? (
      <div className={CHAT_MESSAGE_SEGMENTS_CLASS} data-testid="chat-record-cards">
        {cards.map(card => (
          <div key={`r-${card.key}`}>{card.node}</div>
        ))}
      </div>
    ) : null;
  },
};

/** One part of a message where it belongs: in the body, in its step, or in a fold. */
export function MessagePart({ index, view }: { index: number; view: MessageBodyView }) {
  const part = view.parts[index];
  const View = PART_VIEWS[part.type] as ComponentType<PartViewProps<ChatPart['type']>> | undefined;
  return View ? <View part={part} index={index} view={view} /> : null;
}
