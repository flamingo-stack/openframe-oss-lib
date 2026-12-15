/**
 * The client's checks on files picked, dropped or pasted into an OpenFrame chat (Mingo, Fae): size (an empty file
 * included), real type, and the per-message and per-chat counts. The server checks again; this only spares an upload
 * that would be refused.
 *
 * The real type is read from the file's magic bytes (`file-type`), never its extension or the browser's `type`: a
 * renamed `.exe` is an executable whatever it is called. Plain-text types have no magic bytes, so a file whose content
 * no signature matches passes only when its extension is a text type of the profile and its first bytes read as text
 * in a charset the server reads that type in.
 */

import { fileTypeFromBuffer } from 'file-type';
import {
  OPENFRAME_ARCHIVE_ATTACHMENT_TYPES,
  type OpenFrameAttachmentErrorCode,
  type OpenFrameAttachmentProfile,
  type OpenFrameAttachmentType,
  openFrameAllowedTypes,
  openFrameFileExtension,
} from '../../../chat-protocol/attachment-profiles';

/**
 * The verdict on one file. `mediaType` is the real type of an accepted file, and of a file refused only by the message
 * or chat limit: it passed every other check, so it can go up as it is once a slot frees (`openFrameLimitRefills`).
 */
export type OpenFrameAttachmentCheck =
  | { file: File; ok: true; mediaType: string }
  | { file: File; ok: false; error: OpenFrameAttachmentErrorCode; mediaType?: string };

/** How many files already count against the limits: staged in this message, and in the chat (sent and staged). */
export interface OpenFrameAttachmentCounts {
  /** Files staged in the message that are not refused. */
  messageFileCount: number;
  /** Files in the chat: the ones sent before plus the ones staged now. */
  chatFileCount: number;
}

/** How much of a file is read to decide it is text. */
const TEXT_PROBE_BYTES = 8192;

/** The file's bytes. `Blob.arrayBuffer` where the runtime has it, a `FileReader` where it does not (older webviews). */
function readBytes(blob: Blob): Promise<Uint8Array> {
  if (typeof blob.arrayBuffer === 'function') return blob.arrayBuffer().then(buffer => new Uint8Array(buffer));
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(new Uint8Array(reader.result as ArrayBuffer));
    reader.onerror = () => reject(reader.error ?? new Error('Could not read the file'));
    reader.readAsArrayBuffer(blob);
  });
}

/** Whether the bytes decode in the charset, with no NUL character (a probe cut mid-character is allowed). */
function decodesWithoutNul(bytes: Uint8Array, charset: 'utf-8' | 'utf-16le' | 'utf-16be'): boolean {
  try {
    return !new TextDecoder(charset, { fatal: true }).decode(bytes, { stream: true }).includes('\0');
  } catch {
    return false;
  }
}

/**
 * Whether the bytes read as text the way the server reads them: UTF-16 after its byte-order mark, for every text type;
 * a CSV with no mark as UTF-8 or else windows-1252 (taken here as any byte but NUL; the server also refuses the five
 * bytes windows-1252 leaves undefined); anything else as UTF-8, with or without its mark. A NUL character is binary in
 * all of them.
 */
function looksLikeText(bytes: Uint8Array, csv: boolean): boolean {
  if (bytes[0] === 0xff && bytes[1] === 0xfe) return decodesWithoutNul(bytes, 'utf-16le');
  if (bytes[0] === 0xfe && bytes[1] === 0xff) return decodesWithoutNul(bytes, 'utf-16be');
  const utf8Mark = bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf;
  if (csv && !utf8Mark) return !bytes.includes(0);
  return decodesWithoutNul(bytes, 'utf-8');
}

/** The real type of an allowed file, or why it is refused. */
type TypeVerdict = { mediaType: string } | { error: 'EMPTY_FILE' | 'TYPE_NOT_ALLOWED' | 'ARCHIVE_NOT_ALLOWED' };

const EMPTY_FILE: TypeVerdict = { error: 'EMPTY_FILE' };
const TYPE_NOT_ALLOWED: TypeVerdict = { error: 'TYPE_NOT_ALLOWED' };
const ARCHIVE_NOT_ALLOWED: TypeVerdict = { error: 'ARCHIVE_NOT_ALLOWED' };

/**
 * The real type of a file among the allowed ones. A refused archive (by extension or content) is told apart, and so is
 * an empty file of an allowed type, which has no content to read.
 */
async function allowedTypeOf(
  file: File,
  allowed: readonly OpenFrameAttachmentType[],
  allowArchives: boolean,
): Promise<TypeVerdict> {
  const extension = openFrameFileExtension(file.name);
  // A known extension that is not allowed is refused whatever the content (a PNG renamed `.exe` stays out).
  if (extension && !allowed.some(type => type.extensions.includes(extension))) {
    const archive =
      !allowArchives && OPENFRAME_ARCHIVE_ATTACHMENT_TYPES.some(type => type.extensions.includes(extension));
    return archive ? ARCHIVE_NOT_ALLOWED : TYPE_NOT_ALLOWED;
  }
  if (file.size === 0) return EMPTY_FILE;

  let bytes: Uint8Array;
  try {
    bytes = await readBytes(file);
  } catch {
    return TYPE_NOT_ALLOWED;
  }
  const sniffed = await fileTypeFromBuffer(bytes);
  if (sniffed) {
    // A signature matched: that is the type, and it has to be on the list. A zip renamed `.log` is still an archive.
    if (allowed.some(type => type.mediaType === sniffed.mime)) return { mediaType: sniffed.mime };
    const archive = !allowArchives && OPENFRAME_ARCHIVE_ATTACHMENT_TYPES.some(type => type.mediaType === sniffed.mime);
    return archive ? ARCHIVE_NOT_ALLOWED : TYPE_NOT_ALLOWED;
  }
  // No signature: only a text type of the profile, by extension, whose content reads as text.
  const textType = allowed.find(type => type.kind === 'text' && type.extensions.includes(extension));
  if (!textType || !looksLikeText(bytes.subarray(0, TEXT_PROBE_BYTES), textType.mediaType === 'text/csv')) {
    return TYPE_NOT_ALLOWED;
  }
  return { mediaType: textType.mediaType };
}

/**
 * Check files against a profile, in the order given. Each accepted file takes a slot, so the 11th file of a message or
 * the 21st of a chat is refused even when every one of them is fine on its own. A file too large, and an empty one, is
 * refused before its bytes are read.
 */
export async function validateOpenFrameAttachments(
  files: readonly File[],
  profile: OpenFrameAttachmentProfile,
  counts: OpenFrameAttachmentCounts,
): Promise<OpenFrameAttachmentCheck[]> {
  const allowed = openFrameAllowedTypes(profile);
  let inMessage = counts.messageFileCount;
  let inChat = counts.chatFileCount;
  const results: OpenFrameAttachmentCheck[] = [];
  for (const file of files) {
    if (file.size > profile.maxFileBytes) {
      results.push({ file, ok: false, error: 'TOO_LARGE' });
      continue;
    }
    const type = await allowedTypeOf(file, allowed, profile.allowArchives);
    if ('error' in type) {
      results.push({ file, ok: false, error: type.error });
    } else if (inChat >= profile.maxFilesPerChat) {
      results.push({ file, ok: false, error: 'CHAT_LIMIT', mediaType: type.mediaType });
    } else if (inMessage >= profile.maxFilesPerMessage) {
      results.push({ file, ok: false, error: 'MESSAGE_LIMIT', mediaType: type.mediaType });
    } else {
      inMessage += 1;
      inChat += 1;
      results.push({ file, ok: true, mediaType: type.mediaType });
    }
  }
  return results;
}
