import { describe, expect, it } from 'vitest';

import { parseAsk } from '../ask';
import { parsePlaybookInputs, parsePlaybookSteps } from '../playbook';

const runOf = (listedOnly?: boolean) => ({
  ref: '/patch',
  title: 'Patch',
  listedOnly,
  steps: [{ text: 'Ask', state: 'waiting' }],
});

describe('a playbook that takes only the answers it lists', () => {
  it('says so of its run and its form, and one that does not says nothing', () => {
    expect(parsePlaybookSteps(runOf(true))?.listedOnly).toBe(true);
    expect(parsePlaybookSteps(runOf())).not.toHaveProperty('listedOnly');
    const field = {
      name: 'when',
      question: 'When?',
      kind: 'choice',
      required: true,
      options: [{ value: 'Now', label: 'Now' }],
    };
    const form = (listed: object) =>
      parsePlaybookInputs({ ref: '/patch', title: 'Patch', fields: [{ ...field, ...listed }] });
    expect(form({ listedOnly: true })?.fields[0].listedOnly).toBe(true);
    expect(form({})?.fields[0]).not.toHaveProperty('listedOnly');
  });

  it('a question says so itself, off the stream and out of history alike', () => {
    const ask = { question: 'When?', options: [{ label: 'Now' }, { label: 'Tonight' }] };
    expect(parseAsk({ ...ask, listedOnly: true })).toEqual({ ...ask, listedOnly: true });
    // OpenFrame's history answers null on a question that also takes the person's own words.
    expect(parseAsk({ ...ask, listedOnly: null })).toEqual(ask);
  });
});
