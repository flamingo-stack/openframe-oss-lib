import { render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SecurityStoryFacts } from '../security-story-facts';

describe('SecurityStoryFacts', () => {
  afterEach(() => vi.restoreAllMocks());

  it('draws a label that repeats as rows of their own, with no key warning', () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => {});
    render(
      <SecurityStoryFacts
        facts={[
          { label: 'CVE', value: 'CVE-2026-146868', code: true },
          { label: 'CVE', value: 'CVE-2026-155112', code: true },
        ]}
      />,
    );
    expect(screen.getByText('CVE-2026-146868')).toBeTruthy();
    expect(screen.getByText('CVE-2026-155112')).toBeTruthy();
    expect(screen.getAllByText('CVE')).toHaveLength(2);
    expect(error.mock.calls.some(call => String(call[0]).includes('same key'))).toBe(false);
  });
});
