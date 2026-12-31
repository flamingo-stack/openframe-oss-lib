import { describe, expect, it, vi } from 'vitest';

import { createMingoGraphqlHistory, MingoGraphqlError } from '../mingo-graphql-history';

const PAGE = { messages: { edges: [], pageInfo: { hasNextPage: false } } };
const unknownField = new MingoGraphqlError("Field 'listedOnly' in type 'AskData' is undefined", { refused: true });

describe('whether a question takes only its options', () => {
  it('is asked of a backend that knows it, and only when the host asks', async () => {
    const post = vi.fn().mockResolvedValue(PAGE);
    await createMingoGraphqlHistory(post)({ dialogId: 'd' });
    expect(post.mock.lastCall?.[0]).not.toContain('listedOnly');
    await createMingoGraphqlHistory(post, { askListedOnly: true })({ dialogId: 'd' });
    expect(post.mock.lastCall?.[0]).toContain('listedOnly');
  });

  it('is left out for good once a backend refused it, so nobody loses the chat', async () => {
    const post = vi.fn(async (query: string) => {
      if (query.includes('listedOnly')) throw unknownField;
      return PAGE;
    });
    const read = createMingoGraphqlHistory(post as never, { askListedOnly: true });
    await expect(read({ dialogId: 'd' })).resolves.toMatchObject({ messages: [] });
    await read({ dialogId: 'd', cursor: 'c' });
    expect(post).toHaveBeenCalledTimes(3);
  });

  it.each([new Error('listedOnly: network down'), new MingoGraphqlError('Not authorized', { refused: true })])(
    'any other failure is one (%s)',
    async failure => {
      const post = vi.fn().mockRejectedValue(failure);
      await expect(createMingoGraphqlHistory(post, { askListedOnly: true })({ dialogId: 'd' })).rejects.toBe(failure);
      expect(post).toHaveBeenCalledOnce();
    },
  );
});
