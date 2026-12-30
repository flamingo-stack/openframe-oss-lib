'use client';

import { type HTMLAttributes, type ReactNode, useCallback, useLayoutEffect, useRef, useState } from 'react';
import { cn } from '../../utils/cn';
import { SCROLL_FADE_PX, edgeFadeMask } from './edge-fade-mask';

export type ScrollFadeAxis = 'vertical' | 'horizontal' | 'both';

/**
 * Tracks whether a scrollable element is scrolled away from its edges, so
 * edge fades ("scroll shadows") can be shown only where content continues.
 * Attach `scrollRef` to the scrollable element and `update` to its
 * `onScroll`; content/size changes are re-measured via ResizeObserver.
 *
 * `axis` picks which edges are tracked: 'vertical' (top/bottom — default,
 * matches the original hook), 'horizontal' (left/right), or 'both'.
 *
 * Canonical fade pattern shared by chat lists, FilterModal, and the
 * `ScrollShadow` wrapper below.
 */
export function useScrollFade<T extends HTMLElement = HTMLDivElement>(axis: ScrollFadeAxis = 'vertical') {
  const scrollRef = useRef<T | null>(null);
  const [fade, setFade] = useState({ top: false, bottom: false, left: false, right: false });

  const update = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    setFade(prev => {
      const vertical = axis !== 'horizontal';
      const horizontal = axis !== 'vertical';
      const top = vertical && el.scrollTop > 0;
      const bottom = vertical && el.scrollHeight - el.scrollTop - el.clientHeight > 1;
      const left = horizontal && el.scrollLeft > 0;
      const right = horizontal && el.scrollWidth - el.scrollLeft - el.clientWidth > 1;
      return prev.top === top && prev.bottom === bottom && prev.left === left && prev.right === right
        ? prev
        : { top, bottom, left, right };
    });
  }, [axis]);

  useLayoutEffect(() => {
    update();
    const el = scrollRef.current;
    if (!el) return undefined;
    const cleanups: Array<() => void> = [];
    if (typeof ResizeObserver !== 'undefined') {
      const resizeObserver = new ResizeObserver(update);
      resizeObserver.observe(el);
      cleanups.push(() => resizeObserver.disconnect());
    }
    // ResizeObserver only sees the container box; content growth (appended
    // list items) changes scrollHeight without resizing it — watch mutations.
    if (typeof MutationObserver !== 'undefined') {
      const mutationObserver = new MutationObserver(update);
      mutationObserver.observe(el, { childList: true, subtree: true, characterData: true });
      cleanups.push(() => mutationObserver.disconnect());
    }
    return () => {
      for (const cleanup of cleanups) cleanup();
    };
  }, [update]);

  return {
    scrollRef,
    fadeTop: fade.top,
    fadeBottom: fade.bottom,
    fadeLeft: fade.left,
    fadeRight: fade.right,
    update,
  };
}

export interface ScrollShadowProps extends HTMLAttributes<HTMLDivElement> {
  /** Which scroll direction(s) to track and fade. */
  axis?: ScrollFadeAxis;
  /** How far each fade reaches into the scroller, in px. */
  fadeSize?: number;
  /** Classes for the inner scrollable element (heights, paddings, etc.). */
  scrollClassName?: string;
  children: ReactNode;
}

/**
 * Drop-in wrapper that makes its child scrollable and fades the edges where more content exists - right/left for
 * horizontal overflow (wide tables), top/bottom for vertical (long lists). The fades are the shared mask
 * (`edgeFadeMask`): the content fades out, so they read right on any surface. They appear and hide automatically as the
 * user scrolls or the content resizes.
 *
 * ```tsx
 * <ScrollShadow axis="horizontal">
 *   <WideTable />
 * </ScrollShadow>
 * ```
 */
export function ScrollShadow({
  axis = 'vertical',
  fadeSize = SCROLL_FADE_PX,
  className,
  scrollClassName,
  children,
  style,
  ...rest
}: ScrollShadowProps) {
  const { scrollRef, fadeTop, fadeBottom, fadeLeft, fadeRight, update } = useScrollFade<HTMLDivElement>(axis);
  return (
    <div className={cn('relative', className)} style={style} {...rest}>
      <div
        ref={scrollRef}
        onScroll={update}
        className={cn(
          axis !== 'vertical' && 'overflow-x-auto',
          axis !== 'horizontal' && 'overflow-y-auto',
          scrollClassName,
        )}
        style={edgeFadeMask({
          top: fadeTop && fadeSize,
          bottom: fadeBottom && fadeSize,
          left: fadeLeft && fadeSize,
          right: fadeRight && fadeSize,
        })}
      >
        {children}
      </div>
    </div>
  );
}
