import { describe, expect, it } from 'vitest';

import type { ChatMessage, ChatPart, ChatProgressRow } from '../../../../chat-protocol/chat-message';
import type { PlaybookStepState } from '../../../../chat-protocol/playbook';
import { turnNeedsLoader, workingLineOf } from '../turn-drawing';

const stage = (state: ChatProgressRow['state']): ChatProgressRow => ({ id: 's', stage: 'reading', count: 3, state });
const turn = (parts: ChatPart[], progress?: ChatProgressRow[]): ChatMessage[] => [
  { id: 'm', role: 'assistant', parts, ...(progress ? { metadata: { progress } } : {}) },
];
const plan = (...states: PlaybookStepState[]): ChatPart => ({
  type: 'data-playbook-steps',
  id: 'run',
  data: {
    ref: '/x',
    title: 'X',
    runId: 'run',
    playbookId: 'p',
    version: 1,
    steps: states.map(state => ({ text: state, state })),
  },
});

describe('whether a turn at work needs the thread to say so', () => {
  it('does before it drew anything, whatever its stages say', () => {
    expect(turnNeedsLoader(turn([]), 0, undefined)).toBe(true);
    expect(turnNeedsLoader(turn([], [stage('running')]), 0, undefined)).toBe(true);
    expect(turnNeedsLoader(turn([], [stage('done')]), 0, undefined)).toBe(true);
  });

  it('does not while a row says it: thinking, or the answer', () => {
    expect(turnNeedsLoader(turn([{ type: 'reasoning', text: 'Hm' }]), 0, undefined)).toBe(false);
    expect(turnNeedsLoader(turn([{ type: 'text', text: 'Yes' }], [stage('done')]), 0, undefined)).toBe(false);
  });

  it('does under a plan that draws no step at work: after its last one, and after one that failed', () => {
    expect(turnNeedsLoader(turn([plan('done', 'done')]), 0, undefined)).toBe(true);
    expect(turnNeedsLoader(turn([plan('failed', 'todo')]), 0, undefined)).toBe(true);
    expect(turnNeedsLoader(turn([plan('todo', 'todo')]), 0, undefined)).toBe(false);
    expect(turnNeedsLoader(turn([plan('done', 'todo')]), 0, undefined)).toBe(false);
    expect(turnNeedsLoader(turn([plan('doing', 'todo')]), 0, undefined)).toBe(false);
    expect(turnNeedsLoader(turn([plan('done', 'waiting')]), 0, undefined)).toBe(false);
  });

  it('does under record cards: they are finished the moment they are drawn', () => {
    const cards: ChatPart = { type: 'data-record-cards', data: { records: ['record://onboarding_guide/1'] } };
    expect(turnNeedsLoader(turn([plan('done', 'done'), cards]), 0, undefined)).toBe(true);
    expect(turnNeedsLoader(turn([cards, { type: 'text', text: 'Here' }]), 0, undefined)).toBe(false);
  });

  it('goes by the last part on the page, never by a source or empty text behind it', () => {
    const source: ChatPart = {
      type: 'source-document',
      sourceId: 'record://faq/1',
      mediaType: 'text/plain',
      title: 'FAQ',
    };
    const blank: ChatPart = { type: 'text', text: ' ' };
    for (const undrawn of [source, blank]) {
      expect(turnNeedsLoader(turn([plan('done', 'done'), undrawn]), 0, undefined)).toBe(true);
      expect(turnNeedsLoader(turn([plan('doing', 'todo'), undrawn]), 0, undefined)).toBe(false);
    }
  });

  it('does where the only row is reasoning the end client is not shown', () => {
    expect(turnNeedsLoader(turn([{ type: 'reasoning', text: 'Hm' }]), 0, 'client')).toBe(true);
  });
});

describe('workingLineOf: what the working line says', () => {
  it('is the newest stage until the turn draws, also between that stage and the first words', () => {
    const searching: ChatProgressRow = { id: 'a', stage: 'searching', count: 36, state: 'done' };
    expect(workingLineOf(turn([], [searching])[0], undefined)).toBe('Searching 36 sources');
    expect(workingLineOf(turn([], [searching, stage('running')])[0], undefined)).toBe('Reading 3 results');
    expect(workingLineOf(turn([], [searching, stage('done')])[0], undefined)).toBe('Reading 3 results');
  });

  it('is the stage under a plan too, until one of its steps moves', () => {
    const said = (...states: PlaybookStepState[]) =>
      workingLineOf(turn([plan(...states)], [stage('running')])[0], undefined);
    expect(said('todo', 'todo')).toBe('Reading 3 results');
    expect(said('explained', 'todo')).toBe('Reading 3 results');
    expect(said('doing', 'todo')).toBeUndefined();
    expect(said('done', 'todo')).toBeUndefined();
  });

  it('is nothing without a stage, after a failed one, once the turn draws and for the person’s own message', () => {
    expect(workingLineOf(undefined, undefined)).toBeUndefined();
    expect(workingLineOf(turn([])[0], undefined)).toBeUndefined();
    expect(workingLineOf(turn([], [stage('failed')])[0], undefined)).toBeUndefined();
    expect(workingLineOf(turn([{ type: 'text', text: 'Yes' }], [stage('done')])[0], undefined)).toBeUndefined();
    expect(workingLineOf({ ...turn([], [stage('running')])[0], role: 'user' }, undefined)).toBeUndefined();
  });
});
