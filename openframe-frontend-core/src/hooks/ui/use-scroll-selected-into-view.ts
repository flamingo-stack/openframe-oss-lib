'use client';

import { useEffect, useRef } from 'react';

/**
 * Keeps the selected item of a sideways-scrolling line in view: when `selectedKey` changes, the line (the returned
 * ref) scrolls just enough to show its `[aria-pressed="true"]` child. Only the line scrolls, never the page.
 */
export function useScrollSelectedIntoView<T extends HTMLElement = HTMLDivElement>(selectedKey: string | undefined) {
  const lineRef = useRef<T>(null);
  useEffect(() => {
    const line = lineRef.current;
    const selected = line?.querySelector<HTMLElement>('[aria-pressed="true"]');
    if (!line || !selected) return;
    const start = selected.offsetLeft - line.offsetLeft;
    const end = start + selected.offsetWidth;
    if (start < line.scrollLeft) line.scrollLeft = start;
    else if (end > line.scrollLeft + line.clientWidth) line.scrollLeft = end - line.clientWidth;
  }, [selectedKey]);
  return lineRef;
}
