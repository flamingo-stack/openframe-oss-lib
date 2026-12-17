/** The loading row holds the height of the row it stands for: the menu's trigger when the model is picked here. */

import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ModelDisplay } from '../model-display';

describe('ModelDisplay loading', () => {
  it('holds the menu trigger height when the model is picked from a menu', () => {
    render(
      <ModelDisplay
        data-testid="row"
        loading
        provider="ANTHROPIC"
        modelName="Claude"
        modelMenu={{ disabled: true, groups: [] }}
      />,
    );
    expect(screen.getByTestId('row')).toHaveClass('min-h-6');
    expect(screen.queryByText('Claude')).not.toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it("keeps the name line's height without a menu", () => {
    render(<ModelDisplay data-testid="row" loading provider="ANTHROPIC" modelName="Claude" />);
    expect(screen.getByTestId('row')).not.toHaveClass('min-h-6');
    expect(screen.queryByText('Claude')).not.toBeInTheDocument();
  });
});
