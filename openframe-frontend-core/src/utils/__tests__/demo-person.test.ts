import { describe, expect, it } from 'vitest';
import { demoPersonAbout, demoPersonInSentence } from '../demo-person';

describe('the words for someone in a demo', () => {
  it('says what they do and where, in one line', () => {
    expect(demoPersonAbout({ role: 'Office manager', business: 'Winery' })).toBe('Office manager, winery');
    expect(demoPersonAbout({ role: 'Technician', business: 'IT provider' })).toBe('Technician, IT provider');
  });

  it('says what is known of them alone', () => {
    expect(demoPersonAbout({ role: 'Office manager' })).toBe('Office manager');
    expect(demoPersonAbout({ business: 'Winery' })).toBe('Winery');
    expect(demoPersonAbout({ role: null, business: null })).toBeUndefined();
  });

  it('names them in a sentence', () => {
    expect(demoPersonInSentence({ name: 'Nora Quill', role: 'Office manager' })).toBe('Nora Quill, office manager');
    expect(demoPersonInSentence({ name: 'Theo Marsh', role: 'IT lead' })).toBe('Theo Marsh, IT lead');
    expect(demoPersonInSentence({ name: 'Theo Marsh' })).toBe('Theo Marsh');
  });
});
