'use client';

import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '../ui/tooltip';
import { NAV_FOCUS_CLASS } from './site-nav-link';
import { ThemeSwitchGlyph, ThemeSwitchName } from './theme-switch-parts';
import { type ThemeSwitchProps, useThemeSwitch } from './use-theme-switch';

/**
 * THE light/dark switch of a top bar: a quiet 32px glyph, named by its tooltip. A visitor's setting, not an action of
 * the page, so it stays in the secondary text colour beside the header's actions. In a menu: `ThemeToggleRow`.
 * Needs `ThemeProvider` above it.
 */
export function ThemeToggleButton({ onThemeChange, className }: ThemeSwitchProps) {
  const onClick = useThemeSwitch(onThemeChange);
  return (
    <TooltipProvider delayDuration={300}>
      <Tooltip>
        <TooltipTrigger asChild>
          <Button
            type="button"
            variant="bare"
            size="icon-sm"
            onClick={onClick}
            className={cn(NAV_FOCUS_CLASS, className)}
          >
            <ThemeSwitchGlyph />
            <span className="sr-only">
              <ThemeSwitchName />
            </span>
          </Button>
        </TooltipTrigger>
        <TooltipContent side="bottom">
          <ThemeSwitchName />
        </TooltipContent>
      </Tooltip>
    </TooltipProvider>
  );
}
