import { describe, expect, it } from 'vitest';
import type { SecurityStoryImpact } from '../../../../types/security-story';
import { compactMoneyValue, securityStoryMoneyFigure } from '../../../../utils/security-story-copy';
import { figureShare, isSingleFigure } from '../security-story-figures';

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
    expect(compactMoneyValue('$1,500')).toBe('$1.5K');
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

describe('isSingleFigure', () => {
  it('is one number with at most one word after it', () => {
    expect(isSingleFigure('$142K')).toBe(true);
    expect(isSingleFigure('241 days')).toBe(true);
    expect(isSingleFigure('30%')).toBe(true);
  });
  it('is not a range or a sentence', () => {
    expect(isSingleFigure('30 to 60 days')).toBe(false);
    expect(isSingleFigure('Every US state')).toBe(false);
  });
});
