import { describe, expect, it } from 'vitest';
import { createWireState } from '../apply-chunk';
import { applyChunkToMessages } from '../apply-chunk-to-messages';
import { ASK_OPTIONS, ASK_USER_TOOL_DESCRIPTION, parseAsk } from '../ask';
import { type ChatMessage, parseStoredParts, storablePartsOf } from '../chat-message';
import type { UiChunk } from '../ui-chunks';

const ASK = {
  question: 'Which customers?',
  options: [{ label: 'All', description: 'Every device' }, { label: 'One' }],
};

describe('parseAsk(raw)', () => {
  it('reads a question and its answers, trimmed', () => {
    expect(
      parseAsk({
        question: ' Which customers? ',
        options: [
          { label: ' All ', description: 'Every device' },
          { label: 'One', description: null },
        ],
      }),
    ).toEqual(ASK);
  });

  it.each([
    ['nothing', undefined],
    ['no question', { options: ASK.options }],
    ['a blank question', { question: '  ', options: ASK.options }],
    ['no answers', { question: 'Which?' }],
    ['answers with no label', { question: 'Which?', options: [{}, { label: ' ' }, null, 'All'] }],
  ])('is null for %s', (_, raw) => {
    expect(parseAsk(raw)).toBeNull();
  });
});

describe('a question in a conversation', () => {
  const chunks: UiChunk[] = [
    { type: 'start', messageId: 'a' },
    { type: 'text-start', id: 't1' },
    { type: 'text-delta', id: 't1', delta: 'Two match.' },
    { type: 'text-end', id: 't1' },
    { type: 'data-ask', data: ASK },
    { type: 'finish', finishReason: 'stop' },
  ];
  const wire = createWireState();
  const [answer] = chunks.reduce<ChatMessage[]>((held, chunk) => applyChunkToMessages(held, chunk, wire), []);

  it('is kept with its message, so a reload shows it where it was asked', () => {
    const stored = JSON.parse(JSON.stringify(storablePartsOf(answer.parts)));
    expect(stored).toEqual([
      { type: 'text', text: 'Two match.' },
      { type: 'data-ask', data: ASK },
    ]);
    expect(parseStoredParts(stored)).toEqual(stored);
  });
});

it('the tool says how many answers it takes', () => {
  expect(ASK_USER_TOOL_DESCRIPTION).toContain(`${ASK_OPTIONS.min} to ${ASK_OPTIONS.max} answers`);
});
