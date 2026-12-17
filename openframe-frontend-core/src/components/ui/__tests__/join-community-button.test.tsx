import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { JoinCommunityButton } from '../join-community-button';

describe('JoinCommunityButton', () => {
  it('links to the community and says the host’s wording', () => {
    render(<JoinCommunityButton label="Join Community" />);
    const link = screen.getByRole('link', { name: 'Join Community on Slack' });
    expect(link.getAttribute('href')).toMatch(/^https:\/\//);
    expect(link.textContent).toContain('Join Community');
  });

  it('takes the host’s own address', () => {
    render(<JoinCommunityButton label="Join" href="https://example.test/join" />);
    expect(screen.getByRole('link', { name: 'Join on Slack' }).getAttribute('href')).toBe('https://example.test/join');
  });
});
