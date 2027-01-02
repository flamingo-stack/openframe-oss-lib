'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import type { RefObject } from 'react';

export interface UseAutoLimitTagsOptions {
  /** Total number of tags */
  count: number;
  /** Fixed limit or "auto" for DOM-based measurement. Default "auto" */
  limitTags?: number | 'auto';
  /** Placeholder text used to reserve input width (only used in "auto" mode) */
  placeholder?: string;
  /**
   * Reserve trailing space for a text input (the autocomplete combobox). Set
   * `false` for a pure chip row that has no input — then only the chips and the
   * "+N" / "⋯" overflow badge compete for the available width. Default `true`.
   */
  reserveInputWidth?: boolean;
}

export interface UseAutoLimitTagsReturn {
  /** How many tags to show */
  visibleCount: number;
  /** Ref for the zone that contains tags + input (must have overflow-hidden, gap, padding) */
  middleRef: RefObject<HTMLDivElement | null>;
  /** Ref for the off-screen container that holds measurement copies of ALL tags */
  measureRef: RefObject<HTMLDivElement | null>;
  /** Ref for the hidden span that measures placeholder text width */
  textMeasureRef: RefObject<HTMLSpanElement | null>;
  /** Ref for the "+N" badge element (used to measure its width) */
  badgeRef: RefObject<HTMLButtonElement | null>;
  /** Ref for the input element (used to read its min-width) */
  inputRef: RefObject<HTMLInputElement | null>;
}

/**
 * Calculates how many tags fit in a single-line container.
 *
 * Requires three off-screen measurement elements rendered by the consumer:
 * 1. A `<div ref={measureRef}>` containing Tag copies for every item (to measure widths)
 * 2. A `<span ref={textMeasureRef}>` containing the placeholder text (to reserve input width)
 * 3. The `<button ref={badgeRef}>` for the "+N" badge (to measure badge width)
 *
 * The hook reads real CSS values (padding, gap) from the middleRef container,
 * so it works regardless of responsive breakpoints or custom styling.
 */
/**
 * The layer the hidden measuring copies render in (\`measureRef\`, \`textMeasureRef\`): out of sight and of size zero,
 * clipping what it holds. Each copy keeps its natural width (the hook reads \`offsetWidth\`), but nothing it holds can
 * stretch a scrolling ancestor: unclipped, a field's chips (1,600 px in a modal) gave the modal a sideways scrollbar.
 */
export const MEASURE_LAYER_CLASS = 'pointer-events-none invisible absolute left-0 top-0 -z-10 h-0 w-0 overflow-hidden';

export function useAutoLimitTags({
  count,
  limitTags = 'auto',
  placeholder = '',
  reserveInputWidth = true,
}: UseAutoLimitTagsOptions): UseAutoLimitTagsReturn {
  const middleRef = useRef<HTMLDivElement>(null);
  const measureRef = useRef<HTMLDivElement>(null);
  const textMeasureRef = useRef<HTMLSpanElement>(null);
  const badgeRef = useRef<HTMLButtonElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  // `null` = never measured (no container rendered, or a fixed `limitTags` that
  // needs no measurement). Kept distinct from `0` so the "show everything"
  // fallback below stays derivable during render instead of having to be
  // written into state from an effect.
  const [measuredCount, setMeasuredCount] = useState<number | null>(null);

  const recalculate = useCallback(() => {
    const middle = middleRef.current;
    const measure = measureRef.current;
    if (!middle || !measure) {
      setMeasuredCount(null);
      return;
    }
    if (count === 0) {
      setMeasuredCount(0);
      return;
    }

    // Read real CSS metrics from the middle zone
    const cs = getComputedStyle(middle);
    const padL = parseFloat(cs.paddingLeft) || 0;
    const padR = parseFloat(cs.paddingRight) || 0;
    const gap = parseFloat(cs.gap) || 0;
    const middleW = middle.clientWidth;

    // Reserve trailing space for the input (autocomplete only). A pure chip row
    // (`reserveInputWidth: false`) has no input, so nothing — and no gap before
    // it — is reserved.
    let inputReservedW = 0;
    let trailingGap = 0;
    if (reserveInputWidth) {
      const textW = textMeasureRef.current?.offsetWidth ?? 60;
      const inputMinW = inputRef.current ? parseFloat(getComputedStyle(inputRef.current).minWidth) || 60 : 60;
      inputReservedW = Math.max(textW + 8, inputMinW);
      trailingGap = gap;
    }

    // Available = middle zone − padding − input reserved − gap before input
    const available = middleW - padL - padR - inputReservedW - trailingGap;

    // Measure every tag from the off-screen container
    const tagEls = Array.from(measure.children) as HTMLElement[];
    const widths = tagEls.map(el => el.offsetWidth);

    // Fast check: do ALL tags fit?
    let total = 0;
    for (let i = 0; i < widths.length; i++) {
      total += widths[i] + (i > 0 ? gap : 0);
    }
    if (total <= available) {
      setMeasuredCount(count);
      return;
    }

    // Not all fit → reserve space for the "+N" badge
    const badgeW = badgeRef.current?.offsetWidth ?? 40;
    const spaceWithBadge = available - badgeW - gap;

    let used = 0;
    let fitCount = 0;
    for (let i = 0; i < widths.length; i++) {
      const need = widths[i] + (i > 0 ? gap : 0);
      if (used + need > spaceWithBadge) break;
      used += need;
      fitCount++;
    }

    setMeasuredCount(Math.max(0, fitCount));
    /* oxlint-disable-next-line react/exhaustive-deps -- `placeholder` is rendered into an off-screen node whose
     * width the callback reads, so a changed text has to measure again. No dependency array can say that. */
  }, [count, placeholder, reserveInputWidth]);

  // ONE effect, not two. `ResizeObserver` delivers an initial notification as
  // soon as it starts observing, so `observe()` IS the mount-time measurement —
  // the separate `recalculate()` call this replaces was a synchronous setState
  // in an effect body, i.e. a guaranteed second render pass on every mount and
  // on every change of `count`. `recalculate`'s identity changes with `count` /
  // `placeholder` / `reserveInputWidth`, so a re-observe (and therefore a fresh
  // measurement) still happens for input changes that do not resize the box.
  useEffect(() => {
    if (limitTags !== 'auto') return undefined;
    const el = middleRef.current;
    if (!el) return undefined;
    const ro = new ResizeObserver(recalculate);
    ro.observe(el);
    return () => ro.disconnect();
  }, [recalculate, limitTags]);

  // A fixed limit is pure arithmetic on props and never needed the DOM at all.
  // The `Math.min(…, count)` clamp matters because the measurement lags a
  // shrinking `count` by one commit: unclamped, callers computing
  // `count - visibleCount` for the "+N" badge briefly get a NEGATIVE number.
  const visibleCount =
    limitTags !== 'auto' ? Math.min(limitTags, count) : measuredCount === null ? count : Math.min(measuredCount, count);

  return { visibleCount, middleRef, measureRef, textMeasureRef, badgeRef, inputRef };
}
