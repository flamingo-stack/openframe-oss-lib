import { describe, expect, it } from 'vitest';
import { securityStoryUrgencyFromUrl } from '../security-story-url';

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
