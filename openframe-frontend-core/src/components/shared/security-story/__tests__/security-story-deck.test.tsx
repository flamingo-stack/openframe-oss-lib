/* oxlint-disable testing-library/no-container, testing-library/no-node-access -- A deck's cards behind: the contract
 * is where each stands (its transform, its order), the same loading and loaded, on role-less frames no `screen`
 * query reaches. */
import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { AgentIdentityProvider } from '../../../agent-identity';
import { SecurityStoryDeck, securityStoryDeckRoom, type SecurityStoryDeckProps } from '../security-story-deck';
import { storyCardDate } from '../security-story-figures';
import { STORY } from './fixtures';

const STORIES = ['One', 'Two', 'Three'].map(name => ({
  ...STORY,
  slug: name.toLowerCase(),
  title: `The ${name} story`,
  shortTitle: `${name} in short`,
  url: `https://site-a.test/stories/${name.toLowerCase()}`,
}));

/** The deck, loading as many cards as it holds stories. */
const deck = (props: Partial<SecurityStoryDeckProps>) => (
  <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
    <SecurityStoryDeck skeletonCount={STORIES.length} {...props} />
  </AgentIdentityProvider>
);
/** The short titles on the edges that show: every card's but the front one's. */
const edges = () =>
  screen
    .getAllByRole('button', { hidden: true })
    .filter(edge => !edge.className.includes('pointer-events-none'))
    .map(edge => edge.textContent);

describe('SecurityStoryDeck', () => {
  it('offers the story in front and how the assistant fixes it', () => {
    render(deck({ stories: STORIES.slice(0, 1) }));
    const read = screen.getByRole('link', { name: 'Read the story' }).getAttribute('href');
    expect(read).toContain('/stories/one');
    expect(screen.getByRole('link', { name: 'See how Mingo fixes it' })).toHaveAttribute('href', `${read}#story-steps`);
  });

  it('offers only the story when there is nothing to fix', () => {
    render(deck({ stories: [{ ...STORY, script: null, steps: [] }] }));
    expect(screen.getAllByRole('link')).toHaveLength(1);
  });

  it('names the stories behind on their edges, and a press on one asks for it', () => {
    const onSelect = vi.fn();
    const { rerender } = render(deck({ stories: STORIES, index: 0, onSelect }));
    expect(edges()).toEqual(['Two in short', 'Three in short']);
    fireEvent.click(screen.getByText('Three in short'));
    expect(onSelect).toHaveBeenCalledWith(2);
    rerender(deck({ stories: STORIES, index: 2, onSelect }));
    expect(edges()).toEqual(['One in short', 'Two in short']);
  });

  it('gives every story it is handed a card that shows, each on its own place, loading and loaded', () => {
    const five = ['one', 'two', 'three', 'four', 'five'].map(slug => ({ ...STORIES[0], slug, shortTitle: slug }));
    const { container, rerender } = render(deck({ stories: five }));
    const places = () => [
      container.querySelector('div')?.style.paddingTop,
      ...[...container.querySelectorAll<HTMLElement>('[data-depth]')].map(
        ({ style, className }) => `${style.transform} ${style.zIndex} ${className}`,
      ),
    ];
    const loaded = places();
    expect(edges()).toEqual(['two', 'three', 'four', 'five']);
    expect(new Set(loaded).size).toBe(five.length + 1);
    expect(loaded[0]).toBe(`${securityStoryDeckRoom(five.length)}px`);
    expect(loaded.join(' ')).not.toContain('invisible');
    rerender(deck({ loading: true, skeletonCount: five.length }));
    expect(places()).toEqual(loaded);
  });

  it('has every story in the page, so its links are there before it comes up', () => {
    render(deck({ stories: STORIES, index: 0 }));
    expect(screen.getAllByText('Read the story')).toHaveLength(3);
  });

  it('keeps the edges out of the keyboard order and unread: the tabs beside the deck are that way in', () => {
    render(deck({ stories: STORIES }));
    expect(screen.queryByRole('button')).toBeNull();
    for (const edge of screen.getAllByRole('button', { hidden: true })) expect(edge).toHaveAttribute('tabindex', '-1');
  });

  it('shows at most three key points', () => {
    const point = { text: 'A point.', refs: [] };
    render(deck({ stories: [{ ...STORY, highlights: [point, point, point, point] }] }));
    expect(within(screen.getByRole('list')).getAllByRole('listitem')).toHaveLength(3);
  });

  it('offers nothing to press while it loads', () => {
    render(deck({ loading: true }));
    expect(screen.queryByRole('link')).toBeNull();
    expect(screen.queryByRole('heading')).toBeNull();
    expect(screen.queryByRole('button', { hidden: true })).toBeNull();
  });
});

describe('securityStoryDeckRoom', () => {
  it('grows by the same edge for each card behind the front one, and one story or none takes no room', () => {
    const [none, one, two, five] = [0, 1, 2, 5].map(securityStoryDeckRoom);
    expect([none, one]).toEqual([0, 0]);
    expect(two).toBeGreaterThan(0);
    expect(five).toBe(4 * (two ?? 0));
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
