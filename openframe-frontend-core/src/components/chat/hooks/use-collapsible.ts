'use client';

import { type CSSProperties, useLayoutEffect, useState } from 'react';

interface UseCollapsibleOptions {
  expanded: boolean;
  durationMs?: number;
}

export function useCollapsible({ expanded, durationMs = 200 }: UseCollapsibleOptions) {
  const [element, setElement] = useState<HTMLDivElement | null>(null);
  const [contentHeight, setContentHeight] = useState(0);

  useLayoutEffect(() => {
    if (!element) return undefined;
    const measure = () => setContentHeight(element.scrollHeight);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [element]);

  const containerStyle: CSSProperties = {
    overflow: 'hidden',
    maxHeight: expanded ? contentHeight : 0,
    transition: `max-height ${durationMs}ms ease-in-out`,
  };

  return { innerRef: setElement, containerStyle };
}
