import { describe, expect, it } from 'vitest';
import { timezoneLabel, timezoneOptions } from './timezone-select';

describe('timezone options', () => {
  it('labels a zone with its name and GMT offset', () => {
    expect(timezoneLabel('America/New_York')).toMatch(/^America\/New York \(GMT[-+]\d+\)$/);
    expect(timezoneLabel('UTC')).toMatch(/^UTC/);
  });

  it('lists the IANA zones and keeps a current zone the runtime does not list', () => {
    const options = timezoneOptions('Mars/Olympus');
    expect(options[0]).toEqual({ value: 'Mars/Olympus', label: 'Mars/Olympus' });
    expect(options.some(o => o.value === 'Europe/Rome')).toBe(true);
    expect(timezoneOptions().some(o => o.value === 'Mars/Olympus')).toBe(false);
  });
});
