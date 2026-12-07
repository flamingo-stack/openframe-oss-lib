/**
 * TICKET_FILES_ADDED: the files a chat's ticket took (a Fae send on its ticket, an escalation, Mingo's new ticket), a
 * SYSTEM row of its own, live and from the history.
 *
 * The behaviours worth pinning:
 *   - it decodes to a system notice carrying the receipt: a direct-mode chat lets it through, and its row is role
 *     'system', never a reply (unread counting and a ticket view's assistant naming read assistant rows);
 *   - the backend publishes it after the reply's MESSAGE_START, while the history stores it with the message that sent
 *     the files, before the reply: live, the row goes above the reply being written, so a reload does not move it;
 *   - for the same reason its stored seq is not where the tail resumes (that would skip the start of a reply still being
 *     written), so the tail brings it again: the thread knows it by its seq, or, unstamped, by its ticket and count;
 *   - a read that did not ask for its fields draws nothing, and does not lend the reply its time.
 */

import { act, renderHook, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { createMingoDecoder } from '../../../chat-protocol/message-decoder';
import { participantLineOf } from '../../../chat-protocol/participant-lines';
import type { ChatLiveTailOptions, ChatTransport, FetchDialogMessagesResult } from '../engine/chat-transport';
import { useChatEngine } from '../engine/use-chat-engine';
import { createChatStreamReducer } from '../stream/chat-stream-reducer';
import type { HistoricalMessage } from '../types';
import { processHistoricalMessages } from '../utils/process-historical-messages';

/** The ticket's global (Relay) id, as the backend sends it. */
const TICKET = 'VGlja2V0OnQtNA';
const RECEIPT = { ticketId: TICKET, ticketNumber: 4, attachedFileCount: 2 };
const TEXT = '2 files added to ticket #4';

const filesChunk = (streamSeq: number, over: Record<string, unknown> = {}) => ({
  type: 'TICKET_FILES_ADDED',
  ...RECEIPT,
  streamSeq,
  ...over,
});

const receiptsIn = (messages: readonly ChatMessage[]) =>
  messages.filter(message => message.metadata?.openframeTicketFiles);
const shapeOf = (messages: readonly ChatMessage[]) =>
  messages.map(message => (message.metadata?.openframeTicketFiles ? 'files' : message.role));

function setup(options: { isDirectMode?: boolean } = {}, thread?: ChatMessage[]) {
  const reducer = createChatStreamReducer(options);
  if (thread) reducer.initializeWithState(thread);
  const decoder = createMingoDecoder();
  const feed = (chunks: unknown[]) => {
    for (const chunk of chunks) reducer.apply(decoder.decode(chunk));
  };
  return { reducer, feed };
}

/** What the backend publishes for a send of files on a client chat's ticket, in its order. */
const sendTurn = [
  { type: 'MESSAGE_REQUEST', text: 'see attached', ownerType: 'CLIENT', streamSeq: 10 },
  { type: 'MESSAGE_START', streamSeq: 11 },
  filesChunk(12),
  { type: 'TEXT', text: 'Got both files.', streamSeq: 13 },
  { type: 'MESSAGE_END', streamSeq: 14 },
];

describe('decoder: ticket files', () => {
  it('is a system notice that carries the receipt', () => {
    expect(createMingoDecoder().decode(filesChunk(7)).chunks).toEqual([
      { type: 'data-chat-participant', transient: true, data: { kind: 'system', text: TEXT, ticketFiles: RECEIPT } },
    ]);
  });

  it('drops an entry that names no ticket or no file', () => {
    for (const over of [{ ticketId: '' }, { attachedFileCount: 0 }, { attachedFileCount: undefined }]) {
      expect(createMingoDecoder().decode(filesChunk(7, over)).chunks).toEqual([]);
    }
  });

  it('is not a line of a feed of people (a remote session side chat), as its stored row is not', () => {
    expect(participantLineOf(filesChunk(7))).toBeNull();
    expect(participantLineOf({ type: 'SYSTEM', text: 'Alex joined', streamSeq: 8 })).toEqual({
      author: 'system',
      text: 'Alex joined',
      seq: 8,
    });
  });
});

describe('chat stream reducer: ticket files', () => {
  it("draws the sender's receipt above the reply being written, where the history has it", () => {
    const { reducer, feed } = setup();
    reducer.pushOptimisticSend('see attached');
    feed(sendTurn);
    const { messages } = reducer.state;
    expect(shapeOf(messages)).toEqual(['user', 'files', 'assistant']);
    const [receipt] = receiptsIn(messages);
    expect(receipt).toMatchObject({
      role: 'system',
      metadata: { streamSeq: 12, author: { authorType: 'system' }, openframeTicketFiles: RECEIPT },
      parts: [{ type: 'text', text: TEXT }],
    });
    expect(messages[2].parts).toContainEqual(expect.objectContaining({ type: 'text', text: 'Got both files.' }));
  });

  it("draws another viewer's receipt above the reply as well", () => {
    const { reducer, feed } = setup();
    feed(sendTurn);
    expect(shapeOf(reducer.state.messages)).toEqual(['user', 'files', 'assistant']);
  });

  it('keeps it above the reply when the reply has begun to be written', () => {
    const { reducer, feed } = setup();
    feed([
      sendTurn[0],
      sendTurn[1],
      { type: 'TEXT', text: 'Got', streamSeq: 12 },
      filesChunk(13),
      { type: 'TEXT', text: ' both.', streamSeq: 14 },
      { type: 'MESSAGE_END', streamSeq: 15 },
    ]);
    const { messages } = reducer.state;
    expect(shapeOf(messages)).toEqual(['user', 'files', 'assistant']);
    expect(messages[2].parts).toContainEqual(expect.objectContaining({ type: 'text', text: 'Got both.' }));
  });

  it('draws the same receipt again for a later send', () => {
    const { reducer, feed } = setup();
    feed(sendTurn);
    feed([
      { type: 'MESSAGE_REQUEST', text: 'two more', ownerType: 'CLIENT', streamSeq: 20 },
      { type: 'MESSAGE_START', streamSeq: 21 },
      filesChunk(22),
      { type: 'TEXT', text: 'Got them too.', streamSeq: 23 },
      { type: 'MESSAGE_END', streamSeq: 24 },
    ]);
    expect(shapeOf(reducer.state.messages)).toEqual(['user', 'files', 'assistant', 'user', 'files', 'assistant']);
  });

  it("draws Mingo's new ticket's files below its tool card, which stays one card", () => {
    const { reducer, feed } = setup();
    feed([
      { type: 'MESSAGE_START', streamSeq: 1 },
      { type: 'TEXT', text: 'I will open a ticket.', streamSeq: 2 },
      { type: 'MESSAGE_END', streamSeq: 3 },
      { type: 'EXECUTING_TOOL', toolExecutionRequestId: 'tc-1', toolName: 'createTicket', streamSeq: 4 },
      filesChunk(5),
      { type: 'EXECUTED_TOOL', toolExecutionRequestId: 'tc-1', toolName: 'createTicket', success: true, streamSeq: 6 },
    ]);
    const { messages } = reducer.state;
    expect(shapeOf(messages)[messages.length - 1]).toBe('files');
    const cards = messages.flatMap(message =>
      message.parts.filter(part => 'toolCallId' in part && part.toolCallId === 'tc-1'),
    );
    expect(cards).toHaveLength(1);
  });

  it('keeps it above the send when it arrives before the reply starts', () => {
    const { reducer, feed } = setup();
    reducer.pushOptimisticSend('see attached');
    feed([sendTurn[0], filesChunk(12), ...sendTurn.slice(1).filter(chunk => chunk.type !== 'TICKET_FILES_ADDED')]);
    expect(shapeOf(reducer.state.messages)).toEqual(['user', 'files', 'assistant']);
  });

  it('draws one that arrives between turns (an escalation) below what is there', () => {
    const { reducer, feed } = setup();
    feed([
      { type: 'MESSAGE_START', streamSeq: 1 },
      { type: 'TEXT', text: 'A technician will take it from here.', streamSeq: 2 },
      { type: 'MESSAGE_END', streamSeq: 3 },
      filesChunk(4),
    ]);
    expect(shapeOf(reducer.state.messages)).toEqual(['assistant', 'files']);
  });

  it('draws in a direct-mode chat, which takes no assistant chunks', () => {
    const { reducer, feed } = setup({ isDirectMode: true });
    feed([{ type: 'DIRECT_MESSAGE', text: 'Here you go', ownerType: 'CLIENT', streamSeq: 5 }, filesChunk(6)]);
    expect(shapeOf(reducer.state.messages)).toEqual(['user', 'files']);
  });
});

describe('processHistoricalMessages: ticket files', () => {
  const rows = (filesParts: NonNullable<HistoricalMessage['parts']>): HistoricalMessage[] => [
    {
      id: 'm-user',
      createdAt: '2026-12-02T18:11:31.451Z',
      owner: { type: 'CLIENT' },
      parts: [{ type: 'TEXT', text: 'see attached' }],
    },
    {
      id: 'm-files',
      createdAt: '2026-12-02T18:11:31.815Z',
      owner: { type: 'SYSTEM' },
      lastChunkStreamSeq: 12,
      parts: filesParts,
    },
    {
      id: 'm-reply',
      createdAt: '2026-12-02T18:11:41.000Z',
      owner: { type: 'ASSISTANT' },
      lastChunkStreamSeq: 14,
      parts: [{ type: 'TEXT', text: 'Got both files.' }],
    },
  ];

  it('is a system row of its own between the message and its reply', () => {
    const { messages } = processHistoricalMessages(rows([{ type: 'TICKET_FILES_ADDED', ...RECEIPT }]));
    expect(shapeOf(messages)).toEqual(['user', 'files', 'assistant']);
    expect(messages[1]).toEqual({
      id: 'm-files',
      role: 'system',
      metadata: {
        createdAt: '2026-12-02T18:11:31.815Z',
        author: { authorType: 'system' },
        openframeTicketFiles: RECEIPT,
        streamSeq: 12,
      },
      parts: [{ type: 'text', text: TEXT }],
    });
    expect(messages[2].metadata?.createdAt).toBe('2026-12-02T18:11:41.000Z');
  });

  it('draws nothing for a row read without its fields, and the reply keeps its own time', () => {
    const { messages } = processHistoricalMessages(rows([{ type: 'TICKET_FILES_ADDED' }]));
    expect(shapeOf(messages)).toEqual(['user', 'assistant']);
    expect(messages[1].metadata?.createdAt).toBe('2026-12-02T18:11:41.000Z');
  });
});

/** The history of a send of files whose reply is still being written: the reply has no row yet. */
const midReply = (filesSeq: number | undefined): HistoricalMessage[] => [
  {
    id: 'm-user',
    createdAt: '2026-12-02T18:11:31.451Z',
    owner: { type: 'CLIENT' },
    lastChunkStreamSeq: 10,
    parts: [{ type: 'TEXT', text: 'see attached' }],
  },
  {
    id: 'm-files',
    createdAt: '2026-12-02T18:11:31.815Z',
    owner: { type: 'SYSTEM' },
    ...(filesSeq !== undefined ? { lastChunkStreamSeq: filesSeq } : {}),
    parts: [{ type: 'TICKET_FILES_ADDED', ...RECEIPT }],
  },
];

/** What the tail replays after the user's row: the reply's start, its receipt again, and the reply. */
const replayAfterUser = sendTurn.slice(1);

describe('a thread opened from the history, then the tail', () => {
  it('does not draw the replayed receipt a second time, and the reply streams', () => {
    const { reducer, feed } = setup({}, processHistoricalMessages(midReply(12)).messages);
    feed(replayAfterUser.slice(0, 3));
    expect(reducer.state.streamingPhase).toBe('streaming');
    feed(replayAfterUser.slice(3));
    expect(shapeOf(reducer.state.messages)).toEqual(['user', 'files', 'assistant']);
    expect(receiptsIn(reducer.state.messages).map(message => message.id)).toEqual(['m-files']);
  });

  it('knows a stored receipt with no seq (its stamp failed) by its ticket and count', () => {
    const { reducer, feed } = setup({}, processHistoricalMessages(midReply(undefined)).messages);
    feed(replayAfterUser);
    expect(shapeOf(reducer.state.messages)).toEqual(['user', 'files', 'assistant']);
  });
});

describe('useChatEngine: ticket files', () => {
  it('resumes the tail after the message, not after its receipt, so the reply still being written streams', async () => {
    const tail: { current: ChatLiveTailOptions | null } = { current: null };
    const transport: ChatTransport = {
      replays: true,
      useLiveTail: options => {
        tail.current = options;
      },
      publish: vi.fn(),
    };
    const fetchDialogMessages = vi.fn((): Promise<FetchDialogMessagesResult> =>
      Promise.resolve({ messages: midReply(12), nextCursor: null }),
    );
    const { result } = renderHook(() => useChatEngine({ transport, history: { fetchDialogMessages }, dialogId: 'd1' }));
    await waitFor(() => expect(tail.current?.fromSeq).toBe(10));
    act(() => {
      for (const chunk of replayAfterUser.slice(0, 3)) tail.current?.onEvent(chunk, 'message');
    });
    await waitFor(() => expect(result.current.streamingPhase).toBe('streaming'));
    expect(receiptsIn(result.current.messages)).toHaveLength(1);
  });
});
