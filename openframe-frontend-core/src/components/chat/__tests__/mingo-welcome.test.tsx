import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { MingoWelcome } from '../mingo-welcome';

const actions = (count: number) =>
  Array.from({ length: count }, (_, i) => ({
    id: `a-${i}`,
    label: `Action ${i}`,
    description: i === 0 ? 'Says what it does' : undefined,
    prompt: `Prompt ${i}`,
    onClick: vi.fn(),
  }));
const suggestions = () => screen.getByRole('group', { name: 'Suggestions' });
const row = () => screen.getByRole('group', { name: 'Quick actions' });

describe('MingoWelcome', () => {
  it('tells the first four actions and leaves the others to the row', () => {
    const six = actions(6);
    render(<MingoWelcome quickActions={six} />);
    const told = within(suggestions()).getAllByRole('button');
    expect(told).toHaveLength(4);
    expect(told[0]).toHaveTextContent('Says what it does');
    expect(told[1]).toHaveTextContent('Prompt 1');
    fireEvent.click(told[1]);
    expect(six[1].onClick).toHaveBeenCalledTimes(1);
    expect(within(row()).queryByText('Action 0')).toBeNull();
    expect(within(row()).getByRole('button', { name: 'Action 4' })).toBeInTheDocument();
    expect(within(row()).getByRole('button', { name: 'All quick actions' })).toBeInTheDocument();
  });

  it('scrolls the cards of a chat that has them and keeps every quick action in the row', () => {
    const cards = actions(6).map((card, i) => ({ ...card, id: `c-${i}`, label: `Command ${i}` }));
    render(<MingoWelcome quickActions={actions(3)} cards={cards} />);
    fireEvent.click(within(suggestions()).getAllByRole('button', { name: /Command 4/ })[0]);
    expect(cards[4].onClick).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('group', { name: 'Quick actions' })).toBeTruthy();
  });

  it('keeps the cards in place while they are read', () => {
    render(<MingoWelcome quickActions={actions(3)} cardsLoading />);
    expect(within(suggestions()).getAllByRole('button')).toHaveLength(3);
  });

  it('draws four rows while the actions are read, with nothing to press', () => {
    render(<MingoWelcome quickActions={[]} quickActionsLoading />);
    const rows = within(suggestions()).getAllByRole('button');
    expect(rows).toHaveLength(4);
    for (const button of rows) expect(button).toBeDisabled();
  });

  it('is the greeting alone on a page with no action', () => {
    render(<MingoWelcome quickActions={[]} />);
    expect(screen.getByText("Hey, I'm Mingo")).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Suggestions' })).toBeNull();
  });
});
