'use client';

import { cn } from '../../utils/cn';
import { MoonIcon } from '../icons-v2-generated/weather-and-nature/moon-icon';
import { Sun01Icon } from '../icons-v2-generated/weather-and-nature/sun-01-icon';
import { type Theme, useThemeToggle } from '../providers/theme-provider';
import { Button } from '../ui/button';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '../ui/tooltip';
import { NAV_FOCUS_CLASS } from './site-nav-link';

export interface ThemeToggleButtonProps {
  /**
   * - `icon` (default): a quiet 32px glyph for a top bar, named by its tooltip.
   * - `row`: the glyph with its name, for a menu.
   */
  variant?: 'icon' | 'row';
  /** The visitor picked this theme here (never a change from elsewhere), so an app can keep it on their account. */
  onThemeChange?: (theme: Theme) => void;
  className?: string;
}

/**
 * Both glyphs are in the markup and CSS shows the one for the page's theme: `data-theme` is on `<html>` before the
 * first paint, while React learns the visitor's choice only after hydration, so a glyph picked in JS would flash.
 */
const glyphs = (
  <>
    <Sun01Icon aria-hidden="true" className="[[data-theme=light]_&]:hidden" />
    <MoonIcon aria-hidden="true" className="hidden [[data-theme=light]_&]:block" />
  </>
);

/**
 * THE light/dark switch. A visitor's setting, not an action of the page, so it stays in the secondary text colour
 * beside the header's actions. Needs `ThemeProvider` above it.
 */
export function ThemeToggleButton({ variant = 'icon', onThemeChange, className }: ThemeToggleButtonProps) {
  const { isDark, setTheme } = useThemeToggle();
  const target: Theme = isDark ? 'light' : 'dark';
  const name = `Switch to ${target} mode`;
  const toggle = () => {
    setTheme(target);
    onThemeChange?.(target);
  };

  if (variant === 'row') {
    return (
      <Button
        type="button"
        variant="bare"
        size="wrap"
        font="regular"
        onClick={toggle}
        className={cn(
          'min-h-11 justify-start gap-[var(--spacing-system-xsf)] text-h6 [&_svg]:h-4 [&_svg]:w-4',
          NAV_FOCUS_CLASS,
          className,
        )}
      >
        {glyphs}
        {name}
      </Button>
    );
  }

  return (
    <TooltipProvider delayDuration={300}>
      <Tooltip>
        <TooltipTrigger asChild>
          <Button
            type="button"
            variant="bare"
            size="icon-sm"
            onClick={toggle}
            aria-label={name}
            className={cn(NAV_FOCUS_CLASS, className)}
          >
            {glyphs}
          </Button>
        </TooltipTrigger>
        <TooltipContent side="bottom">{name}</TooltipContent>
      </Tooltip>
    </TooltipProvider>
  );
}
