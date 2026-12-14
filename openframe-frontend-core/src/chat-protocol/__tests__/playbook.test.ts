import { describe, expect, it } from 'vitest';

import { applyChunk, createWireState } from '../apply-chunk';
import { type ChatPart, parseStoredParts, storablePartsOf } from '../chat-message';
import {
  type ChatPlaybookInputsPart,
  type ChatPlaybookStepsPart,
  parsePlaybookInputs,
  parsePlaybookSteps,
  playbookCommand,
  playbookNameOf,
  splitPlaybookCommand,
} from '../playbook';
import { createUiChunkDecoder, encodeUiChunk } from '../ui-chunks';

const STEPS: ChatPlaybookStepsPart = {
  type: 'data-playbook-steps',
  id: 'run-1',
  data: {
    ref: '/disk-cleanup ACME-LT-042',
    title: 'Disk cleanup',
    playbookId: 'p1',
    version: 3,
    steps: [
      { text: 'Check the disk', state: 'doing' },
      { text: 'Delete old files', state: 'todo', approval: 'user', tool: 'MESHCENTRAL' },
    ],
  },
};

describe('a playbook command', () => {
  it('is built from the row, with the record after it', () => {
    expect(playbookCommand({ name: 'release-email' })).toBe('/release-email');
    expect(playbookCommand({ name: 'release-email' }, { id: 'v1.9.0' })).toBe('/release-email v1.9.0');
  });

  it('is read back into its word and its whole record', () => {
    expect(splitPlaybookCommand('/opensec sharepoint toolshell')).toEqual({
      word: '/opensec',
      record: 'sharepoint toolshell',
    });
    expect(splitPlaybookCommand('/opensec')).toEqual({ word: '/opensec', record: '' });
    expect(playbookNameOf('/release-email v1.9.0')).toBe('release-email');
  });
});

describe('the run parts', () => {
  it('are read off the wire as chunks of the stream', () => {
    const chunks = createUiChunkDecoder().push(encodeUiChunk(STEPS));
    expect(chunks).toEqual([STEPS]);
  });

  it('replaces the progress in place, so a run is one card', () => {
    const wire = createWireState();
    const started: ChatPart[] = applyChunk([], STEPS, wire);
    const moved = applyChunk(
      started,
      {
        ...STEPS,
        data: {
          ...STEPS.data,
          steps: [
            { text: 'Check the disk', state: 'done' },
            { ...STEPS.data.steps[1], state: 'waiting' },
          ],
        },
      },
      wire,
    );
    expect(moved).toHaveLength(1);
    expect(moved[0]).toMatchObject({ id: 'run-1', data: { steps: [{ state: 'done' }, { state: 'waiting' }] } });
  });

  it('survives a stored row, so a reload shows the same run', () => {
    const form: ChatPlaybookInputsPart = {
      type: 'data-playbook-inputs',
      data: {
        ref: '/release-email',
        title: 'Release email',
        fields: [
          {
            name: '$record',
            question: 'Which release?',
            kind: 'record',
            source: 'product-releases',
            required: true,
            value: { value: 'v1.9.0', label: 'Version 1.9' },
            from: 'command',
          },
        ],
      },
    };
    const stored: unknown = JSON.parse(JSON.stringify(storablePartsOf([form, STEPS])));
    expect(parseStoredParts(stored)).toEqual([form, STEPS]);
  });

  it('drops a payload it cannot draw', () => {
    expect(
      parsePlaybookInputs({ ref: '/x', title: 'X', fields: [{ name: 'a', question: 'A?', kind: 'slider' }] }),
    ).toBeNull();
    expect(parsePlaybookSteps({ ref: '/x', title: 'X', steps: [] })).toBeNull();
    expect(
      parsePlaybookSteps({ ref: '/x', title: 'X', steps: [{ text: 'a', state: 'nonsense' }] })?.steps[0].state,
    ).toBe('todo');
  });
});
