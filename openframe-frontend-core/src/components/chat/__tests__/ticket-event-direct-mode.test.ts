/**
 * A ticket event (reopened, resolved) is the ticket's, not the assistant's: a chat a person took over draws its card
 * live, as the history does, so the page needs no read of the thread to show it.
 */

import { describe, expect, it } from 'vitest';
import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { createMingoDecoder } from '../../../chat-protocol/message-decoder';
import { createChatStreamReducer } from '../stream/chat-stream-reducer';

function setup(isDirectMode: boolean) {
  const reducer = createChatStreamReducer({ isDirectMode });
  const decoder = createMingoDecoder();
  const feed = (chunks: unknown[]) => {
    for (const chunk of chunks) reducer.apply(decoder.decode(chunk));
  };
  return { reducer, feed };
}

const eventKinds = (messages: readonly ChatMessage[]) =>
  messages.flatMap(message =>
    message.parts.flatMap(part => (part.type === 'data-ticket-event' ? [part.data.kind] : [])),
  );

describe('ticket event in a direct-mode chat', () => {
  it('draws the card the customer reopened the ticket with', () => {
    const { reducer, feed } = setup(true);
    feed([
      { type: 'DIRECT_MESSAGE', text: 'It broke again', ownerType: 'CLIENT', streamSeq: 5 },
      { type: 'TICKET_EVENT', kind: 'REOPENED', actorType: 'CLIENT', streamSeq: 6 },
    ]);
    expect(eventKinds(reducer.state.messages)).toEqual(['REOPENED']);
  });

  it('still drops what the assistant says', () => {
    const { reducer, feed } = setup(true);
    feed([
      { type: 'MESSAGE_START', streamSeq: 7 },
      { type: 'TEXT', text: 'I can help', streamSeq: 8 },
      { type: 'TICKET_EVENT', kind: 'RESOLVED', streamSeq: 9 },
    ]);
    expect(reducer.state.messages.flatMap(message => message.parts.map(part => part.type))).toEqual([
      'data-ticket-event',
    ]);
  });
});
