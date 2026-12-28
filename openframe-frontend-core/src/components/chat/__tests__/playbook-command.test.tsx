import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { createMingoDecoder } from '../../../chat-protocol/message-decoder';
import { ChatMessageEnhanced } from '../chat-message-enhanced';
import { ChatMessageList } from '../chat-message-list';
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

describe('the command a message started', () => {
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

  it('is on the row the moment it is sent, and once when the send comes back', () => {
    const reducer = createChatStreamReducer({ ownEchoIncludesAdmin: true });
    reducer.pushOptimisticSend(WORDS, false, undefined, COMMAND);
    expect(reducer.state.messages[0]?.metadata?.playbookCommand).toBe(COMMAND);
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

  it.each([
    ['a command', '/slow-laptop'],
    ['words that only look like one', undefined],
  ])("is on a typed message when the server's echo says it is %s", (_what, playbookCommand) => {
    const reducer = createChatStreamReducer({ ownEchoIncludesAdmin: true });
    reducer.pushOptimisticSend('/slow-laptop');
    expect(reducer.state.messages[0]?.metadata?.playbookCommand).toBeUndefined();
    reducer.apply(
      createMingoDecoder().decode({
        type: 'MESSAGE_REQUEST',
        text: '/slow-laptop',
        ownerType: 'ADMIN',
        ...(playbookCommand ? { playbookCommand } : {}),
      }),
    );
    expect(reducer.state.messages[0]?.metadata?.playbookCommand).toBe(playbookCommand);
  });

  it("is on the question when a stream's answer opens with it, and never on the answer", () => {
    const reducer = createChatStreamReducer();
    reducer.beginSseSend({ text: '/slow-laptop' });
    reducer.apply({
      chunks: [
        { type: 'start', messageId: 'a1', messageMetadata: { conversationId: 'c1', playbookCommand: COMMAND } },
        { type: 'text-delta', id: 't', delta: 'Done.' },
      ],
    });
    expect(reducer.state.messages.map(m => [m.role, m.metadata?.playbookCommand])).toEqual([
      ['user', COMMAND],
      ['assistant', undefined],
    ]);
    expect(reducer.state.messages[1]?.metadata?.conversationId).toBe('c1');
  });

  it('is taken off a tap whose playbook the server did not find, on a stream and in an echo', () => {
    const streamed = createChatStreamReducer();
    streamed.beginSseSend({ text: WORDS, playbookCommand: COMMAND });
    streamed.apply({ chunks: [{ type: 'start', messageId: 'a1', messageMetadata: { playbookCommand: null } }] });
    expect(streamed.state.messages[0]?.metadata).not.toHaveProperty('playbookCommand');
    expect(streamed.state.messages[1]?.metadata).not.toHaveProperty('playbookCommand');

    const echoed = createChatStreamReducer({ ownEchoIncludesAdmin: true });
    echoed.pushOptimisticSend(WORDS, false, undefined, COMMAND);
    echoed.apply(createMingoDecoder().decode({ type: 'MESSAGE_REQUEST', text: WORDS, ownerType: 'ADMIN' }));
    expect(echoed.state.messages[0]?.metadata).not.toHaveProperty('playbookCommand');
  });

  it('stays on a tap while the answer opens without a word on it', () => {
    const reducer = createChatStreamReducer();
    reducer.beginSseSend({ text: WORDS, playbookCommand: COMMAND });
    reducer.apply({ chunks: [{ type: 'start', messageId: 'a1', messageMetadata: { conversationId: 'c1' } }] });
    expect(reducer.state.messages[0]?.metadata?.playbookCommand).toBe(COMMAND);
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

  it.each([
    ['a playbook', '/slow-laptop', '/slow-laptop'],
    ['a playbook of a command', '/devices disk-scan', '/devices disk-scan'],
    ['a record named after it', '/opensec sharepoint-toolshell', '/opensec sharepoint-toolshell'],
    ['a record addressed after it', '/disk-cleanup record://device/d-1', '/disk-cleanup'],
    ['a record addressed after a group', '/devices disk-scan record://device/d-1', '/devices disk-scan'],
    ['a record linked after it', '/devices disk-scan [ACME-LT-042](record://device/d-1)', '/devices disk-scan'],
  ])('is written beside the time for an operator: %s', (_what, playbookCommand, written) => {
    render(row({ playbookCommand }));
    expect(screen.getByText(text => text.endsWith(` · ${written}`))).toBeTruthy();
  });

  it('is written on every message that started one, a form it answers included', () => {
    const said = (id: string, playbookCommand?: string): ChatMessage => ({
      id,
      role: 'user',
      metadata: { createdAt: '2026-12-19T20:00:00Z', ...(playbookCommand ? { playbookCommand } : {}) },
      parts: [{ type: 'text', text: WORDS }],
    });
    render(<ChatMessageList messages={[said('u1', '/devices find-old'), said('u2'), said('u3', '/find-old Acme')]} />);
    expect(screen.getAllByText(/ · \//).map(label => label.textContent?.split(' · ')[1])).toEqual([
      '/devices find-old',
      '/find-old Acme',
    ]);
  });

  it('is never written to the end user, nor where none was recorded', () => {
    render(row({ playbookCommand: COMMAND, approvalVariant: 'client' }));
    render(row({}));
    expect(screen.queryByText(/ · \//)).toBeNull();
  });
});
