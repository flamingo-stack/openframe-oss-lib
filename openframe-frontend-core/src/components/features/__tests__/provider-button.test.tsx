import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { ProviderButton } from '../provider-button';

describe('ProviderButton', () => {
  it('draws the mark alone, named for a screen reader, and signs in with that provider', () => {
    const onClick = vi.fn();
    render(<ProviderButton provider="google" iconOnly onClick={onClick} />);
    const button = screen.getByRole('button', { name: 'Continue with Google' });
    expect(button.textContent).toBe('');
    fireEvent.click(button);
    expect(onClick).toHaveBeenCalledTimes(1);
  });

  it('says it is busy and takes no second click while a sign-in starts', () => {
    const onClick = vi.fn();
    render(<ProviderButton provider="slack" iconOnly loading onClick={onClick} />);
    const button = screen.getByRole('button', { name: 'Continue with Slack' });
    expect(button.getAttribute('aria-busy')).toBe('true');
    fireEvent.click(button);
    expect(onClick).not.toHaveBeenCalled();
  });

  it('marks the provider used last, for the eye and for a screen reader', () => {
    render(<ProviderButton provider="microsoft" lastUsed onClick={() => {}} />);
    const button = screen.getByRole('button', { name: 'Continue with Microsoft, last used' });
    expect(button.textContent).toContain('Last used');
  });

  it('has no badge otherwise', () => {
    render(<ProviderButton provider="microsoft" onClick={() => {}} />);
    expect(screen.queryByText('Last used')).toBeNull();
  });
});
