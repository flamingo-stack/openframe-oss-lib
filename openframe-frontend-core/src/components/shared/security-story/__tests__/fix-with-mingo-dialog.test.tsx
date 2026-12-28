import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AgentIdentityProvider } from '../../../agent-identity';
import { FIX_APP_OPEN_WAIT_MS, FixWithMingoDialog } from '../fix-with-mingo-dialog';
import { STORY } from './fixtures';

const width = (desktop: boolean) =>
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: desktop,
    media: query,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
  }));
const draw = (onClose = vi.fn()) => {
  render(
    <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
      <FixWithMingoDialog
        open
        onClose={onClose}
        story={STORY}
        priceLine="Free for 14 days, then $1 per computer a month."
        trialDays={14}
        downloadUrl="https://f.test/download"
        sourceTag="site-a"
      />
    </AgentIdentityProvider>,
  );
  return onClose;
};

beforeEach(() => vi.useFakeTimers());
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('FixWithMingoDialog', () => {
  it('offers getting OpenFrame and opening it side by side, each with its line', () => {
    width(true);
    draw();
    expect(screen.getByRole('link', { name: 'Try OpenFrame free' })).toBeInTheDocument();
    expect(
      screen.getByText('New to OpenFrame? Download it and set it up first. Free for 14 days.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Launch OpenFrame' }).getAttribute('href')).toMatch(/^openframe-console:/);
    expect(screen.getByText(/^Already use OpenFrame\? Mingo opens in the app/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'My IT provider runs our computers' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Send this check to my computer' })).not.toBeInTheDocument();
  });

  it('offers another way when the app did not open', () => {
    width(true);
    draw();
    fireEvent.click(screen.getByRole('link', { name: 'Launch OpenFrame' }));
    expect(screen.getByRole('status')).toHaveTextContent('Opening OpenFrame');
    act(() => void vi.advanceTimersByTime(FIX_APP_OPEN_WAIT_MS));
    expect(screen.getByRole('status')).toHaveTextContent('Did OpenFrame open?');
    expect(screen.getByRole('link', { name: 'Email these steps to my IT person' })).toBeInTheDocument();
  });

  it('has room from the start for all it may come to say, and offers only what fits the moment', () => {
    width(true);
    draw();
    const mayCome = ['Opening OpenFrame', /^Did OpenFrame open/, 'Email these steps to my IT person'];
    // In the page before any click, so they take their room, and out of reach until it is their turn.
    for (const line of mayCome) expect(screen.getByText(line)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Email these steps to my IT person' })).not.toBeInTheDocument();
    expect(screen.getByRole('status')).toBeEmptyDOMElement();
  });

  it('says at once on a phone that the app is a computer’s, with the way to send the check there', () => {
    width(false);
    draw();
    expect(screen.getByRole('link', { name: 'Send this check to my computer' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Launch OpenFrame' }));
    expect(screen.getByRole('status')).toHaveTextContent('OpenFrame opens on your work computer.');
  });

  it('shows its close button on a phone, where nothing else in it closes it', () => {
    width(false);
    const onClose = draw();
    const button = screen.getByRole('button', { name: 'Close' });
    expect(button).not.toHaveClass('hidden');
    fireEvent.click(button);
    expect(onClose).toHaveBeenCalledOnce();
  });

  it('closes on Escape', () => {
    width(true);
    const onClose = draw();
    fireEvent.keyDown(document, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledOnce();
  });
});
