import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { StreamFrame } from '../../utils/scripted-stream';
import { useScriptedStream } from '../use-scripted-stream';

const FRAMES: StreamFrame[] = Array.from({ length: 4 }, () => ({
  messages: [],
  phase: 'streaming',
  typing: true,
  delayMs: 100,
}));

beforeEach(() => void vi.useFakeTimers());
afterEach(() => void vi.useRealTimers());

const play = (paused: boolean) =>
  renderHook((props: { paused: boolean }) => FRAMES.indexOf(useScriptedStream(FRAMES, 'one', true, props.paused)), {
    initialProps: { paused },
  });
const wait = (ms: number) => act(() => void vi.advanceTimersByTime(ms));

it('holds the frame that is shown while it is paused, and carries on from it', () => {
  const { result, rerender } = play(false);
  wait(100);
  expect(result.current).toBe(1);
  rerender({ paused: true });
  wait(5000);
  expect(result.current).toBe(1);
  rerender({ paused: false });
  expect(result.current).toBe(1);
  wait(100);
  expect(result.current).toBe(2);
});

it('does not start while it is paused', () => {
  const { result } = play(true);
  wait(5000);
  expect(result.current).toBe(0);
});
