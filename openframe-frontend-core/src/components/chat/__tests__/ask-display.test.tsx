/**
 * `AskDisplay` — the guide-routing clarification card.
 *
 * Pins the two contracts a host depends on: the picked option's label reaches
 * `onSelect` VERBATIM (the backend resolves the user's reply against the labels
 * it offered, so a reworded send breaks routing), and the card is inert without
 * a handler (replayed history / observer surfaces must not offer a button that
 * would post into someone else's dialog).
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { AskDisplay } from '../ask-display';
import type { AskDisplayProps } from '../types';

/** Mirrors `LOCKED_HINT` in ../ask-display — the veil's tooltip and the
 *  group's screen-reader description are the same string by design. */
const LOCKED_HINT = 'This question was already answered';

const card = (question: string): AskDisplayProps['cards'][number] => ({
  question,
  options: [
    { label: 'Find documentation', description: 'How the feature works and how to set it up' },
    { label: 'Work with workspace data' },
  ],
});

describe('AskDisplay', () => {
  it('renders the question, numbered options and their descriptions', () => {
    render(<AskDisplay cards={[card('What do you want to work on?')]} />);

    expect(screen.getByText('What do you want to work on?')).toBeInTheDocument();
    expect(screen.getByText('1.')).toBeInTheDocument();
    expect(screen.getByText('Find documentation')).toBeInTheDocument();
    expect(screen.getByText('How the feature works and how to set it up')).toBeInTheDocument();
    expect(screen.getByText('2.')).toBeInTheDocument();
    expect(screen.getByText('Work with workspace data')).toBeInTheDocument();
  });

  it('sends the picked option label verbatim', () => {
    const onSelect = vi.fn();
    render(<AskDisplay cards={[card('Which one?')]} onSelect={onSelect} />);

    fireEvent.click(screen.getByText('Find documentation'));

    expect(onSelect).toHaveBeenCalledWith('Find documentation');
  });

  it("takes the person's own words as the last answer, trimmed, and never an empty one", () => {
    const onSelect = vi.fn();
    render(<AskDisplay cards={[card('Which one?')]} onSelect={onSelect} />);
    const own = screen.getByLabelText('Your own answer');
    const send = screen.getByRole('button', { name: 'Send your answer' });

    expect(screen.queryByText('3.')).toBeNull();
    expect(own).toHaveAttribute('placeholder', 'Custom Answer');
    fireEvent.click(send);
    expect(own).toHaveFocus();
    fireEvent.change(own, { target: { value: '  the front desk PC ' } });
    fireEvent.click(send);

    expect(onSelect).toHaveBeenCalledExactlyOnceWith('the front desk PC');
  });

  it('has no row for own words where only the listed answers are taken', () => {
    render(<AskDisplay cards={[{ ...card('Which one?'), listedOnly: true }]} onSelect={vi.fn()} />);

    expect(screen.queryByLabelText('Your own answer')).toBeNull();
    expect(screen.getAllByRole('button')).toHaveLength(2);
  });

  it('renders locked without a handler: options disabled and veiled', () => {
    render(<AskDisplay cards={[card('Which one?')]} />);

    // Kept as buttons on purpose — assistive tech should hear "dimmed button",
    // not read the options as prose that was never actionable.
    const options = screen.getAllByRole('button');
    expect(options).toHaveLength(3);
    expect(screen.getByLabelText('Your own answer')).toBeDisabled();
    for (const option of options) expect(option).toBeDisabled();

    // The veil carries the visible lock: it dims the block, owns the pointer
    // (not-allowed cursor anywhere over it) and explains itself on hover.
    // Found by its tooltip — that string IS the affordance under test.
    expect(screen.getByTitle(LOCKED_HINT)).toHaveClass('cursor-not-allowed');
  });

  it('tells assistive tech WHY the options are disabled', () => {
    const { rerender } = render(<AskDisplay cards={[card('Which one?')]} />);

    // The veil is decorative (aria-hidden), so its `title` never reaches a
    // screen reader — the group's description is what does. Asserted from the
    // description's side: the sr-only text exists, and `aria-describedby`
    // points AT it.
    const describedBy = screen.getByRole('group').getAttribute('aria-describedby');
    expect(describedBy).toBeTruthy();
    expect(screen.getByText(LOCKED_HINT, { selector: '.sr-only' })).toHaveAttribute('id', describedBy);

    // An answerable card describes nothing — there is no lock to explain.
    rerender(<AskDisplay cards={[card('Which one?')]} onSelect={vi.fn()} />);
    expect(screen.getByRole('group')).not.toHaveAttribute('aria-describedby');
  });

  it('hides the pager for a single card', () => {
    render(<AskDisplay cards={[card('Which one?')]} onSelect={vi.fn()} />);

    expect(screen.queryByText(/of 1/)).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Next question')).not.toBeInTheDocument();
  });

  it('pages through a run of cards, one question at a time, and loops at both ends', () => {
    render(<AskDisplay cards={[card('First?'), card('Second?'), card('Third?')]} onSelect={vi.fn()} />);

    expect(screen.getByText('1 of 3')).toBeInTheDocument();
    expect(screen.getByText('First?')).toBeInTheDocument();
    expect(screen.queryByText('Second?')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Previous question')).toBeEnabled();

    // Back from the first question is the last one.
    fireEvent.click(screen.getByLabelText('Previous question'));
    expect(screen.getByText('3 of 3')).toBeInTheDocument();
    expect(screen.getByText('Third?')).toBeInTheDocument();
    expect(screen.getByLabelText('Next question')).toBeEnabled();

    // Next from the last question is the first one.
    fireEvent.click(screen.getByLabelText('Next question'));
    expect(screen.getByText('1 of 3')).toBeInTheDocument();

    fireEvent.click(screen.getByLabelText('Next question'));
    expect(screen.getByText('2 of 3')).toBeInTheDocument();
    expect(screen.getByText('Second?')).toBeInTheDocument();
  });
});
