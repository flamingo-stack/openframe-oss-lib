'use client';

import { useSyncExternalStore } from 'react';
import { type NamedIconTheme, namedIconTheme } from '../../utils/named-icon';

/** The attribute every host sets on `<html>` for its resolved theme: `ThemeProvider` (next-themes) and a host that sets
 *  it itself (the desktop chat). Spelled here, not imported, so a chat bundle does not pull in next-themes. */
const DOCUMENT_THEME_ATTRIBUTE = 'data-theme';

function readDocumentTheme(): NamedIconTheme {
  return namedIconTheme(document.documentElement.getAttribute(DOCUMENT_THEME_ATTRIBUTE));
}

function subscribe(onChange: () => void): () => void {
  const observer = new MutationObserver(onChange);
  observer.observe(document.documentElement, { attributes: true, attributeFilter: [DOCUMENT_THEME_ATTRIBUTE] });
  return () => observer.disconnect();
}

/**
 * The page's resolved theme, `data-theme` on `<html>`, followed as it changes: `light` only when it says so, else
 * `dark` (the ODS default, and what a server render answers).
 */
export function useDocumentTheme(): NamedIconTheme {
  return useSyncExternalStore(subscribe, readDocumentTheme, () => 'dark');
}
