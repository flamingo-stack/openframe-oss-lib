'use client';

import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { NAV_FOCUS_CLASS } from './site-nav-link';
import { ThemeSwitchGlyph, ThemeSwitchName } from './theme-switch-parts';
import { type ThemeSwitchProps, useThemeSwitch } from './use-theme-switch';

/** The light/dark switch (`ThemeToggleButton`) as a row of a menu: the glyph with its name. */
export function ThemeToggleRow({ onThemeChange, className }: ThemeSwitchProps) {
  const onClick = useThemeSwitch(onThemeChange);
  return (
    <Button
      type="button"
      variant="bare"
      size="wrap"
      font="regular"
      onClick={onClick}
      className={cn(
        'min-h-11 justify-start gap-[var(--spacing-system-xsf)] text-h6 [&_svg]:h-4 [&_svg]:w-4',
        NAV_FOCUS_CLASS,
        className,
      )}
    >
      <ThemeSwitchGlyph />
      <ThemeSwitchName />
    </Button>
  );
}
