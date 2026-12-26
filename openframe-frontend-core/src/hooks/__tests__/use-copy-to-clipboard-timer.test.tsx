/**
 * `useCopyToClipboard` shows `copied` for a while and resets it on a timer. The timer must not outlive the component: a
 * reset landing after the unmount is a state update on a component that is gone, which React resolves through `window`,
 * and once a test file has ended there is no window left. (Moved here with the hook from openframe-oss-frontend.)
 */

import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useCopyToClipboard } from '../use-copy-to-clipboard';

const toast = vi.hoisted(() => vi.fn());

vi.mock('../use-toast', () => ({ useToast: () => ({ toast }) }));

function CopyProbe() {
  const { copy, copied } = useCopyToClipboard({ resetDelay: 2000 });
  return (
    <button type="button" onClick={() => void copy('text')}>
      {copied ? 'copied' : 'copy'}
    </button>
  );
}

let unmount: () => void = () => {};
let writeText: ReturnType<typeof vi.fn>;

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
  toast.mockReset();
});

afterEach(() => {
  unmount();
  vi.useRealTimers();
});

const mount = () => {
  ({ unmount } = render(<CopyProbe />));
};
/** Click, then let the copy's promise settle. */
const click = async () => {
  fireEvent.click(screen.getByRole('button'));
  await act(async () => {
    await Promise.resolve();
  });
};
const shown = () => screen.getByRole('button').textContent;

describe('useCopyToClipboard timer', () => {
  it('shows copied until the reset delay has passed', async () => {
    mount();
    await click();
    expect(writeText).toHaveBeenCalledWith('text');
    expect(toast).toHaveBeenCalledWith(expect.objectContaining({ variant: 'success' }));
    expect(shown()).toBe('copied');
    act(() => {
      vi.advanceTimersByTime(1999);
    });
    expect(shown()).toBe('copied');
    act(() => {
      vi.advanceTimersByTime(1);
    });
    expect(shown()).toBe('copy');
    expect(vi.getTimerCount()).toBe(0);
  });

  it('counts the delay from the last copy', async () => {
    mount();
    await click();
    act(() => {
      vi.advanceTimersByTime(1500);
    });
    await click();
    act(() => {
      vi.advanceTimersByTime(1500);
    });
    expect(shown()).toBe('copied');
    act(() => {
      vi.advanceTimersByTime(500);
    });
    expect(shown()).toBe('copy');
    expect(vi.getTimerCount()).toBe(0);
  });

  it('clears the reset timer on unmount', async () => {
    mount();
    await click();
    expect(vi.getTimerCount()).toBe(1);
    unmount();
    expect(vi.getTimerCount()).toBe(0);
    act(() => {
      vi.advanceTimersByTime(2000);
    });
  });

  it('schedules no reset for a copy the clipboard answers after the unmount', async () => {
    let land: () => void = () => {};
    writeText.mockReturnValue(
      new Promise<void>(resolve => {
        land = resolve;
      }),
    );
    mount();
    await click();
    unmount();
    await act(() => Promise.resolve(land()));
    expect(toast).toHaveBeenCalledWith(expect.objectContaining({ variant: 'success' }));
    expect(vi.getTimerCount()).toBe(0);
  });
});
