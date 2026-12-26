import { act, renderHook } from '@testing-library/react';
import type React from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useScenarioPlayer } from '../use-scenario-player';

function stubReducedMotion(reduced: boolean) {
  vi.stubGlobal(
    'matchMedia',
    (query: string) =>
      ({
        matches: reduced,
        media: query,
        addEventListener() {},
        removeEventListener() {},
      }) as unknown as MediaQueryList,
  );
}

const OPTIONS = { scenarioCount: 2, lastStep: 8, stepMs: 1700, holdMs: 4200 };

/** Each tick schedules the next one from an effect, so time moves one beat per act. */
function beats(count: number) {
  for (let i = 0; i < count; i++)
    act(() => {
      vi.advanceTimersByTime(1700);
    });
}

describe('useScenarioPlayer', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('plays 8 beats of 1.7s, holds 4.2s, then starts the other scenario', () => {
    stubReducedMotion(false);
    const { result } = renderHook(() => useScenarioPlayer(OPTIONS));
    expect(result.current).toMatchObject({ scenario: 0, step: 0 });

    for (let beat = 1; beat <= 8; beat++) {
      act(() => {
        vi.advanceTimersByTime(1700);
      });
      expect(result.current).toMatchObject({ scenario: 0, step: beat });
    }

    // The last step holds: nothing changes just before the hold ends.
    act(() => {
      vi.advanceTimersByTime(4199);
    });
    expect(result.current).toMatchObject({ scenario: 0, step: 8 });
    act(() => {
      vi.advanceTimersByTime(1);
    });
    expect(result.current).toMatchObject({ scenario: 1, step: 0 });

    // And the second scenario wraps back to the first.
    beats(8);
    act(() => {
      vi.advanceTimersByTime(4200);
    });
    expect(result.current).toMatchObject({ scenario: 0, step: 0 });
  });

  it('restarts a scenario from step 0 when it is chosen, then keeps rotating', () => {
    stubReducedMotion(false);
    const { result } = renderHook(() => useScenarioPlayer(OPTIONS));
    beats(3);
    expect(result.current.step).toBe(3);

    act(() => {
      result.current.go(1);
    });
    expect(result.current).toMatchObject({ scenario: 1, step: 0, held: false });
    beats(8);
    expect(result.current).toMatchObject({ scenario: 1, step: 8 });

    // The rotation carries on after the visitor's choice has played out.
    act(() => {
      vi.advanceTimersByTime(4200);
    });
    expect(result.current).toMatchObject({ scenario: 0, step: 0, held: false });
  });

  it('jumps to a step and keeps playing from there', () => {
    stubReducedMotion(false);
    const { result } = renderHook(() => useScenarioPlayer(OPTIONS));
    act(() => {
      result.current.setStep(7);
    });
    expect(result.current.step).toBe(7);
    act(() => {
      vi.advanceTimersByTime(1700);
    });
    expect(result.current.step).toBe(8);
    act(() => {
      result.current.setStep(99);
    });
    expect(result.current.step).toBe(8);
  });

  it('holds while the browser tab is hidden', () => {
    stubReducedMotion(false);
    const { result } = renderHook(() => useScenarioPlayer(OPTIONS));
    const visibility = vi.spyOn(document, 'visibilityState', 'get');
    visibility.mockReturnValue('hidden');
    act(() => {
      document.dispatchEvent(new Event('visibilitychange'));
    });
    act(() => {
      vi.advanceTimersByTime(10_000);
    });
    expect(result.current.step).toBe(0);
    visibility.mockReturnValue('visible');
    act(() => {
      document.dispatchEvent(new Event('visibilitychange'));
    });
    beats(1);
    expect(result.current.step).toBe(1);
    visibility.mockRestore();
  });

  it('can start on the last step, then rotates from there', () => {
    stubReducedMotion(false);
    const { result } = renderHook(() => useScenarioPlayer({ ...OPTIONS, startAtEnd: true }));
    expect(result.current).toMatchObject({ scenario: 0, step: 8 });
    act(() => {
      vi.advanceTimersByTime(4200);
    });
    expect(result.current).toMatchObject({ scenario: 1, step: 0 });
  });

  it('does not advance while the visitor holds it, or while disabled', () => {
    stubReducedMotion(false);
    const { result, rerender } = renderHook(({ enabled }) => useScenarioPlayer({ ...OPTIONS, enabled }), {
      initialProps: { enabled: false },
    });
    act(() => {
      vi.advanceTimersByTime(10_000);
    });
    expect(result.current.step).toBe(0);

    rerender({ enabled: true });
    // A press on the stage holds it until it is released, wherever that happens.
    act(() => {
      result.current.holdProps.onPointerDown({} as React.PointerEvent<HTMLElement>);
    });
    expect(result.current.held).toBe(true);
    act(() => {
      vi.advanceTimersByTime(10_000);
    });
    expect(result.current.step).toBe(0);

    act(() => {
      window.dispatchEvent(new Event('pointerup'));
    });
    act(() => {
      vi.advanceTimersByTime(1700);
    });
    expect(result.current.step).toBe(1);
  });

  it('plays on from a chosen tab even when the release of the press that chose it is never reported', () => {
    stubReducedMotion(false);
    const { result } = renderHook(() => useScenarioPlayer(OPTIONS));
    act(() => {
      result.current.holdProps.onPointerDown({
        currentTarget: document.body,
      } as unknown as React.PointerEvent<HTMLElement>);
    });
    expect(result.current.held).toBe(true);
    // No pointerup, no mouseup, no move: only the choice itself.
    act(() => {
      result.current.go(1);
    });
    expect(result.current).toMatchObject({ scenario: 1, step: 0, held: false });
    beats(3);
    expect(result.current).toMatchObject({ scenario: 1, step: 3 });
  });

  it('picks up where it was every time it comes back on screen', () => {
    stubReducedMotion(false);
    const { result, rerender } = renderHook(({ enabled }) => useScenarioPlayer({ ...OPTIONS, enabled }), {
      initialProps: { enabled: true },
    });
    beats(4);
    expect(result.current.step).toBe(4);

    // Scrolled away, however long, whatever was clicked or focused before: it waits.
    act(() => {
      result.current.setStep(4);
    });
    rerender({ enabled: false });
    act(() => {
      vi.advanceTimersByTime(120_000);
    });
    expect(result.current.step).toBe(4);

    // Back on screen: it runs again, with nothing else asked of the visitor.
    rerender({ enabled: true });
    beats(2);
    expect(result.current.step).toBe(6);
    rerender({ enabled: false });
    rerender({ enabled: true });
    beats(1);
    expect(result.current.step).toBe(7);
  });

  it('takes its first step within a third of a second, keeps the beat, and resumes a step where it stopped', () => {
    stubReducedMotion(false);
    const { result, rerender } = renderHook(({ enabled }) => useScenarioPlayer({ ...OPTIONS, enabled }), {
      initialProps: { enabled: false },
    });
    rerender({ enabled: true });
    act(() => {
      vi.advanceTimersByTime(300);
    });
    expect(result.current.step).toBe(1);
    // The next one takes a whole beat.
    act(() => {
      vi.advanceTimersByTime(1600);
    });
    expect(result.current.step).toBe(1);
    act(() => {
      vi.advanceTimersByTime(100);
    });
    expect(result.current.step).toBe(2);

    // 700 ms into the next step it leaves the screen, for a long time.
    act(() => {
      vi.advanceTimersByTime(700);
    });
    rerender({ enabled: false });
    act(() => {
      vi.advanceTimersByTime(60_000);
    });
    expect(result.current.step).toBe(2);
    // Back: it resumes the step with the 1000 ms that were left, neither a whole new step nor a skipped one.
    rerender({ enabled: true });
    act(() => {
      vi.advanceTimersByTime(900);
    });
    expect(result.current.step).toBe(2);
    act(() => {
      vi.advanceTimersByTime(200);
    });
    expect(result.current.step).toBe(3);
  });

  it('still holds a finished scenario its full time when it becomes playable', () => {
    stubReducedMotion(false);
    const { result, rerender } = renderHook(
      ({ enabled }) => useScenarioPlayer({ ...OPTIONS, enabled, startAtEnd: true }),
      {
        initialProps: { enabled: false },
      },
    );
    rerender({ enabled: true });
    act(() => {
      vi.advanceTimersByTime(4000);
    });
    expect(result.current).toMatchObject({ scenario: 0, step: 8 });
    act(() => {
      vi.advanceTimersByTime(200);
    });
    expect(result.current).toMatchObject({ scenario: 1, step: 0 });
  });

  it('parks on the last step under reduced motion and never advances', () => {
    stubReducedMotion(true);
    const { result } = renderHook(() => useScenarioPlayer(OPTIONS));
    expect(result.current).toMatchObject({ scenario: 0, step: 8, reducedMotion: true });
    act(() => {
      vi.advanceTimersByTime(60_000);
    });
    expect(result.current).toMatchObject({ scenario: 0, step: 8 });
    act(() => {
      result.current.go(1);
    });
    expect(result.current).toMatchObject({ scenario: 1, step: 8 });
  });

  describe('a mouse resting on it', () => {
    const enter = (pointerType: string) => ({ pointerType }) as React.PointerEvent<HTMLElement>;
    const player = (holdOnHover?: boolean) => {
      stubReducedMotion(false);
      return renderHook(() => useScenarioPlayer({ ...OPTIONS, lastStep: 0, holdOnHover })).result;
    };

    it('holds it where asked, also after a choice, until the mouse leaves', () => {
      const result = player(true);
      act(() => result.current.holdProps.onPointerEnter?.(enter('mouse')));
      act(() => result.current.go(1));
      expect(result.current).toMatchObject({ scenario: 1, held: true });
      beats(10);
      expect(result.current.scenario).toBe(1);
      act(() => result.current.holdProps.onPointerLeave?.(enter('mouse')));
      act(() => {
        vi.advanceTimersByTime(OPTIONS.holdMs);
      });
      expect(result.current.scenario).toBe(0);
    });

    it('does not hold it by default, nor does a finger', () => {
      expect(player().current.holdProps.onPointerEnter).toBeUndefined();
      const result = player(true);
      act(() => result.current.holdProps.onPointerEnter?.(enter('touch')));
      expect(result.current.held).toBe(false);
    });
  });
});
