/* oxlint-disable testing-library/no-node-access -- A card's check mark: its tooltip listens on the role-less wrapper
 * around the mark, and what is under test beside it is that the mark adds no keyboard stop inside the card's link,
 * which no `screen` query counts. */
import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { SecurityStoryCard } from '../security-story-card';
import { SecurityStoryCheckers } from '../security-story-checkers';
import { STORY } from './fixtures';

/** Point at a card's check mark: the tooltip listens on the wrapper around the mark and the faces. */
const hoverMark = (faces: HTMLElement) => {
  const trigger = faces.parentElement?.parentElement as HTMLElement;
  fireEvent.pointerEnter(trigger, { pointerType: 'mouse' });
  fireEvent.mouseEnter(trigger);
};
/** The keyboard stops inside an element. */
const stopsIn = (root: HTMLElement) => root.querySelectorAll('[tabindex="0"]').length;

describe("a card's check mark", () => {
  it.each(['default', 'digest'] as const)('says what the check mark means and names everyone, on a %s card', size => {
    render(<SecurityStoryCard story={STORY} size={size} />);
    const mark = screen.getByRole('group', { name: 'Checked by OpenSec editors: Ada Lovelace, Lin Chen' });
    hoverMark(mark);
    expect(screen.getByRole('tooltip')).toHaveTextContent('Checked by OpenSec editors: Ada Lovelace, Lin Chen');
    // One tooltip for the mark and the faces: a face opens none of its own.
    expect(within(mark).queryByTitle('Lin Chen')).not.toBeInTheDocument();
  });

  it('shows what the check mark means while the card has the keyboard, and adds no stop inside its link', () => {
    render(<SecurityStoryCard story={{ ...STORY, checkers: STORY.checkers?.slice(0, 1) }} />);
    const card = screen.getByRole('link');
    vi.spyOn(card, 'matches').mockReturnValue(true);
    fireEvent.focus(card);
    expect(screen.getByRole('tooltip')).toHaveTextContent('Checked by an OpenSec editor: Ada Lovelace');
    expect(within(card).queryByRole('button')).not.toBeInTheDocument();
    expect(stopsIn(card)).toBe(0);
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(screen.queryByRole('tooltip')).not.toBeInTheDocument();
    fireEvent.focus(card);
    fireEvent.blur(card);
    expect(screen.queryByRole('tooltip')).not.toBeInTheDocument();
  });

  it('is a keyboard stop of its own only on a card that is not one link', () => {
    const { container, rerender } = render(<SecurityStoryCheckers checkers={STORY.checkers} standalone />);
    expect(stopsIn(container)).toBe(1);
    rerender(<SecurityStoryCheckers checkers={STORY.checkers} />);
    expect(stopsIn(container)).toBe(0);
  });
});
