import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { createMingoDecoder } from '../../../chat-protocol/message-decoder';
import { ChatMessageEnhanced } from '../chat-message-enhanced';
import { createMingoGraphqlHistory } from '../engine/mingo-graphql-history';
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

  it('is written beside the time for an operator, by its name alone', () => {
    render(row({ playbookCommand: `${COMMAND} ACME-LT-042` }));
    expect(screen.getByText(/· \/slow-laptop$/)).toBeTruthy();
  });

  it('is never written to the end user, nor where the message is the command itself', () => {
    render(row({ playbookCommand: COMMAND, approvalVariant: 'client' }));
    render(row({ playbookCommand: COMMAND, parts: [{ type: 'text', text: `${COMMAND} ACME-LT-042` }] }));
    expect(screen.queryByText(/· \/slow-laptop/)).toBeNull();
  });
});
