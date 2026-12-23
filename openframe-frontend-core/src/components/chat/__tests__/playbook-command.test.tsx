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

  describe('in a thread where a form was asked', () => {
    const said = (id: string, playbookCommand: string, text = WORDS): ChatMessage => ({
      id,
      role: 'user',
      metadata: { createdAt: '2026-12-19T20:00:00Z', playbookCommand },
      parts: [{ type: 'text', text }],
    });
    const drawn = (form: string, next: string, text?: string) => {
      const asked: ChatMessage = {
        id: 'a1',
        role: 'assistant',
        parts: [{ type: 'data-playbook-inputs', data: { ref: form, title: 'Find old devices', fields: [] } }],
      };
      render(<ChatMessageList messages={[said('u1', '/customers find-old-devices'), asked, said('u2', next, text)]} />);
      return screen.getAllByText(/ · \//).map(label => label.textContent?.split(' · ')[1]);
    };

    it.each([
      ['its answers', '/find-old-devices'],
      ['its answers, with the record picked in it', '/find-old-devices Acme'],
    ])('is not written again on %s', (_what, answered) => {
      expect(drawn('/find-old-devices', answered)).toEqual(['/customers find-old-devices']);
    });

    it('is written on the same command typed again', () => {
      expect(drawn('/find-old-devices', '/find-old-devices Acme', '/find-old-devices Acme')).toHaveLength(2);
    });

    it('is written on another playbook started instead', () => {
      expect(drawn('/find-old-devices', '/find-old-devices-by-site')).toEqual([
        '/customers find-old-devices',
        '/find-old-devices-by-site',
      ]);
    });
  });

  it('is never written to the end user, nor where none was recorded', () => {
    render(row({ playbookCommand: COMMAND, approvalVariant: 'client' }));
    render(row({}));
    expect(screen.queryByText(/ · \//)).toBeNull();
  });
});
