import { expect, it } from 'vitest';
import { readCommandArgument, shownArgument, writeCommandArgument } from '../command-argument';

const shows = { actions: [{ id: 'display' as const, label: 'Show one' }] };

it('reads back what it writes, in every form', () => {
  for (const form of ['words', 'find', 'display'] as const) {
    const typed = writeCommandArgument(form, 'blogs', 'hipaa checklist').slice('/blogs '.length);
    expect(readCommandArgument(shows, typed)).toEqual({ query: 'hipaa checklist', form });
  }
});

it('takes "display" as the form only before a value', () => {
  expect(shownArgument('Display "hipaa"')).toBe('"hipaa"');
  expect(shownArgument('displays of data')).toBeNull();
  expect(shownArgument('display')).toBeNull();
});
