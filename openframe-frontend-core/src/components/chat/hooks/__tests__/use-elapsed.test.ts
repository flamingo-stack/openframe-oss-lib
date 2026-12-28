import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { useElapsed } from '../use-elapsed';

const START = '2026-12-27T10:00:00.000Z';
const setHidden = (hidden: boolean) => {
  Object.defineProperty(document, 'hidden', { configurable: true, value: hidden });
  document.dispatchEvent(new Event('visibilitychange'));
};

describe('useElapsed', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date(START));
  });
  afterEach(() => {
    setHidden(false);
    vi.useRealTimers();
  });

  it('counts a running row and says the whole time once it ended', () => {
    const { result, rerender } = renderHook(({ end }: { end?: string }) => useElapsed(START, end, end === undefined), {
      initialProps: {},
    });
    expect(result.current).toBeNull();
    act(() => {
      vi.advanceTimersByTime(3000);
    });
    expect(result.current).toBe('3s');
    rerender({ end: '2026-12-27T10:01:12.000Z' });
    expect(result.current).toBe('1m 12s');
  });

  it('rests while the page is hidden and is right the moment it is seen', () => {
    const { result } = renderHook(() => useElapsed(START, undefined, true));
    act(() => setHidden(true));
    expect(vi.getTimerCount()).toBe(0);
    act(() => {
      vi.advanceTimersByTime(60_000);
    });
    expect(result.current).toBeNull();
    act(() => setHidden(false));
    expect(result.current).toBe('1m 0s');
    expect(vi.getTimerCount()).toBe(1);
  });

  it('is right at once for work that starts long after the row was drawn', () => {
    const { result, rerender } = renderHook(({ start }: { start?: string }) => useElapsed(start, undefined, true), {
      initialProps: {},
    });
    act(() => {
      vi.advanceTimersByTime(300_000);
    });
    rerender({ start: '2026-12-27T10:04:55.000Z' });
    expect(result.current).toBe('5s');
  });
});
