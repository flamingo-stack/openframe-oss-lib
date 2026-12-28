/**
 * The stages a hub turn reports ("Searching 28 sources") are held on the message being built, one entry per stage, closed by
 * their own chunk, and never stored.
 */
import { describe, expect, it } from 'vitest';

import { storablePartsOf } from '../../../../chat-protocol/chat-message';
import { chatProgressChunk, chatProgressLabel } from '../../../../chat-protocol/progress';
import { createChatStreamReducer } from '../chat-stream-reducer';

type Reducer = ReturnType<typeof createChatStreamReducer>;
const rows = (r: Reducer) =>
  (r.state.messages[r.state.messages.length - 1]?.metadata?.progress ?? []).map(
    row => `${chatProgressLabel(row)} ${row.state}`,
  );

describe('the stages a hub turn reports', () => {
  it('holds each stage once, closed by its own chunk', () => {
    const r = createChatStreamReducer();
    r.beginSseSend({ text: 'what is the price' });
    const searching = { stage: 'searching', count: 28 } as const;
    const reading = { stage: 'reading', count: 12 } as const;
    r.apply({ chunks: [{ type: 'start' }] });
    r.apply({ chunks: [chatProgressChunk(searching, 'running', 't1')] });
    r.apply({ chunks: [chatProgressChunk(searching, 'done', 't1')] });
    r.apply({ chunks: [chatProgressChunk(reading, 'running', 't1')] });
    expect(rows(r)).toEqual(['Searching 28 sources done', 'Reading 12 results running']);

    r.apply({ chunks: [chatProgressChunk(reading, 'failed', 't1')] });
    r.apply({ chunks: [{ type: 'text-delta', id: 't1', delta: 'It costs $1.' }] });
    expect(rows(r)).toEqual(['Searching 28 sources done', 'Reading 12 results failed']);
  });

  it('a stage of a new turn is its own, on its own message', () => {
    const r = createChatStreamReducer();
    const stage = { stage: 'reading', count: 12 } as const;
    r.beginSseSend({ text: 'first' });
    r.apply({ chunks: [chatProgressChunk(stage, 'running', 't1')] });
    r.apply({ chunks: [chatProgressChunk(stage, 'done', 't1')] });
    r.apply({ chunks: [{ type: 'text-delta', id: 't1', delta: 'Answer.' }] });
    r.endSseTurn();
    r.beginSseSend({ text: 'second' });
    r.apply({ chunks: [chatProgressChunk(stage, 'running', 't2')] });
    expect(rows(r)).toEqual(['Reading 12 results running']);
  });

  it('a stage is never a part: a stored row has none of it', () => {
    const r = createChatStreamReducer();
    r.beginSseSend({ text: 'q' });
    r.apply({ chunks: [chatProgressChunk({ stage: 'searching' }, 'running', 't1')] });
    const message = r.state.messages[r.state.messages.length - 1];
    expect(message.parts).toEqual([]);
    expect(storablePartsOf(message.parts)).toEqual([]);
  });
});
