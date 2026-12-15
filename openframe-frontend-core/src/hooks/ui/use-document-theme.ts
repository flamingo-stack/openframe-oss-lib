'use client';

import { useSyncExternalStore } from 'react';
import { type NamedIconTheme, namedIconTheme } from '../../utils/named-icon';
import { THEME_ATTRIBUTE } from '../../utils/theme-attribute';

/** The page's theme now, for an event handler; a render follows it with `useDocumentTheme`. */
export function readDocumentTheme(): NamedIconTheme {
  return namedIconTheme(document.documentElement.getAttribute(THEME_ATTRIBUTE));
}

function subscribe(onChange: () => void): () => void {
  const observer = new MutationObserver(onChange);
  observer.observe(document.documentElement, { attributes: true, attributeFilter: [THEME_ATTRIBUTE] });
  return () => observer.disconnect();
}

/**
 * The page's resolved theme, `data-theme` on `<html>`, followed as it changes: `light` only when it says so, else
 * `dark` (`namedIconTheme`'s default, also what a server render answers).
 */
export function useDocumentTheme(): NamedIconTheme {
  return useSyncExternalStore(subscribe, readDocumentTheme, () => namedIconTheme(null));
}
