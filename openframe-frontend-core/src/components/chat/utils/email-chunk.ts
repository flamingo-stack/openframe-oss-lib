import { delay } from '../../../utils/common';
import type { FetchDialogMessagesParams, FetchDialogMessagesResult } from '../engine/chat-transport';
import { MESSAGE_TYPE } from '../types';

/**
 * The stored message's id when a raw live chunk is an email in the ticket's thread (email-to-ticket): a
 * `DIRECT_MESSAGE` on the `EMAIL` channel, an inbound email or a technician's reply by email. The live chunk has the
 * text, the sender's display name and that id, not the envelope (from address, recipients, subject): only the stored
 * message, which the history reads, has it.
 */
export function emailMessageIdOf(raw: unknown): string | null {
  if (!raw || typeof raw !== 'object') return null;
  const chunk = raw as { type?: unknown; channel?: unknown; messageId?: unknown };
  if (chunk.type !== MESSAGE_TYPE.DIRECT_MESSAGE || chunk.channel !== 'EMAIL') return null;
  return typeof chunk.messageId === 'string' && chunk.messageId ? chunk.messageId : null;
}

/** The id the history answers a client that reads Relay ids with: unpadded base64url of `Message:<id>`. */
function relayMessageId(id: string): string {
  return btoa(`Message:${id}`).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function holdsMessage(page: FetchDialogMessagesResult, id: string): boolean {
  const relayId = relayMessageId(id);
  return (page.messages ?? []).some(message => message.id === id || message.id === relayId);
}

/** The pauses between reads while the page lacks an email the live tail drew. */
const STORED_EMAIL_WAITS_MS = [250, 1000, 3000];

/**
 * A first page that holds the given emails, so their rows draw as the emails they are. The ai-agent publishes the live
 * chunk before it saves the message, and the history may be read from a replica that is behind, so a page read right
 * after the chunk can lack the email: its row would stay the live chunk's plain bubble, which has no envelope. Read
 * again while it lacks them; after the last pause the page is taken as it is, the history being the truth.
 */
export async function readHoldingEmails(
  read: (params: FetchDialogMessagesParams) => Promise<FetchDialogMessagesResult>,
  params: FetchDialogMessagesParams,
  ids: readonly string[],
): Promise<FetchDialogMessagesResult> {
  let page = await read(params);
  for (const wait of STORED_EMAIL_WAITS_MS) {
    if (ids.every(id => holdsMessage(page, id))) break;
    await delay(wait);
    page = await read(params);
  }
  return page;
}
