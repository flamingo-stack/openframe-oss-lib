import { describe, expect, it } from 'vitest';
import {
  securityStoryUrgencyFromUrl,
  securityStoryVerdict,
  visibleSecurityStoryQuestions,
  type SecurityStoryQuestion,
  type SecurityStoryVerdict,
} from '../security-story';

const QUESTIONS: SecurityStoryQuestion[] = [
  { id: 'a', question: 'Do you run SharePoint on your own servers?', howToFind: 'Ask IT.', showIf: null },
  {
    id: 'b',
    question: 'Can people reach it from the internet?',
    howToFind: 'Ask IT.',
    showIf: { questionId: 'a', answers: ['yes', 'not_sure'] },
  },
];
const VERDICTS: SecurityStoryVerdict[] = [
  { when: { a: ['no'] }, notAffected: true, text: 'You are not affected.' },
  { when: { a: ['yes', 'not_sure'], b: ['no'] }, notAffected: false, text: 'At risk, less exposed.' },
  { when: {}, notAffected: false, text: 'At risk now.' },
];
const STORY = { questions: QUESTIONS, verdicts: VERDICTS };

describe('securityStoryUrgencyFromUrl', () => {
  it('reads the URL spelling and the stored value, and nothing else', () => {
    expect(securityStoryUrgencyFromUrl('act-today')).toBe('act_today');
    expect(securityStoryUrgencyFromUrl('keep-an-eye-on')).toBe('watch');
    expect(securityStoryUrgencyFromUrl('this_week')).toBe('this_week');
    expect(securityStoryUrgencyFromUrl('soon')).toBeNull();
    expect(securityStoryUrgencyFromUrl('')).toBeNull();
    expect(securityStoryUrgencyFromUrl(null)).toBeNull();
  });
});

describe('visibleSecurityStoryQuestions', () => {
  it('holds a conditional question back until its condition is answered', () => {
    expect(visibleSecurityStoryQuestions(QUESTIONS, {}).map(q => q.id)).toEqual(['a']);
    expect(visibleSecurityStoryQuestions(QUESTIONS, { a: 'no' }).map(q => q.id)).toEqual(['a']);
    expect(visibleSecurityStoryQuestions(QUESTIONS, { a: 'not_sure' }).map(q => q.id)).toEqual(['a', 'b']);
  });
});

describe('securityStoryVerdict', () => {
  it('gives no verdict while a visible question is unanswered', () => {
    expect(securityStoryVerdict(STORY, {})).toBeNull();
    expect(securityStoryVerdict(STORY, { a: 'yes' })).toBeNull();
  });

  it('takes the first verdict whose every condition holds', () => {
    expect(securityStoryVerdict(STORY, { a: 'no' })?.notAffected).toBe(true);
    expect(securityStoryVerdict(STORY, { a: 'yes', b: 'no' })?.text).toBe('At risk, less exposed.');
  });

  it('falls back to the verdict with no conditions', () => {
    expect(securityStoryVerdict(STORY, { a: 'yes', b: 'yes' })?.text).toBe('At risk now.');
  });

  it('ignores the answer to a question that is hidden again', () => {
    // b was answered while visible, then a changed to "no": only a counts.
    expect(securityStoryVerdict(STORY, { a: 'no', b: 'yes' })?.notAffected).toBe(true);
  });
});
