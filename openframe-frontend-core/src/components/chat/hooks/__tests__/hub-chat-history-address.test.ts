import { afterEach, describe, expect, it, vi } from 'vitest';
import { hubChatHistory } from '../use-sse-chat-adapter';

/** The address one conversation's messages were read at. */
async function readAt(history: Parameters<typeof hubChatHistory>[0]): Promise<string> {
  const fetchMock = vi.fn((_input: RequestInfo | URL) => Promise.resolve(Response.json({ found: true, messages: [] })));
  vi.stubGlobal('fetch', fetchMock);
  await hubChatHistory(history).fetchDialogMessages?.({ dialogId: 'a/b' });
  return String(fetchMock.mock.calls[0]?.[0]);
}

describe('where a conversation is read', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('is the conversations address the host names, the one its list comes from', async () => {
    expect(await readAt({ chatUrl: '/api/chat', conversationsUrl: '/host/threads/' })).toBe(
      '/host/threads/a%2Fb/messages',
    );
  });

  it("is under the chat's own address when the host names none", async () => {
    expect(await readAt({ chatUrl: '/content/api/chat/' })).toBe('/content/api/chat/conversations/a%2Fb/messages');
  });
});
