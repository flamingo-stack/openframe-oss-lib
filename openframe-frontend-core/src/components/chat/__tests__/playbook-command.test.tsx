import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { createMingoDecoder } from '../../../chat-protocol/message-decoder';
import { ChatMessageEnhanced } from '../chat-message-enhanced';
import { createMingoGraphqlHistory } from '../engine/mingo-graphql-history';
import { createChatStreamReducer } from '../stream/chat-stream-reducer';
import { processHistoricalMessages } from '../utils/process-historical-messages';

const WORDS = 'My laptop is slow.';
const COMMAND = '/slow-laptop';
const row = (over: object) => (
  <ChatMessageEnhanced
    role="user"
    parts={[{ type: 'text', text: WORDS }]}
    timestamp={new Date('2026-12-19T20:00:00')}
    {...over}
  />
);

describe('the playbook a quick action started with a message', () => {
  it('is read with the history only where it is asked for', async () => {
    const post = vi.fn().mockResolvedValue({ messages: null });

    await createMingoGraphqlHistory(post)({ dialogId: 'd' });
    expect(post.mock.lastCall?.[0]).not.toContain('playbookCommand');

    await createMingoGraphqlHistory(post, { playbookCommand: () => true })({ dialogId: 'd' });
    expect(post.mock.lastCall?.[0]).toContain('playbookCommand');
  });

  it('is kept on the message, live and from the history', () => {
    const live = createMingoDecoder().decode({ type: 'MESSAGE_REQUEST', text: WORDS, playbookCommand: COMMAND });
    expect(live.chunks).toMatchObject([{ data: { text: WORDS, playbookCommand: COMMAND } }]);

    const { messages } = processHistoricalMessages([
      {
        id: 'u1',
        createdAt: '2026-12-19T20:00:00Z',
        owner: { type: 'CLIENT' },
        parts: [{ type: 'TEXT', text: WORDS, playbookCommand: COMMAND }],
      },
    ]);
    expect(messages[0]?.metadata?.playbookCommand).toBe(COMMAND);
  });

  it('lands on the row the operator already sees when their own send comes back', () => {
    const reducer = createChatStreamReducer({ ownEchoIncludesAdmin: true });
    reducer.pushOptimisticSend(WORDS);
    reducer.apply(
      createMingoDecoder().decode({
        type: 'MESSAGE_REQUEST',
        text: WORDS,
        ownerType: 'ADMIN',
        playbookCommand: COMMAND,
      }),
    );
    const sent = reducer.state.messages.filter(m => m.role === 'user');
    expect(sent).toHaveLength(1);
    expect(sent[0]?.metadata?.playbookCommand).toBe(COMMAND);
  });

  it('leaves the answer in the bubble already waiting for it', () => {
    const reducer = createChatStreamReducer({ ownEchoIncludesAdmin: true });
    const decoder = createMingoDecoder();
    reducer.pushOptimisticSend(WORDS);
    const waiting = reducer.state.writingMessageId;
    reducer.apply(
      decoder.decode({ type: 'MESSAGE_REQUEST', text: WORDS, ownerType: 'ADMIN', playbookCommand: COMMAND }),
    );
    expect(waiting).toBeTruthy();
    expect(reducer.state.writingMessageId).toBe(waiting);
    reducer.apply(decoder.decode({ type: 'MESSAGE_START' }));
    reducer.apply(decoder.decode({ type: 'TEXT', text: 'Done.' }));
    expect(reducer.state.messages.map(m => m.role)).toEqual(['user', 'assistant']);
  });

  it('is written beside the time for an operator, by its name alone', () => {
    render(row({ playbookCommand: `${COMMAND} ACME-LT-042` }));
    expect(screen.getByText(/· \/slow-laptop$/)).toBeTruthy();
  });

  it.each([
    ['/devices disk-scan', '/devices disk-scan'],
    ['/devices disk-scan [ACME-LT-042](record://device/d-1)', '/devices disk-scan'],
    ['/slow-laptop [ACME-LT-042](record://device/d-1)', '/slow-laptop'],
  ])('names a playbook of a command by both its names: %s', (playbookCommand, written) => {
    render(row({ playbookCommand }));
    expect(screen.getByText(text => text.endsWith(` · ${written}`))).toBeTruthy();
  });

  it('is never written to the end user, nor where the message is the command itself', () => {
    render(row({ playbookCommand: COMMAND, approvalVariant: 'client' }));
    render(row({ playbookCommand: COMMAND, parts: [{ type: 'text', text: `${COMMAND} ACME-LT-042` }] }));
    render(row({ playbookCommand: `${COMMAND} 0a3d99bf`, parts: [{ type: 'text', text: `${COMMAND} ACME-LT-042` }] }));
    expect(screen.queryByText(/· \/slow-laptop/)).toBeNull();
  });
});
