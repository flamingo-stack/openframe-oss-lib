import { describe, expect, it } from 'vitest';
import type { SecurityStoryImpact } from '../../../../types/security-story';
import { compactMoneyValue, securityStoryMoneyFigure } from '../../../../utils/security-story-copy';
import { figureShare, securityStoryFacts, splitFigure } from '../security-story-figures';

describe('figureShare', () => {
  it('draws days as months of a year', () => {
    expect(figureShare('241 days')).toEqual({ filled: 8, cells: 12, words: 'About 8 of the 12 months of a year' });
  });
  it('draws percent as tenths', () => {
    expect(figureShare('30%')).toEqual({ filled: 3, cells: 10, words: '30% of them' });
  });
  it('draws nothing that is not a true share', () => {
    expect(figureShare('5 days')).toBeNull();
    expect(figureShare('400 days')).toBeNull();
    expect(figureShare('150%')).toBeNull();
    expect(figureShare('$142,000')).toBeNull();
    expect(figureShare('30 to 60 days')).toBeNull();
  });
});

describe('securityStoryMoneyFigure', () => {
  const band = (key: string, value: string) => ({ key, label: key, figure: { value, label: key, study: null } });
  const impact = (money: SecurityStoryImpact['money']): SecurityStoryImpact => ({
    money,
    time: null,
    data: null,
    law: null,
    note: null,
    revenueBands: [band('small', '$1'), band('mid', '$2')],
  });
  it("prefers the story's own figure", () => {
    expect(securityStoryMoneyFigure(impact({ value: '$9', label: 'own', study: null }), 'mid')?.value).toBe('$9');
  });
  it('falls back to the chosen band, else the first', () => {
    expect(securityStoryMoneyFigure(impact(null), 'mid')?.value).toBe('$2');
    expect(securityStoryMoneyFigure(impact(null))?.value).toBe('$1');
  });
});

describe('compactMoneyValue', () => {
  it('draws a sum of money short, with K, M or B', () => {
    expect(compactMoneyValue('$142,000')).toBe('$142K');
    expect(compactMoneyValue('$374,000')).toBe('$374K');
    expect(compactMoneyValue('$62,100,000')).toBe('$62.1M');
    expect(compactMoneyValue('$4,880,000')).toBe('$4.9M');
    expect(compactMoneyValue('$4.88 million')).toBe('$4.9M');
    expect(compactMoneyValue('€2 billion')).toBe('€2B');
  });
  it('draws anything else as written', () => {
    expect(compactMoneyValue('$900')).toBe('$900');
    expect(compactMoneyValue('241 days')).toBe('241 days');
    expect(compactMoneyValue('$10,000 to $50,000')).toBe('$10,000 to $50,000');
    expect(compactMoneyValue('Fines up to 4% of revenue')).toBe('Fines up to 4% of revenue');
  });
});

describe('splitFigure', () => {
  const shape = (value: string) => splitFigure(value).map(p => (p.number ? `#${p.text}` : p.text));
  it('keeps a number whole, its currency and scale included', () => {
    expect(shape('$141K')).toEqual(['#$141K']);
    expect(shape('$62.1M')).toEqual(['#$62.1M']);
    expect(shape('30%')).toEqual(['#30%']);
  });
  it('splits the words around the numbers off', () => {
    expect(shape('241 days')).toEqual(['#241', 'days']);
    expect(shape('30 to 60 days')).toEqual(['#30', 'to', '#60', 'days']);
    expect(shape('up to 4% of revenue')).toEqual(['up to', '#4%', 'of revenue']);
  });
  it('is one part of words when there is no number', () => {
    expect(shape('Every US state')).toEqual(['Every US state']);
  });
});

describe('securityStoryFacts', () => {
  const story = {
    firstReportedAt: '2026-12-18',
    publishedAt: '2026-12-21T09:23:14Z',
    checkedAt: '2026-12-21T09:23:14Z',
    postCount: 9,
    linkCount: 1,
  };

  it('states when it was reported and when we published it, on the story page', () => {
    expect(securityStoryFacts(story)).toEqual(['Reported Dec 18, 2026', 'published Dec 21, 2026', '10 sources']);
  });

  it('states a later recheck as an update', () => {
    expect(securityStoryFacts({ ...story, checkedAt: '2026-12-23T10:00:00Z' })).toEqual([
      'Reported Dec 18, 2026',
      'published Dec 21, 2026',
      'updated Dec 23, 2026',
      '10 sources',
    ]);
  });

  it('states one date once when it was published the day it was reported', () => {
    expect(
      securityStoryFacts({ ...story, publishedAt: '2026-12-18T15:00:00Z', checkedAt: '2026-12-18T15:00:00Z' }),
    ).toEqual(['Dec 18, 2026', '10 sources']);
  });

  it('keeps a card to the day it was reported', () => {
    expect(securityStoryFacts(story, true)).toEqual(['Dec 18, 2026']);
  });
});
