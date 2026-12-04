/**
 * The files an OpenFrame (Mingo, Fae) message carries, as the ai-agent sends them: `Message.attachments` in the history
 * and `attachments` on the live MESSAGE_REQUEST and DIRECT_MESSAGE chunks, one shape for both
 * (`ChatFileAttachment { id fileName contentType fileSize estimatedTokens }`). Read here into the thread's
 * `OpenFrameMessageAttachment`, which the message draws under its bubble.
 */

import { OPENFRAME_UNKNOWN_MEDIA_TYPE, type OpenFrameMessageAttachment } from './attachment-profiles';
import { type ChatMessage, textOfParts } from './chat-message';
import { isRecord } from './wire-narrow';

/**
 * What the history query selects on a message for its files. Only a backend with chat attachments has the field, and a
 * document that names a field its schema lacks is refused whole, so it is asked for only on request.
 */
export const MINGO_MESSAGE_ATTACHMENTS_SELECTION = `
          attachments {
            id
            fileName
            contentType
            fileSize
            estimatedTokens
          }`;

/**
 * A message's files from the wire, in their order. Entries without an id or a name are left out (nothing to open, nothing
 * to show). Anything but an array, or an array of none of them: `undefined`, so a message without files carries no key.
 */
export function openFrameMessageAttachmentsOf(wire: unknown): OpenFrameMessageAttachment[] | undefined {
  if (!Array.isArray(wire)) return undefined;
  const files = wire.filter(isRecord).flatMap(file => {
    const { id, fileName, contentType, fileSize } = file;
    if (typeof id !== 'string' || id === '' || typeof fileName !== 'string' || fileName === '') return [];
    return [
      {
        id,
        name: fileName,
        mediaType: typeof contentType === 'string' && contentType !== '' ? contentType : OPENFRAME_UNKNOWN_MEDIA_TYPE,
        ...(typeof fileSize === 'number' && Number.isFinite(fileSize) ? { size: fileSize } : {}),
      },
    ];
  });
  return files.length > 0 ? files : undefined;
}

/** A row's {@link openFrameMessageContentKey}, from its text and its files: what the echo dedupe and the merge share. */
export function openFrameRowContentKey(message: Pick<ChatMessage, 'parts' | 'metadata'>): string {
  return openFrameMessageContentKey(textOfParts(message.parts), message.metadata?.openframeAttachments);
}

/**
 * The files a thread holds, by server id, each once and in thread order: the row of a failed send and the row of its
 * resend carry the same files, and they count once against the chat's limit.
 */
export function openFrameThreadAttachmentIds(messages: readonly Pick<ChatMessage, 'metadata'>[]): string[] {
  const ids = new Set<string>();
  for (const message of messages) {
    for (const file of message.metadata?.openframeAttachments ?? []) ids.add(file.id);
  }
  return [...ids];
}

/**
 * Who a user row is, for telling its copies apart: the text and the files' ids. The optimistic row, the live echo and
 * the persisted row of one send share it; two sends of the same text with different files do not. `''` for a row with
 * neither, which matches nothing.
 */
export function openFrameMessageContentKey(
  text: string,
  attachments: readonly OpenFrameMessageAttachment[] | undefined,
): string {
  const ids = attachments?.map(file => file.id).join('\u0001') ?? '';
  if (text === '' && ids === '') return '';
  return ids === '' ? text : `${text}\u0002${ids}`;
}
