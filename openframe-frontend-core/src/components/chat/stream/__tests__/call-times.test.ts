import { describe, expect, it } from 'vitest';

import { isToolPart } from '../../../../chat-protocol/chat-message';
import type { UiChunk } from '../../../../chat-protocol/ui-chunks';
import { createChatStreamReducer } from '../chat-stream-reducer';

const started: UiChunk = {
  type: 'tool-input-available',
  toolCallId: 'c1',
  toolName: 'runCommand',
  input: {},
  dynamic: true,
  toolMetadata: { started: true },
};
const ended: UiChunk = { type: 'tool-output-available', toolCallId: 'c1', output: 'ok' };

describe("a call's times", () => {
  it('are when the server stored its events, so a replay after a reconnect keeps how long it ran', () => {
    const reducer = createChatStreamReducer();
    reducer.apply({ seq: 1, at: Date.parse('2026-12-27T10:00:00Z'), chunks: [{ type: 'start' }, started] });
    reducer.apply({ seq: 2, at: Date.parse('2026-12-27T10:01:12Z'), chunks: [ended] });
    const call = reducer.state.messages.flatMap(({ parts }) => parts).find(isToolPart);
    expect(call?.toolMetadata).toMatchObject({
      startedAt: '2026-12-27T10:00:00.000Z',
      endedAt: '2026-12-27T10:01:12.000Z',
    });
  });
});
