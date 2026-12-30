import { act, render } from '@testing-library/react';
import { useRef } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useEasedGrowth } from '../use-eased-growth';

let resized: () => void = () => {};
class ResizeObserverStub {
  constructor(callback: () => void) {
    resized = callback;
  }
  observe() {}
  unobserve() {}
  disconnect() {}
}

let reducedMotion = false;
vi.mock('../../../../hooks/ui/use-prefers-reduced-motion', () => ({ usePrefersReducedMotion: () => reducedMotion }));

const size = { spacer: 0, box: 0 };
const animate = vi.fn();

function Thread({ threadKey }: { threadKey: string }) {
  const scrollerRef = useRef<HTMLDivElement>(null);
  const setSpacer = useEasedGrowth(scrollerRef, threadKey);
  return (
    <div
      ref={el => {
        scrollerRef.current = el;
        if (!el) return;
        Object.defineProperty(el, 'clientHeight', { configurable: true, get: () => size.box });
        Object.defineProperty(el, 'animate', { configurable: true, value: animate });
      }}
    >
      <div
        ref={el => {
          if (el) Object.defineProperty(el, 'offsetHeight', { configurable: true, get: () => size.spacer });
          setSpacer(el);
        }}
      />
    </div>
  );
}

const resize = (next: Partial<typeof size>) => {
  Object.assign(size, next);
  act(() => resized());
};

describe('a short thread that grows', () => {
  beforeEach(() => {
    vi.stubGlobal('ResizeObserver', ResizeObserverStub);
    animate.mockClear();
    reducedMotion = false;
    resized = () => {};
    Object.assign(size, { spacer: 400, box: 600 });
  });
  afterEach(() => vi.unstubAllGlobals());

  it('starts from where it stood, by exactly what it grew', () => {
    render(<Thread threadKey="a" />);
    resize({});
    expect(animate).not.toHaveBeenCalled();
    resize({ spacer: 210 });
    expect(animate).toHaveBeenCalledTimes(1);
    expect(animate.mock.calls[0][0]).toEqual([{ transform: 'translateY(190px)' }, { transform: 'translateY(0)' }]);
    expect(animate.mock.calls[0][1]).toMatchObject({ composite: 'add' });
  });

  it('is left alone when the box itself changed size, and for a row opening step by step', () => {
    render(<Thread threadKey="a" />);
    resize({});
    resize({ spacer: 300, box: 500 });
    resize({ spacer: 296 });
    expect(animate).not.toHaveBeenCalled();
  });

  it('is shown where it stands when it is another thread', () => {
    const { rerender } = render(<Thread threadKey="a" />);
    resize({});
    rerender(<Thread threadKey="b" />);
    resize({ spacer: 100 });
    expect(animate).not.toHaveBeenCalled();
  });

  it('is never moved for a reader who asked for no motion', () => {
    reducedMotion = true;
    render(<Thread threadKey="a" />);
    resize({});
    resize({ spacer: 210 });
    expect(animate).not.toHaveBeenCalled();
  });
});
