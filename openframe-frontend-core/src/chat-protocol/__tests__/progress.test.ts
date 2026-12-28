import { describe, expect, it } from 'vitest';
import { chatProgressChunk, chatProgressLabel } from '../progress';

describe('chat progress: the stages a turn reports before its first token', () => {
  it('words each stage, specific when a count is known', () => {
    expect(chatProgressLabel({ stage: 'searching', count: 28 })).toBe('Searching 28 sources');
    expect(chatProgressLabel({ stage: 'searching', count: 1 })).toBe('Searching 1 source');
    expect(chatProgressLabel({ stage: 'searching' })).toBe('Searching');
    expect(chatProgressLabel({ stage: 'searching_again' })).toBe('Nothing close yet, searching more broadly');
    expect(chatProgressLabel({ stage: 'reading', count: 43 })).toBe('Reading 43 results');
    expect(chatProgressLabel({ stage: 'reading' })).toBe('Reading the results');
  });

  it('names the sources it works on, two at most, and counts the rest', () => {
    expect(chatProgressLabel({ stage: 'searching', count: 1, sources: ['Design Docs'] })).toBe('Searching Design Docs');
    expect(chatProgressLabel({ stage: 'searching', count: 2, sources: ['Design Docs', 'FAQs'] })).toBe(
      'Searching Design Docs and FAQs',
    );
    expect(chatProgressLabel({ stage: 'reading', count: 12, sources: ['Design Docs', 'FAQs', 'Events'] })).toBe(
      'Reading 12 results from Design Docs, FAQs and 1 more',
    );
    expect(chatProgressLabel({ stage: 'reading', count: 1, sources: ['FAQs'] })).toBe('Reading 1 result from FAQs');
    expect(chatProgressLabel({ stage: 'searching', count: 36, sources: [] })).toBe('Searching 36 sources');
  });
});

describe('chatProgressChunk: a stage on the UI message stream', () => {
  it('is transient, its id unique to the turn and the stage', () => {
    expect(chatProgressChunk({ stage: 'searching', count: 29 }, 'running', 't1')).toEqual({
      type: 'data-chat-progress',
      id: 't1:searching',
      transient: true,
      data: { stage: 'searching', count: 29, state: 'running' },
    });
  });

  it('states no count it was not given, nor an empty list of sources, and closes the stage of the same id', () => {
    expect(chatProgressChunk({ stage: 'searching_again', sources: [] }, 'done', 't1')).toEqual({
      type: 'data-chat-progress',
      id: 't1:searching_again',
      transient: true,
      data: { stage: 'searching_again', state: 'done' },
    });
    expect(chatProgressChunk({ stage: 'reading' }, 'failed', 't1').data.state).toBe('failed');
    expect(chatProgressChunk({ stage: 'reading', count: 2, sources: ['FAQs'] }, 'running', 't1').data).toEqual({
      stage: 'reading',
      count: 2,
      sources: ['FAQs'],
      state: 'running',
    });
  });
});
