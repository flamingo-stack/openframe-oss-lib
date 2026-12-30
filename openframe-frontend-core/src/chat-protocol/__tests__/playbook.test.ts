import { describe, expect, it } from 'vitest';

import { applyChunk, createWireState } from '../apply-chunk';
import { type ChatPart, parseStoredParts, storablePartsOf } from '../chat-message';
import {
  type ChatPlaybookInputsPart,
  type ChatPlaybookStepsPart,
  commandAbout,
  parsePlaybookInputs,
  parsePlaybookSteps,
  PLAYBOOK_WIRE_LIMITS,
  playbookCommand,
  playbookOfMessage,
  playbookStartedByChip,
  readPlaybookCommand,
  sentByChip,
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
      { text: 'Delete old files', state: 'todo', tool: 'MESHCENTRAL' },
    ],
  },
};

describe('a playbook command', () => {
  it('is built from the row, with the record after it', () => {
    expect(playbookCommand({ name: 'release-email' })).toBe('/release-email');
    expect(playbookCommand({ name: 'release-email' }, { id: 'v1.9.0' })).toBe('/release-email v1.9.0');
  });

  it('takes its record the same way through its group, and is unchanged with none', () => {
    expect(commandAbout('/devices disk-cleanup', 'record://device/d-1')).toBe(
      '/devices disk-cleanup record://device/d-1',
    );
    expect(commandAbout('/devices disk-cleanup')).toBe('/devices disk-cleanup');
    expect(commandAbout('/devices disk-cleanup', null)).toBe('/devices disk-cleanup');
  });

  it('is read back into its name and its whole record', () => {
    expect(readPlaybookCommand(playbookCommand({ name: 'opensec' }, { id: 'sharepoint toolshell' }))).toEqual({
      name: 'opensec',
      typed: 'sharepoint toolshell',
    });
  });
});

describe('what a tap sends', () => {
  const chip = { label: 'How long does setup take?', prompt: 'Explain the setup', playbook: '/faqs setup-time' };

  it('is the words tapped, with the playbook they start beside them', () => {
    expect(sentByChip(chip)).toEqual({ text: chip.label, playbook: { ref: '/faqs setup-time', start: 'chip' } });
  });

  it('carries what the page answers for it', () => {
    const answers = { device: 'record://device/d-1' };
    expect(playbookStartedByChip({ ...chip, answers })).toEqual({
      ref: '/faqs setup-time',
      start: 'chip',
      inputs: answers,
    });
  });

  it('is the prompt of a plain chip, else its label, and starts nothing', () => {
    expect(sentByChip({ label: 'Plans', prompt: 'Compare the plans' })).toEqual({ text: 'Compare the plans' });
    expect(sentByChip({ label: 'Plans' })).toEqual({ text: 'Plans' });
    expect(playbookStartedByChip({})).toBeUndefined();
  });
});

describe('the playbook a message starts', () => {
  it.each([
    ['a typed command', '/faqs setup-time', '/faqs setup-time'],
    ['one with spaces around it', ' \n/faqs setup-time\t', '/faqs setup-time'],
    ['words', 'How long does setup take?', undefined],
    ['a command in the middle of words', 'see /faqs setup-time', undefined],
    ['a name no command can have', '/Faqs setup-time', undefined],
  ])('is read from %s', (_what, text, ref) => {
    expect(playbookOfMessage(text)).toEqual(ref ? { ref } : undefined);
  });

  it('is the one named beside the words, whatever they are', () => {
    const named = { ref: '/faqs setup-time', start: 'chip' as const };
    expect(playbookOfMessage('How long does setup take?', named)).toBe(named);
    expect(playbookOfMessage('/blogs pricing', named)).toBe(named);
  });

  it('is none past the longest address a request may carry', () => {
    const longest = `/docs ${'a'.repeat(PLAYBOOK_WIRE_LIMITS.ref - '/docs '.length)}`;
    expect(playbookOfMessage(longest)).toEqual({ ref: longest });
    expect(playbookOfMessage(`${longest}a`)).toBeUndefined();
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

  it('keeps an open link only to the web, the OpenFrame app or a path on this site', () => {
    const openUrlOf = (openUrl: string) =>
      parsePlaybookSteps({ ref: '/x', title: 'X', steps: [{ text: 'a' }], openUrl })?.openUrl;
    expect(openUrlOf('https://openframe.ai/run')).toBe('https://openframe.ai/run');
    expect(openUrlOf('http://localhost:3000/run')).toBe('http://localhost:3000/run');
    // A card stored with the desktop app's own address opens anywhere now.
    expect(openUrlOf('openframe-console://ai/playbook?name=%2Fx')).toBe(
      'https://hub.openframe.ai/open/ai/playbook?name=%2Fx',
    );
    // An open link stays on the environment it was written for, with everything it carries.
    const onStage = 'https://hub.openframe.miami/open/ticket/view?id=7&later=1';
    expect(openUrlOf(onStage)).toBe(onStage);
    expect(openUrlOf('/runs/1')).toBe('/runs/1');
    expect(openUrlOf('javascript:alert(1)')).toBeUndefined();
    expect(openUrlOf(' JavaScript:alert(1)')).toBeUndefined();
    expect(openUrlOf('data:text/html,<script>alert(1)</script>')).toBeUndefined();
    expect(openUrlOf('//evil.example/run')).toBeUndefined();
    expect(openUrlOf('/\\evil.example/run')).toBeUndefined();
    expect(openUrlOf('https://open\u200bframe.ai')).toBeUndefined();
  });
});
