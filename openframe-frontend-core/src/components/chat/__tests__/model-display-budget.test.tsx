/**
 * The model row's token tail is the chat's context budget (the agent compacts the chat's
 * memory before it fills), not the model's window: it says so, and only once the budget
 * is known.
 */

import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ModelDisplay } from '../model-display';

describe('ModelDisplay context budget', () => {
  it('shows the tokens held against the budget', () => {
    const { container } = render(
      <ModelDisplay provider="anthropic" modelName="Claude" usedTokens={12_300} contextWindow={150_000} />,
    );
    expect(container).toHaveTextContent('12,300 / 150,000 context budget');
  });

  it('shows the budget before the first usage arrives', () => {
    const { container } = render(<ModelDisplay provider="anthropic" modelName="Claude" contextWindow={150_000} />);
    expect(container).toHaveTextContent('— / 150,000 context budget');
  });

  it('has no tail while the budget is unknown', () => {
    render(<ModelDisplay provider="anthropic" modelName="Claude" usedTokens={12_300} />);
    expect(screen.queryByText(/context budget/)).not.toBeInTheDocument();
  });
});

/**
 * In a narrow chat column the counter must stay on one line (the composer dock keeps its height when the usage arrives):
 * it never wraps, the row is a size container, and the words drop out of sight below the threshold while screen readers
 * still read them. jsdom applies neither, so these pin the classes; the layout itself is checked in the browser.
 */
describe('ModelDisplay counter on a narrow row', () => {
  it('never wraps the counter and lets the row measure itself', () => {
    render(
      <ModelDisplay
        data-testid="model-row"
        provider="anthropic"
        modelName="Claude"
        usedTokens={12_300}
        contextWindow={150_000}
      />,
    );
    expect(screen.getByTestId('model-row')).toHaveClass('@container', 'min-w-0');
    const counter = screen.getByText(
      (_, element) => element?.tagName === 'SPAN' && element.textContent === '12,300 / 150,000 context budget',
    );
    expect(counter).toHaveClass('whitespace-nowrap', 'shrink-0');
  });

  it('hides the words only visually, so the plain counter still says what it counts', () => {
    render(<ModelDisplay provider="anthropic" modelName="Claude" usedTokens={12_300} contextWindow={150_000} />);
    const words = screen.getByText(/context budget/);
    expect(words).toHaveClass('sr-only');
    expect(words.className).toMatch(/@\[\d+rem\]:not-sr-only/);
    expect(words).not.toHaveClass('hidden');
  });

  it('lets a long model name give way instead of the counter', () => {
    render(
      <ModelDisplay
        provider="anthropic"
        modelName="Claude Opus 4.8 with a very long display name"
        usedTokens={1_000_000}
        contextWindow={1_000_000}
      />,
    );
    expect(screen.getByText('Claude Opus 4.8 with a very long display name')).toHaveClass('truncate');
  });
});
