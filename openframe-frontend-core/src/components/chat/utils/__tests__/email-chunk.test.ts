import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { FetchDialogMessagesResult } from '../../engine/chat-transport';
import { emailMessageIdOf, readHoldingEmails } from '../email-chunk';

describe('emailMessageIdOf', () => {
  it("is the stored message's id: a direct message on the email channel, inbound or a reply", () => {
    expect(emailMessageIdOf({ type: 'DIRECT_MESSAGE', channel: 'EMAIL', ownerType: 'EMAIL', messageId: 'm-1' })).toBe(
      'm-1',
    );
    expect(emailMessageIdOf({ type: 'DIRECT_MESSAGE', channel: 'EMAIL', ownerType: 'ADMIN', messageId: 'm-2' })).toBe(
      'm-2',
    );
  });

  it('is nothing: a chat message, another chunk, an email without its id, or nothing', () => {
    expect(emailMessageIdOf({ type: 'DIRECT_MESSAGE', text: 'Hi' })).toBeNull();
    expect(emailMessageIdOf({ type: 'TEXT', channel: 'EMAIL', messageId: 'm-1' })).toBeNull();
    expect(emailMessageIdOf({ type: 'DIRECT_MESSAGE', channel: 'EMAIL', text: 'Hi' })).toBeNull();
    expect(emailMessageIdOf({ type: 'DIRECT_MESSAGE', channel: 'EMAIL', messageId: '' })).toBeNull();
    expect(emailMessageIdOf(null)).toBeNull();
    expect(emailMessageIdOf('DIRECT_MESSAGE')).toBeNull();
  });
});

describe('readHoldingEmails', () => {
  const params = { dialogId: 'd-1', limit: 50 };
  const pageOf = (...ids: string[]): FetchDialogMessagesResult => ({
    messages: ids.map(id => ({ id, createdAt: '2026-12-07T00:00:00Z' })),
    nextCursor: null,
  });

  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('answers the first page at once when it holds the emails, under their own ids or Relay ids', async () => {
    const relayId = Buffer.from('Message:m-2').toString('base64url');
    const read = vi.fn().mockResolvedValue(pageOf('m-0', 'm-1', relayId));

    await expect(readHoldingEmails(read, params, ['m-1', 'm-2'])).resolves.toEqual(pageOf('m-0', 'm-1', relayId));
    expect(read).toHaveBeenCalledTimes(1);
    expect(read).toHaveBeenCalledWith(params);
  });

  it('reads again while the page lacks an email not stored yet', async () => {
    const read = vi.fn().mockResolvedValueOnce(pageOf('m-0')).mockResolvedValueOnce(pageOf('m-0', 'm-1'));
    const answer = readHoldingEmails(read, params, ['m-1']);

    await vi.advanceTimersByTimeAsync(249);
    expect(read).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1);
    await expect(answer).resolves.toEqual(pageOf('m-0', 'm-1'));
    expect(read).toHaveBeenCalledTimes(2);
  });

  it('takes the page as it is after the last pause', async () => {
    const read = vi.fn().mockResolvedValue(pageOf('m-0'));
    const answer = readHoldingEmails(read, params, ['m-1']);

    await vi.advanceTimersByTimeAsync(4250);
    await expect(answer).resolves.toEqual(pageOf('m-0'));
    expect(read).toHaveBeenCalledTimes(4);
  });
});
