import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { ChatMessageSentAt } from '../chat-message-sent-at';

const fetchMock = vi.hoisted(() => vi.fn());
vi.mock('../../../utils/embed-authed-fetch', () => ({ embedAuthedFetch: fetchMock }));

/** The command beside a message's time: a typed one only when the chat has a command of that name. */
const URL_OF_COMMANDS = 'https://hub.test/api/docs/commands';
const answers = (...ids: string[]) =>
  fetchMock.mockImplementation(() => Promise.resolve(Response.json({ commands: ids.map(id => ({ id })) })));

const draw = (command: string, text: string, commandsUrl?: string) =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <p data-testid="sent">
        <ChatMessageSentAt time="11:22" command={command} text={text} commandsUrl={commandsUrl} />
      </p>
    </QueryClientProvider>,
  );
const sent = () => screen.getByTestId('sent').textContent;

beforeEach(() => fetchMock.mockReset());

describe('a typed command', () => {
  it('is written once the chat says it has it, asked for by its exact name', async () => {
    answers('faqs-old', 'faqs');
    draw('/faqs setup-time', ' /faqs setup-time\n', URL_OF_COMMANDS);
    expect(sent()).toBe('11:22');
    await waitFor(() => expect(sent()).toBe('11:22 · /faqs setup-time'));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(String(fetchMock.mock.lastCall?.[0])).toMatch(/\/api\/docs\/commands\?q=faqs$/);
  });

  it.each([
    ['nothing of that name', []],
    ['only a longer name', ['tmpfiles']],
  ])('is text when the chat has %s', async (_what, ids) => {
    answers(...ids);
    draw('/tmp is full', '/tmp is full', URL_OF_COMMANDS);
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    await fetchMock.mock.results[0]?.value;
    await new Promise(resolve => setTimeout(resolve, 20));
    expect(sent()).toBe('11:22');
  });

  it('is written when the commands could not be read: that proves nothing about it', async () => {
    const warned = vi.spyOn(console, 'warn').mockReturnValue(undefined);
    fetchMock.mockImplementation(() => Promise.resolve(new Response('', { status: 503 })));
    draw('/faqs setup-time', '/faqs setup-time', URL_OF_COMMANDS);
    await waitFor(() => expect(sent()).toBe('11:22 · /faqs setup-time'));
    warned.mockRestore();
  });
});

it('a tapped one is written at once, and nothing is asked', () => {
  draw('/faqs setup-time', 'How long does setup take?', URL_OF_COMMANDS);
  expect(sent()).toBe('11:22 · /faqs setup-time');
  expect(fetchMock).not.toHaveBeenCalled();
});

it('a transcript of another chat writes what was stored, and asks nothing', () => {
  draw('/tmp is full', '/tmp is full');
  expect(sent()).toBe('11:22 · /tmp is full');
  expect(fetchMock).not.toHaveBeenCalled();
});
