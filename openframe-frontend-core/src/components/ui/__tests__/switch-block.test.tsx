import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { LoadingScope } from '../loading-scope';
import { SwitchBlock } from '../switch-block';

const PROPS = { label: 'Weekly recap', description: 'What to do this week.', checked: true };

describe('SwitchBlock', () => {
  it('names the switch by its label and describes it, and its label toggles it', () => {
    const onCheckedChange = vi.fn();
    render(<SwitchBlock {...PROPS} onCheckedChange={onCheckedChange} />);
    const control = screen.getByRole('switch', { name: 'Weekly recap' });
    expect(control).toBeChecked();
    expect(control).toHaveAccessibleDescription('What to do this week.');
    fireEvent.click(screen.getByText('Weekly recap'));
    expect(onCheckedChange).toHaveBeenCalledWith(false);
  });

  it('shows the mark of what it is about, which names nothing itself', () => {
    render(<SwitchBlock {...PROPS} icon={<svg data-testid="mark" aria-hidden="true" />} onCheckedChange={vi.fn()} />);
    expect(screen.getByTestId('mark')).toBeInTheDocument();
    expect(screen.getByRole('switch', { name: 'Weekly recap' })).toBeChecked();
  });

  it('keeps its words and draws no switch while its value is read', () => {
    render(
      <LoadingScope>
        <SwitchBlock {...PROPS} onCheckedChange={vi.fn()} />
      </LoadingScope>,
    );
    expect(screen.getByText('Weekly recap')).toBeInTheDocument();
    expect(screen.queryByRole('switch', { hidden: true })).not.toBeInTheDocument();
  });
});
