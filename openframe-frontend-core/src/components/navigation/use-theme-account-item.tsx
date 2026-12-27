'use client';

import { useDocumentTheme } from '../../hooks/ui/use-document-theme';
import type { AccountPopoverItem } from './account-menu-items';
import { THEME_SWITCH_NAME, ThemeSwitchGlyph } from './theme-switch-parts';
import { type ThemeSwitchProps, useThemeSwitch } from './use-theme-switch';

/**
 * The light/dark switch (`ThemeToggleButton`) as an entry of an account menu, for the `items` of `AccountMenu` and of
 * the mobile sheet's Account group. Both are drawn only once opened, so the name follows the page's theme in JS.
 */
export function useThemeAccountItem(onThemeChange?: ThemeSwitchProps['onThemeChange']): AccountPopoverItem {
  const theme = useDocumentTheme();
  const onSelect = useThemeSwitch(onThemeChange);
  return { id: 'theme', label: THEME_SWITCH_NAME[theme], icon: <ThemeSwitchGlyph />, onSelect };
}
