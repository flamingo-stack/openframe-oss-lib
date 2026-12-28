'use client';

import { createContext, useContext, type ReactNode } from 'react';

/**
 * The title size of the Help Center pages' header, ONE host decision made at
 * the root. Every Help Center surface (`DevSectionPage` and the lists on it,
 * FAQ, legal, trust center, download apps, release detail, onboarding guide,
 * docs) reads it and hands it to `PageLayout`'s `titleSize`; none hard-codes it.
 *
 * Absent: `h1`, the hub's unified Help Center header (56px on desktop). A host
 * whose design draws these pages with the app's own page title (OpenFrame:
 * `text-h2`, 32px) mounts `<HelpCenterTitleSizeProvider size="h2">` once.
 */
export type HelpCenterTitleSize = 'h1' | 'h2';

const HelpCenterTitleSizeContext = createContext<HelpCenterTitleSize>('h1');

export interface HelpCenterTitleSizeProviderProps {
  size: HelpCenterTitleSize;
  children: ReactNode;
}

export function HelpCenterTitleSizeProvider({ size, children }: HelpCenterTitleSizeProviderProps) {
  return <HelpCenterTitleSizeContext.Provider value={size}>{children}</HelpCenterTitleSizeContext.Provider>;
}

/** The Help Center header's title size: the enclosing provider's, else `h1`. */
export function useHelpCenterTitleSize(): HelpCenterTitleSize {
  return useContext(HelpCenterTitleSizeContext);
}
