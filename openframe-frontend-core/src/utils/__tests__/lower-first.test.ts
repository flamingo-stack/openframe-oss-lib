import { describe, expect, it } from 'vitest';
import { lowerFirst } from '../format';

describe('lowerFirst', () => {
  it('reads a sentence as the second half of another', () => {
    expect(lowerFirst('Its build failed.')).toBe('its build failed');
    expect(lowerFirst('  Deleted by Ann Lee ')).toBe('deleted by Ann Lee');
  });
  it('keeps a word with capitals inside it as written', () => {
    expect(lowerFirst('OpenFrame did not answer')).toBe('OpenFrame did not answer');
    expect(lowerFirst('API key refused')).toBe('API key refused');
  });
});
