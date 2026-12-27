import { describe, expect, it } from 'vitest';

import type { ChatMessage, ChatPart, ChatProgressRow } from '../../../../chat-protocol/chat-message';
import { turnNeedsLoader } from '../turn-drawing';

const stage = (state: ChatProgressRow['state']): ChatProgressRow => ({ id: 's', stage: 'reading', count: 3, state });
const turn = (parts: ChatPart[], progress?: ChatProgressRow[]): ChatMessage[] => [
  { id: 'm', role: 'assistant', parts, ...(progress ? { metadata: { progress } } : {}) },
];

describe('whether a turn at work needs the thread to say so', () => {
  it('does before it drew anything, and once its stages ended with nothing written', () => {
    expect(turnNeedsLoader(turn([]), 0, undefined)).toBe(true);
    expect(turnNeedsLoader(turn([], [stage('done')]), 0, undefined)).toBe(true);
  });

  it('does not while a row says it: a running stage, thinking, or the answer', () => {
    expect(turnNeedsLoader(turn([], [stage('running')]), 0, undefined)).toBe(false);
    expect(turnNeedsLoader(turn([{ type: 'reasoning', text: 'Hm' }]), 0, undefined)).toBe(false);
    expect(turnNeedsLoader(turn([{ type: 'text', text: 'Yes' }], [stage('done')]), 0, undefined)).toBe(false);
  });

  it('does where the only row is reasoning the end client is not shown', () => {
    expect(turnNeedsLoader(turn([{ type: 'reasoning', text: 'Hm' }]), 0, 'client')).toBe(true);
  });
});
