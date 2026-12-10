import { describe, expect, it } from 'vitest';
import { securityStoryMoneyFigure, type SecurityStoryImpact } from '../../../../types/security-story';
import { figureShare } from '../security-story-display';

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
  const impact = (money: SecurityStoryImpact['money']): SecurityStoryImpact =>
    ({
      money,
      time: null,
      data: null,
      law: null,
      note: null,
      revenueBands: [band('small', '$1'), band('mid', '$2')],
    }) as unknown as SecurityStoryImpact;
  it("prefers the story's own figure", () => {
    expect(securityStoryMoneyFigure(impact({ value: '$9', label: 'own', study: null } as never), 'mid')?.value).toBe(
      '$9',
    );
  });
  it('falls back to the chosen band, else the first', () => {
    expect(securityStoryMoneyFigure(impact(null), 'mid')?.value).toBe('$2');
    expect(securityStoryMoneyFigure(impact(null))?.value).toBe('$1');
  });
});
