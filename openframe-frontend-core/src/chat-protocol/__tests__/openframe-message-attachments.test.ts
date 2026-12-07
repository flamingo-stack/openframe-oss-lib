/**
 * The files an OpenFrame message carries, read from the wire: the history query asks for them only on request, the
 * read keeps what can be shown, and the live MESSAGE_REQUEST / DIRECT_MESSAGE chunks carry them to the reducer. A send
 * with files asks which file a refusal is about, and the refusal is thrown with it: whether it refused the message before
 * storing it, and which files it names. The open dialog's record counts the whole dialog's files only on request.
 */

import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { buildSchema, parse, validate } from 'graphql';
import { describe, expect, it } from 'vitest';
import { createMingoDecoder } from '../message-decoder';
import {
  isOpenFrameSendRefusal,
  MINGO_DIALOG_QUERY,
  MINGO_MESSAGES_QUERY,
  MINGO_SEND_MESSAGE_MUTATION,
  MINGO_SEND_MESSAGE_WITH_FILES_MUTATION,
  MingoUserError,
  mingoDialogQuery,
  mingoMessagesQuery,
  openFrameSendRefusalsOf,
  throwOnUserErrors,
} from '../mingo-graphql';
import { openFrameMessageAttachmentsOf, openFrameMessageContentKey } from '../openframe-message-attachments';
import type { ChatParticipantChunk } from '../ui-chunks';

function subgraphSchema(sdl: string) {
  const plain = sdl.replace(/^extend schema @link\(.*\)\s*$/m, '').replace(/^(type \w+)\s*\{\s*\}/gm, '$1');
  const federation = ['key(fields: String!)', 'shareable', 'override(from: String!)']
    .map(directive => `directive @${directive} repeatable on OBJECT | FIELD_DEFINITION`)
    .join('\n');
  return buildSchema(`${federation}\n${plain}`, { assumeValidSDL: true });
}

const fixture = (name: string) => readFileSync(resolve(__dirname, `../__fixtures__/${name}`), 'utf8');

const wireFile = {
  id: 'att_1',
  fileName: 'disk.log',
  contentType: 'text/plain',
  fileSize: 2048,
  estimatedTokens: 512,
};

describe('the history query', () => {
  it('asks for the files only on request, and then against the chat attachments schema', () => {
    expect(MINGO_MESSAGES_QUERY).not.toMatch(/attachments \{/);
    expect(mingoMessagesQuery()).toBe(MINGO_MESSAGES_QUERY);

    const withFiles = mingoMessagesQuery({ attachments: true });
    expect(withFiles).toMatch(/attachments \{\s*id\s*fileName\s*contentType\s*fileSize\s*estimatedTokens\s*\}/);
    const base = fixture('ai-agent-schema.graphqls');
    const feature = fixture('ai-agent-chat-attachments-schema.graphqls');
    expect(validate(subgraphSchema(`${base}\n${feature}`), parse(withFiles)).map(error => error.message)).toEqual([]);
    expect(validate(subgraphSchema(base), parse(withFiles)).length).toBeGreaterThan(0);
  });

  it('asks for the files beside the email selections', () => {
    const both = mingoMessagesQuery({ email: true, attachments: true });
    expect(both).toMatch(/attachments \{/);
    expect(both).toMatch(/\.\.\. on EmailData \{/);
    expect(both).toMatch(/\.\.\. on TicketFilesAddedData \{/);
    const base = fixture('ai-agent-schema.graphqls');
    const email = fixture('ai-agent-email-to-ticket-schema.graphqls');
    const feature = fixture('ai-agent-chat-attachments-schema.graphqls');
    expect(validate(subgraphSchema(`${base}\n${email}\n${feature}`), parse(both)).map(error => error.message)).toEqual(
      [],
    );
  });

  it("asks for the files a ticket took only with the files, its id under an alias that TicketEscalatedData's can't clash with", () => {
    expect(MINGO_MESSAGES_QUERY).not.toMatch(/TicketFilesAddedData/);
    expect(mingoMessagesQuery({ email: true })).not.toMatch(/TicketFilesAddedData/);
    expect(mingoMessagesQuery({ attachments: true })).toMatch(
      /\.\.\. on TicketFilesAddedData \{\s*filesTicketId: ticketId\s*ticketNumber\s*attachedFileCount\s*\}/,
    );
  });
});

describe('the send with files', () => {
  it('validates against the chat attachments schema only, and asks for no receipt: the thread has its own row', () => {
    const base = fixture('ai-agent-schema.graphqls');
    const feature = fixture('ai-agent-chat-attachments-schema.graphqls');
    const errors = (sdl: string, document: string) =>
      validate(subgraphSchema(sdl), parse(document)).map(error => error.message);

    expect(errors(`${base}\n${feature}`, MINGO_SEND_MESSAGE_WITH_FILES_MUTATION)).toEqual([]);
    expect(errors(base, MINGO_SEND_MESSAGE_WITH_FILES_MUTATION).length).toBeGreaterThan(0);
    expect(MINGO_SEND_MESSAGE_WITH_FILES_MUTATION).not.toMatch(/ticketAttachmentReceipt/);
    expect(MINGO_SEND_MESSAGE_MUTATION).not.toMatch(/ticketAttachmentReceipt/);
    expect(errors(base, MINGO_SEND_MESSAGE_MUTATION)).toEqual([]);
  });

  it('asks which file a refusal is about, and the plain send does not', () => {
    expect(MINGO_SEND_MESSAGE_WITH_FILES_MUTATION).toMatch(/userErrors \{ field message code attachmentId \}/);
    expect(MINGO_SEND_MESSAGE_MUTATION).not.toMatch(/attachmentId/);
  });
});

describe('throwOnUserErrors', () => {
  it('throws the first refusal with its message, code and file', () => {
    let thrown: unknown;
    try {
      throwOnUserErrors({
        userErrors: [
          { message: 'Attachment not found', code: 'NOT_FOUND', attachmentId: 'att_2' },
          { message: 'second', code: 'CHAT_LIMIT' },
        ],
      });
    } catch (error) {
      thrown = error;
    }
    expect(thrown).toBeInstanceOf(MingoUserError);
    expect(thrown).toBeInstanceOf(Error);
    expect(thrown).toMatchObject({ message: 'Attachment not found', code: 'NOT_FOUND', attachmentId: 'att_2' });
    expect((thrown as MingoUserError).errors.map(entry => entry.message)).toEqual(['Attachment not found', 'second']);
  });

  it('leaves out a code and a file the server did not give', () => {
    let thrown: MingoUserError | undefined;
    try {
      throwOnUserErrors({ userErrors: [{ message: 'No', code: null, attachmentId: null }] });
    } catch (error) {
      thrown = error as MingoUserError;
    }
    expect(thrown?.message).toBe('No');
    expect(thrown?.code).toBeUndefined();
    expect(thrown?.attachmentId).toBeUndefined();
  });

  it('does not throw without a refusal', () => {
    expect(() => throwOnUserErrors({ userErrors: [] })).not.toThrow();
    expect(() => throwOnUserErrors(null)).not.toThrow();
  });
});

describe('the dialog record', () => {
  it("counts the dialog's files only on request, and then against the chat attachments schema", () => {
    expect(mingoDialogQuery()).toBe(MINGO_DIALOG_QUERY);
    expect(MINGO_DIALOG_QUERY).not.toMatch(/attachmentCount/);

    const withFiles = mingoDialogQuery({ attachments: true });
    expect(withFiles).toMatch(/unreadMessageCount\s+attachmentCount\s+owner \{/);
    const base = fixture('ai-agent-schema.graphqls');
    const feature = fixture('ai-agent-chat-attachments-schema.graphqls');
    expect(validate(subgraphSchema(`${base}\n${feature}`), parse(withFiles)).map(error => error.message)).toEqual([]);
    expect(validate(subgraphSchema(base), parse(withFiles)).length).toBeGreaterThan(0);
    expect(validate(subgraphSchema(base), parse(MINGO_DIALOG_QUERY)).map(error => error.message)).toEqual([]);
  });
});

describe('isOpenFrameSendRefusal', () => {
  const refusal = (...codes: (string | null)[]) =>
    new MingoUserError([
      { message: 'refused', code: codes[0] },
      ...codes.slice(1).map(code => ({ message: 'refused', code })),
    ]);

  it("is a refusal of the message before it was stored: each code one of the send's checks of its files", () => {
    expect(isOpenFrameSendRefusal(refusal('CONTEXT_LIMIT'))).toBe(true);
    expect(isOpenFrameSendRefusal(refusal('CHAT_LIMIT'))).toBe(true);
    expect(isOpenFrameSendRefusal(refusal('MESSAGE_LIMIT'))).toBe(true);
    expect(
      isOpenFrameSendRefusal(new MingoUserError([{ message: 'Not ready', code: 'NOT_READY', attachmentId: 'att_1' }])),
    ).toBe(true);
    expect(isOpenFrameSendRefusal(refusal('NOT_FOUND', 'INVALID_ATTACHMENT', 'TYPE_NOT_ALLOWED'))).toBe(true);
    expect(isOpenFrameSendRefusal(refusal('TOO_LARGE', 'UPLOAD_FAILED'))).toBe(true);
    // A file the server stored as refused at upload is refused again at send, before the message is stored.
    expect(isOpenFrameSendRefusal(refusal('UNREADABLE', 'TEXT_TOO_LONG'))).toBe(true);
  });

  // A refusal the server can give after it stored the message (an answer that would not start) keeps its row.
  it('is not a refusal with another code or none, nor any other failure', () => {
    expect(isOpenFrameSendRefusal(refusal('ILLEGAL_STATE'))).toBe(false);
    expect(isOpenFrameSendRefusal(refusal('CONTEXT_LIMIT', 'ILLEGAL_STATE'))).toBe(false);
    expect(isOpenFrameSendRefusal(refusal(null))).toBe(false);
    expect(isOpenFrameSendRefusal(new Error('CONTEXT_LIMIT'))).toBe(false);
    expect(isOpenFrameSendRefusal(undefined)).toBe(false);
  });
});

describe('openFrameSendRefusalsOf', () => {
  const refusal = (attachmentId: string | null, code = 'NOT_FOUND') =>
    new MingoUserError([{ message: 'refused', code, attachmentId }]);
  const sent = ['att_1', 'att_2', 'att_3', 'att_4', 'att_5', 'att_6'].map(id => ({ id }));

  it('names each file the refusals are about, under the code its tile shows', () => {
    expect(openFrameSendRefusalsOf(refusal('att_2'), sent)).toEqual(new Map([['att_2', 'NOT_FOUND']]));
    const several = new MingoUserError([
      { message: 'refused', code: 'NOT_FOUND', attachmentId: 'att_1' },
      { message: 'refused', code: 'TYPE_NOT_ALLOWED', attachmentId: 'att_2' },
      { message: 'refused', code: 'INVALID_ATTACHMENT', attachmentId: 'att_3' },
      { message: 'refused', code: 'SOMETHING_NEW', attachmentId: 'att_4' },
      { message: 'refused', code: 'TEXT_TOO_LONG', attachmentId: 'att_5' },
      { message: 'refused', code: 'UNREADABLE', attachmentId: 'att_6' },
      { message: 'refused', code: 'CONTEXT_LIMIT' },
    ]);
    expect(openFrameSendRefusalsOf(several, sent)).toEqual(
      new Map([
        ['att_1', 'NOT_FOUND'],
        ['att_2', 'TYPE_NOT_ALLOWED'],
        ['att_3', 'UPLOAD_FAILED'],
        ['att_4', 'UPLOAD_FAILED'],
        ['att_5', 'TEXT_TOO_LONG'],
        ['att_6', 'UNREADABLE'],
      ]),
    );
  });

  // The server could not read a file it holds this time: the file comes back ready, and the next send tries it again.
  it('leaves out a file the server failed to read for now', () => {
    expect(openFrameSendRefusalsOf(refusal('att_2', 'UPLOAD_FAILED'), sent)).toEqual(new Map());
    const mixed = new MingoUserError([
      { message: 'refused', code: 'UPLOAD_FAILED', attachmentId: 'att_1' },
      { message: 'refused', code: 'NOT_READY', attachmentId: 'att_2' },
    ]);
    expect(openFrameSendRefusalsOf(mixed, sent)).toEqual(new Map([['att_2', 'UPLOAD_FAILED']]));
  });

  // No tile could show it, so the host says the server's reason instead of nothing.
  it('leaves out a file the send did not carry', () => {
    expect(openFrameSendRefusalsOf(refusal('att_9'), sent)).toEqual(new Map());
    expect(openFrameSendRefusalsOf(refusal('att_2'), [])).toEqual(new Map());
  });

  it('names nothing for a refusal of no file, or another failure', () => {
    expect(openFrameSendRefusalsOf(refusal(null, 'CONTEXT_LIMIT'), sent)).toEqual(new Map());
    expect(openFrameSendRefusalsOf(new Error('network'), sent)).toEqual(new Map());
    expect(openFrameSendRefusalsOf(undefined, sent)).toEqual(new Map());
  });
});

describe('openFrameMessageAttachmentsOf', () => {
  it('reads each file into what the thread draws, in order', () => {
    expect(
      openFrameMessageAttachmentsOf([wireFile, { id: 'att_2', fileName: 'shot.png', contentType: 'image/png' }]),
    ).toEqual([
      { id: 'att_1', name: 'disk.log', mediaType: 'text/plain', size: 2048 },
      { id: 'att_2', name: 'shot.png', mediaType: 'image/png' },
    ]);
  });

  it('leaves out files without an id or a name, and types an untyped file as bytes', () => {
    expect(
      openFrameMessageAttachmentsOf([
        { fileName: 'no-id.txt' },
        { id: 'att_3' },
        'junk',
        { id: 'att_4', fileName: 'blob', contentType: '', fileSize: Number.NaN },
      ]),
    ).toEqual([{ id: 'att_4', name: 'blob', mediaType: 'application/octet-stream' }]);
  });

  it('is undefined for no files at all', () => {
    expect(openFrameMessageAttachmentsOf(undefined)).toBeUndefined();
    expect(openFrameMessageAttachmentsOf(null)).toBeUndefined();
    expect(openFrameMessageAttachmentsOf([])).toBeUndefined();
    expect(openFrameMessageAttachmentsOf([{ id: '' }])).toBeUndefined();
  });
});

describe('openFrameMessageContentKey', () => {
  const file = (id: string) => ({ id, name: id, mediaType: 'text/plain' });

  it('is the text alone without files, so text rows keep their old identity', () => {
    expect(openFrameMessageContentKey('hi', undefined)).toBe('hi');
    expect(openFrameMessageContentKey('hi', [])).toBe('hi');
  });

  it('tells apart one text with different files, and gives files alone an identity', () => {
    const a = openFrameMessageContentKey('see', [file('att_1')]);
    expect(a).not.toBe(openFrameMessageContentKey('see', [file('att_2')]));
    expect(a).not.toBe('see');
    expect(openFrameMessageContentKey('', [file('att_1')])).not.toBe('');
  });

  it('is empty for neither', () => {
    expect(openFrameMessageContentKey('', undefined)).toBe('');
  });
});

describe('a live message with files', () => {
  const participantOf = (raw: unknown): ChatParticipantChunk['data'] | undefined => {
    const chunk = createMingoDecoder().decode(raw).chunks[0];
    return chunk?.type === 'data-chat-participant' ? chunk.data : undefined;
  };

  it("carries the files of the user's request, also with no text", () => {
    expect(participantOf({ type: 'MESSAGE_REQUEST', text: 'see attached', attachments: [wireFile] })).toMatchObject({
      kind: 'message-request',
      text: 'see attached',
      attachments: [{ id: 'att_1', name: 'disk.log' }],
    });
    expect(participantOf({ type: 'MESSAGE_REQUEST', attachments: [wireFile] })).toMatchObject({
      text: '',
      attachments: [{ id: 'att_1' }],
    });
  });

  it("carries a technician's direct message of files alone", () => {
    expect(participantOf({ type: 'DIRECT_MESSAGE', ownerType: 'ADMIN', attachments: [wireFile] })).toMatchObject({
      kind: 'direct-message',
      text: '',
      attachments: [{ id: 'att_1' }],
    });
  });

  it('carries no key without files, and none on a system notice', () => {
    expect(participantOf({ type: 'MESSAGE_REQUEST', text: 'hi' })).not.toHaveProperty('attachments');
    expect(participantOf({ type: 'SYSTEM', text: 'joined', attachments: [wireFile] })).not.toHaveProperty(
      'attachments',
    );
    expect(participantOf({ type: 'DIRECT_MESSAGE' })).toBeUndefined();
  });
});
