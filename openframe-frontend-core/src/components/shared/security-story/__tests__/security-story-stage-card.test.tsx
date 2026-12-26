import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { AgentIdentityProvider } from '../../../agent-identity';
import { storyCardDate } from '../security-story-figures';
import { SecurityStoryStageCard, type SecurityStoryStageCardProps } from '../security-story-stage-card';
import { STORY } from './fixtures';

const show = (props: SecurityStoryStageCardProps) =>
  render(
    <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
      <SecurityStoryStageCard {...props} />
    </AgentIdentityProvider>,
  );

describe('SecurityStoryStageCard', () => {
  it('offers the story and how the assistant fixes it, and is not itself a link', () => {
    show({ story: STORY });
    expect(screen.getAllByRole('link')).toHaveLength(2);
    const read = screen.getByRole('link', { name: 'Read the story' }).getAttribute('href');
    expect(read).toContain(STORY.slug);
    expect(screen.getByRole('link', { name: 'See how Mingo fixes it' })).toHaveAttribute('href', `${read}#story-agent`);
  });

  it('offers only the story when there is nothing to fix', () => {
    show({ story: { ...STORY, script: null, steps: [] } });
    expect(screen.getAllByRole('link')).toHaveLength(1);
    expect(screen.queryByText(/fixes it/)).toBeNull();
  });

  it('shows at most three key points, and the next stories behind it as decoration', () => {
    const point = { text: 'A point.', refs: [] };
    show({
      story: { ...STORY, highlights: [point, point, point, point] },
      next: ['Azure under attack', "Microsoft's December update", 'A fourth'],
    });
    expect(within(screen.getByRole('list')).getAllByRole('listitem')).toHaveLength(3);
    expect(screen.queryByText('A fourth')).toBeNull();
    // In the page, and not among what is read out.
    expect(screen.getAllByRole('paragraph')).not.toContain(screen.getByText('Azure under attack'));
  });

  it('offers nothing to press while it loads', () => {
    show({ loading: true });
    expect(screen.queryByRole('link')).toBeNull();
    expect(screen.queryByRole('heading')).toBeNull();
  });
});

describe('storyCardDate', () => {
  it('says the year only when it is not this one', () => {
    const now = new Date('2026-12-26T12:00:00Z');
    expect(storyCardDate('2026-12-21', now)).toBe('Dec 21');
    expect(storyCardDate('2026-12-21T23:30:00+00:00', now)).toBe('Dec 21');
    expect(storyCardDate('2025-07-20', now)).toBe('Jul 20, 2025');
  });
});
