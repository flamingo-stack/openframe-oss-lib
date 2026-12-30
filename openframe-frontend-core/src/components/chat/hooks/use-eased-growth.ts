'use client';

/**
 * Eases a thread that does not fill its box yet when it grows. Such a thread stands on the box's end over a spacer, so a
 * plan or an answer landing moved everything over it in one frame; a thread longer than its box is eased by its scroll.
 *
 * The scroller is what moves, never its content: content moved down counts as more to scroll, and the thread would
 * follow it. Each growth is its own additive animation, so a second one during the first goes on from where it is.
 */

import { type RefObject, useLayoutEffect, useRef, useState } from 'react';
import { usePrefersReducedMotion } from '../../../hooks/ui/use-prefers-reduced-motion';

/** Under a line of text: a row that opens step by step is smooth already. */
const MIN_SHIFT_PX = 16;
const EASE_MS = 200;

/** `threadKey`: another thread, or the same one starting elsewhere (older messages landed), is shown where it stands. */
export function useEasedGrowth(scrollerRef: RefObject<HTMLElement | null>, threadKey: string) {
  const [spacer, setSpacer] = useState<HTMLDivElement | null>(null);
  const reducedMotion = usePrefersReducedMotion();
  const keyRef = useRef(threadKey);
  useLayoutEffect(() => {
    keyRef.current = threadKey;
  }, [threadKey]);

  useLayoutEffect(() => {
    if (!spacer || reducedMotion) return undefined;
    let last: { key: string; spacer: number; box: number } | null = null;
    // Told of the new size before it is painted, so the thread is never seen at its end first.
    const observer = new ResizeObserver(() => {
      const scroller = scrollerRef.current;
      if (!scroller) return;
      const now = { key: keyRef.current, spacer: spacer.offsetHeight, box: scroller.clientHeight };
      const shift = last ? last.spacer - now.spacer : 0;
      // A box of another size (the window, the composer growing) moves its content with it.
      const grew = last?.key === now.key && last.box === now.box && Math.abs(shift) >= MIN_SHIFT_PX;
      last = now;
      if (!grew) return;
      scroller.animate([{ transform: `translateY(${shift}px)` }, { transform: 'translateY(0)' }], {
        duration: EASE_MS,
        easing: 'ease-out',
        composite: 'add',
      });
    });
    observer.observe(spacer);
    return () => observer.disconnect();
  }, [spacer, scrollerRef, reducedMotion]);

  return setSpacer;
}
