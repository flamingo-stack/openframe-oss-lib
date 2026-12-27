'use client';

import { useSyncExternalStore } from 'react';

import { SITE_HEADER_SELECTOR } from './use-header-height';

/** The page moved under the header: a bar over it was dismissed or wrapped, or the window changed size. */
function subscribe(onChange: () => void) {
  const observer = new ResizeObserver(onChange);
  observer.observe(document.body);
  window.addEventListener('resize', onChange);
  return () => {
    observer.disconnect();
    window.removeEventListener('resize', onChange);
  };
}

const readTop = () =>
  Math.max(0, Math.round(document.querySelector(SITE_HEADER_SELECTOR)?.getBoundingClientRect().top ?? 0));

/**
 * Where the site header's top edge is on the screen, in px: 0 once the page has scrolled, the announcement bar's height
 * before that. For a full-screen surface that has to lie exactly over the header.
 */
export function useSiteHeaderTop(): number {
  return useSyncExternalStore(subscribe, readTop, () => 0);
}
