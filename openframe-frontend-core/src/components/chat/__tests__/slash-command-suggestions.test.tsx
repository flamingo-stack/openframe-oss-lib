/**
 * The `/` list never moves under the pointer (that rows keep one height when highlighted is measured in a browser):
 * - only a moving pointer takes the highlight (rows that slide under a resting pointer change nothing);
 * - the list scrolls to a highlight the keyboard moved, never to one the pointer took.
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { arrangeSlashCommands } from '../../../chat-protocol/slash-command-sections';
import { SlashCommandSuggestions } from '../slash-command-suggestions';
import type { SlashCommandSummary } from '../types';

const commands: SlashCommandSummary[] = [
  {
    id: 'change-set',
    description: 'The change set',
    actions: [],
    label: 'Change set',
    section: { key: 'lookups', label: 'Look up' },
  },
  {
    id: 'symbols',
    description: 'Find a definition',
    actions: [{ id: 'browse', label: 'Recent' }],
    label: 'Symbols',
    section: { key: 'lookups', label: 'Look up' },
  },
];

const scrollIntoView = vi.fn();
beforeEach(() => {
  scrollIntoView.mockClear();
  Element.prototype.scrollIntoView = scrollIntoView;
});
afterEach(() => {
  delete (Element.prototype as Partial<Element>).scrollIntoView;
});

function list(highlightedIdx: number, onHover = vi.fn()) {
  return (
    <SlashCommandSuggestions
      id="slash-menu"
      rows={arrangeSlashCommands(commands, '')}
      highlightedIdx={highlightedIdx}
      onHover={onHover}
      onSelect={vi.fn()}
      onAction={vi.fn()}
    />
  );
}

describe('SlashCommandSuggestions', () => {
  it('a resting pointer that rows slide under takes no highlight; a moving one does', () => {
    const onHover = vi.fn();
    render(list(0, onHover));
    const second = screen.getAllByRole('menuitem')[1];
    fireEvent.mouseEnter(second);
    expect(onHover).not.toHaveBeenCalled();
    fireEvent.pointerMove(second);
    expect(onHover).toHaveBeenCalledWith(1);
  });

  it('scrolls to a highlight the keyboard moved, never to one the pointer took', () => {
    const onHover = vi.fn();
    const { rerender } = render(list(0, onHover));
    scrollIntoView.mockClear();

    fireEvent.pointerMove(screen.getAllByRole('menuitem')[1]);
    rerender(list(1, onHover));
    expect(scrollIntoView).not.toHaveBeenCalled();

    rerender(list(0, onHover)); // ArrowUp in the composer
    expect(scrollIntoView).toHaveBeenCalledTimes(1);
  });
});

it('names its rows, so the editor can point at the highlighted one', () => {
  render(list(1));
  const menu = screen.getByRole('menu');
  expect(menu.id).toBe('slash-menu');
  expect(screen.getAllByRole('menuitem')[1].id).toBe('slash-menu-row-1');
});
