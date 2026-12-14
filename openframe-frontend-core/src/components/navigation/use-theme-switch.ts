'use client';

import { readDocumentTheme } from '../../hooks/ui/use-document-theme';
import { type Theme, useThemeToggle } from '../providers/theme-provider';

export interface ThemeSwitchProps {
  /** The visitor picked this theme here (never a change from elsewhere), so an app can keep it on their account. */
  onThemeChange?: (theme: Theme) => void;
  className?: string;
}

/** What a click on either light/dark switch does: the other theme than the one the PAGE is in, read when clicked. */
export function useThemeSwitch(onThemeChange: ThemeSwitchProps['onThemeChange']): () => void {
  const { setTheme } = useThemeToggle();
  return () => {
    const target: Theme = readDocumentTheme() === 'light' ? 'dark' : 'light';
    setTheme(target);
    onThemeChange?.(target);
  };
}
